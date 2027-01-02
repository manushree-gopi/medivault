package com.medivault.backend.security;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Reusable database-backed time-window lockout service using atomic PostgreSQL upserts and an injectable Clock.
 */
@Service
public class AttemptLockoutService {

	public static final int MAX_FAILED_ATTEMPTS = 5;
	public static final Duration LOCK_DURATION = Duration.ofMinutes(15);
	public static final String SCOPE_HOSPITAL_LINK_BY_MV_ID = "HOSPITAL_LINK_BY_MV_ID";
	public static final String SCOPE_HOSPITAL_PATIENT_ID_ENTRY = "HOSPITAL_PATIENT_ID_ENTRY";

	private static final int MAX_SCOPE_LENGTH = 40;
	private static final int MAX_SUBJECT_KEY_LENGTH = 128;
	private static final String HMAC_ALGORITHM = "HmacSHA256";
	private static final String KEY_DOMAIN_PREFIX = "attempt-lockout:v1";

	private static final String IS_LOCKED_SQL = """
		SELECT EXISTS (
			SELECT 1
			FROM attempt_lockouts
			WHERE scope = ?
			  AND subject_key = ?
			  AND locked_until > ?
		)
		""";

	private static final String RECORD_FAILURE_SQL = """
		INSERT INTO attempt_lockouts (id, scope, subject_key, failed_count, locked_until, updated_at)
		VALUES (?, ?, ?, 1, NULL, ?)
		ON CONFLICT (scope, subject_key) DO UPDATE
		SET
			failed_count = CASE
				WHEN attempt_lockouts.locked_until IS NOT NULL AND attempt_lockouts.locked_until <= ?
					THEN 1
				ELSE attempt_lockouts.failed_count + 1
			END,
			locked_until = CASE
				WHEN attempt_lockouts.locked_until IS NOT NULL AND attempt_lockouts.locked_until <= ?
					THEN NULL
				WHEN attempt_lockouts.failed_count + 1 >= ?
					THEN ?
				ELSE NULL
			END,
			updated_at = ?
		WHERE attempt_lockouts.locked_until IS NULL OR attempt_lockouts.locked_until <= ?
		RETURNING locked_until
		""";

	private static final String RECORD_SUCCESS_SQL = """
		DELETE FROM attempt_lockouts
		WHERE scope = ?
		  AND subject_key = ?
		""";

	private final JdbcTemplate jdbcTemplate;
	private final Clock clock;
	private final byte[] secretBytes;

	public AttemptLockoutService(
		JdbcTemplate jdbcTemplate,
		Clock clock,
		@Value("${app.aadhaar.hmac-secret}") String hmacSecret
	) {
		if (hmacSecret == null || hmacSecret.isBlank()) {
			throw new IllegalStateException("AADHAAR_HMAC_SECRET environment variable must be configured");
		}
		this.jdbcTemplate = Objects.requireNonNull(jdbcTemplate, "jdbcTemplate must not be null");
		this.clock = Objects.requireNonNull(clock, "clock must not be null");
		this.secretBytes = hmacSecret.getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Derives a collision-resistant 64-character lowercase hex subject key via domain-separated HMAC-SHA256.
	 */
	public String buildSubjectKey(String scope, String... parts) {
		String validScope = validateScope(scope);
		if (parts == null || parts.length == 0) {
			throw new IllegalArgumentException("Lockout key parts must not be empty");
		}
		StringBuilder payload = new StringBuilder(KEY_DOMAIN_PREFIX);
		appendLengthPrefixed(payload, validScope);
		for (String part : parts) {
			if (part == null || part.isBlank()) {
				throw new IllegalArgumentException("Lockout key input must not be blank");
			}
			appendLengthPrefixed(payload, part);
		}
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
			byte[] digest = mac.doFinal(payload.toString().getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to compute lockout subject key", ex);
		}
	}

	/**
	 * Returns true only while locked_until is strictly in the future relative to the injected clock.
	 */
	@Transactional(readOnly = true)
	public boolean isLocked(String scope, String subjectKey) {
		String validScope = validateScope(scope);
		String validKey = validateSubjectKey(subjectKey);
		OffsetDateTime now = OffsetDateTime.ofInstant(currentInstant(), ZoneOffset.UTC);
		Boolean locked = jdbcTemplate.queryForObject(
			IS_LOCKED_SQL,
			Boolean.class,
			validScope,
			validKey,
			now
		);
		return Boolean.TRUE.equals(locked);
	}

	/**
	 * Atomically records a failed attempt in its own REQUIRES_NEW transaction and locks on the 5th failure.
	 * While already locked, further failures do not increment the count or extend locked_until.
	 */
	@Transactional(propagation = Propagation.REQUIRES_NEW)
	public boolean recordFailure(String scope, String subjectKey) {
		String validScope = validateScope(scope);
		String validKey = validateSubjectKey(subjectKey);
		Instant nowInstant = currentInstant();
		OffsetDateTime now = OffsetDateTime.ofInstant(nowInstant, ZoneOffset.UTC);
		OffsetDateTime lockedUntil = OffsetDateTime.ofInstant(nowInstant.plus(LOCK_DURATION), ZoneOffset.UTC);

		List<OffsetDateTime> returned = jdbcTemplate.query(
			RECORD_FAILURE_SQL,
			(rs, rowNum) -> rs.getObject("locked_until", OffsetDateTime.class),
			UUID.randomUUID(),
			validScope,
			validKey,
			now,
			now,
			now,
			MAX_FAILED_ATTEMPTS,
			lockedUntil,
			now,
			now
		);
		if (returned.isEmpty()) {
			return true;
		}
		OffsetDateTime resultingLockedUntil = returned.get(0);
		return resultingLockedUntil != null && resultingLockedUntil.toInstant().isAfter(nowInstant);
	}

	/**
	 * Clears any lockout state for the scope and subject key by deleting the row.
	 */
	@Transactional
	public void recordSuccess(String scope, String subjectKey) {
		String validScope = validateScope(scope);
		String validKey = validateSubjectKey(subjectKey);
		jdbcTemplate.update(RECORD_SUCCESS_SQL, validScope, validKey);
	}

	private Instant currentInstant() {
		return clock.instant().truncatedTo(ChronoUnit.MICROS);
	}

	private static void appendLengthPrefixed(StringBuilder payload, String value) {
		payload.append('|').append(value.length()).append(':').append(value);
	}

	private static String validateScope(String scope) {
		if (scope == null || scope.isBlank() || scope.length() > MAX_SCOPE_LENGTH) {
			throw new IllegalArgumentException("Invalid lockout scope");
		}
		return scope.trim();
	}

	private static String validateSubjectKey(String subjectKey) {
		if (subjectKey == null || subjectKey.isBlank() || subjectKey.length() > MAX_SUBJECT_KEY_LENGTH) {
			throw new IllegalArgumentException("Invalid lockout subject key");
		}
		return subjectKey.trim();
	}

}
