package com.medivault.backend.security;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * End-to-end Testcontainers tests for AttemptLockoutService covering windowing, clock expiry,
 * REQUIRES_NEW rollback persistence, concurrency, key derivation, validation, and zero-leak logging.
 */
@Testcontainers
@SpringBootTest
@Import(MutableClockTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class AttemptLockoutServiceIntegrationTest {

	private static final TimeZone ORIGINAL_TIME_ZONE = TimeZone.getDefault();
	private static final Instant BASE_TIME = Instant.parse("2027-01-01T10:00:00Z");

	static {
		// Windows JVM on IST reports legacy "Asia/Calcutta", which Postgres 17 rejects in pgjdbc startup.
		if ("Asia/Calcutta".equals(ORIGINAL_TIME_ZONE.getID())) {
			TimeZone.setDefault(TimeZone.getTimeZone("Asia/Kolkata"));
		}
	}

	@Container
	static PostgreSQLContainer<?> postgres = new PostgreSQLContainer<>(
		DockerImageName.parse("pgvector/pgvector:1.0.0-pg17")
			.asCompatibleSubstituteFor("postgres")
	);

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private AttemptLockoutRepository attemptLockoutRepository;

	@Autowired
	private AttemptLockoutService attemptLockoutService;

	@Autowired
	private MutableClockTestConfig.MutableClock mutableClock;

	@Autowired
	private TransactionTemplate transactionTemplate;

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", postgres::getJdbcUrl);
		registry.add("spring.datasource.username", postgres::getUsername);
		registry.add("spring.datasource.password", postgres::getPassword);
		registry.add("AADHAAR_HMAC_SECRET", () -> "test-aadhaar-hmac-secret-do-not-use-in-prod");
		registry.add("JWT_SECRET", () -> "test-jwt-secret-at-least-32-bytes-long");
	}

	@BeforeEach
	void resetState() {
		jdbcTemplate.execute("TRUNCATE TABLE attempt_lockouts");
		mutableClock.setInstant(BASE_TIME);
	}

	@Test
	void fourFailuresRemainUnlockedAndFifthFailureLocks(CapturedOutput output) {
		String scope = "LOCKOUT_TEST_SCOPE_B";
		String rawMvId = "MV-TESTB123";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-b", rawMvId);

		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		for (int i = 1; i <= 4; i++) {
			boolean lockedAfterFailure = attemptLockoutService.recordFailure(scope, key);
			assertThat(lockedAfterFailure).isFalse();
			assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();
			AttemptLockout row = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
			assertThat(row.getFailedCount()).isEqualTo(i);
			assertThat(row.getLockedUntil()).isNull();
		}

		boolean lockedOnFifth = attemptLockoutService.recordFailure(scope, key);
		assertThat(lockedOnFifth).isTrue();
		assertThat(attemptLockoutService.isLocked(scope, key)).isTrue();

		AttemptLockout lockedRow = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
		assertThat(lockedRow.getFailedCount()).isEqualTo(5);
		assertThat(lockedRow.getLockedUntil()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));
		assertThat(lockedRow.getUpdatedAt()).isEqualTo(BASE_TIME);

		assertThat(output.getAll()).doesNotContain(scope, key, rawMvId);
	}

	@Test
	void furtherFailuresWhileLockedDoNotIncrementOrExtendLock(CapturedOutput output) {
		String scope = "LOCKOUT_TEST_SCOPE_C";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-c", "MV-TESTC123");

		for (int i = 0; i < 5; i++) {
			attemptLockoutService.recordFailure(scope, key);
		}
		Instant expectedLockedUntil = BASE_TIME.plus(Duration.ofMinutes(15));

		mutableClock.advance(Duration.ofMinutes(5));
		assertThat(attemptLockoutService.isLocked(scope, key)).isTrue();
		assertThat(attemptLockoutService.recordFailure(scope, key)).isTrue();
		assertThat(attemptLockoutService.recordFailure(scope, key)).isTrue();

		AttemptLockout row = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
		assertThat(row.getFailedCount()).isEqualTo(5);
		assertThat(row.getLockedUntil()).isEqualTo(expectedLockedUntil);
		assertThat(row.getUpdatedAt()).isEqualTo(BASE_TIME);

		assertThat(output.getAll()).doesNotContain(scope, key, "MV-TESTC123");
	}

	@Test
	void lockExpiresAtExactFifteenMinutesAndNextFailureStartsCountAtOne(CapturedOutput output) {
		String scope = "LOCKOUT_TEST_SCOPE_D";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-d", "MV-TESTD123");

		for (int i = 0; i < 5; i++) {
			attemptLockoutService.recordFailure(scope, key);
		}

		// 15 minutes minus 1 second: still locked.
		mutableClock.advance(Duration.ofMinutes(15).minusSeconds(1));
		assertThat(attemptLockoutService.isLocked(scope, key)).isTrue();

		// At exact 15 minutes: unlocked, and next failure starts a fresh count at 1.
		mutableClock.advance(Duration.ofSeconds(1));
		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		boolean lockedAfterResetFailure = attemptLockoutService.recordFailure(scope, key);
		assertThat(lockedAfterResetFailure).isFalse();
		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		AttemptLockout resetRow = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
		assertThat(resetRow.getFailedCount()).isEqualTo(1);
		assertThat(resetRow.getLockedUntil()).isNull();
		assertThat(resetRow.getUpdatedAt()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));

		assertThat(output.getAll()).doesNotContain(scope, key, "MV-TESTD123");
	}

	@Test
	void recordSuccessDeletesRowSoNextFailureStartsAtOne(CapturedOutput output) {
		String scope = "LOCKOUT_TEST_SCOPE_E";
		String key = attemptLockoutService.buildSubjectKey(scope, "profile-e", "account-e");

		for (int i = 0; i < 3; i++) {
			assertThat(attemptLockoutService.recordFailure(scope, key)).isFalse();
		}
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(scope, key))
			.get()
			.extracting(AttemptLockout::getFailedCount)
			.isEqualTo(3);

		attemptLockoutService.recordSuccess(scope, key);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(scope, key)).isEmpty();
		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		// Calling recordSuccess when no row exists is a safe no-op.
		attemptLockoutService.recordSuccess(scope, key);

		assertThat(attemptLockoutService.recordFailure(scope, key)).isFalse();
		AttemptLockout restarted = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
		assertThat(restarted.getFailedCount()).isEqualTo(1);
		assertThat(restarted.getLockedUntil()).isNull();

		assertThat(output.getAll()).doesNotContain(scope, key);
	}

	@Test
	void differentScopesAndKeysRemainCompletelyIndependent(CapturedOutput output) {
		String scopeOne = "LOCKOUT_SCOPE_ONE";
		String scopeTwo = "LOCKOUT_SCOPE_TWO";
		String sharedKey = "key-alpha-shared";
		String otherKey = "key-beta-other";

		for (int i = 0; i < 5; i++) {
			attemptLockoutService.recordFailure(scopeOne, sharedKey);
		}
		assertThat(attemptLockoutService.isLocked(scopeOne, sharedKey)).isTrue();
		assertThat(attemptLockoutService.isLocked(scopeTwo, sharedKey)).isFalse();
		assertThat(attemptLockoutService.isLocked(scopeOne, otherKey)).isFalse();

		assertThat(attemptLockoutService.recordFailure(scopeTwo, sharedKey)).isFalse();
		assertThat(attemptLockoutService.recordFailure(scopeOne, otherKey)).isFalse();

		attemptLockoutService.recordSuccess(scopeTwo, sharedKey);
		assertThat(attemptLockoutService.isLocked(scopeOne, sharedKey)).isTrue();
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(scopeOne, otherKey))
			.get()
			.extracting(AttemptLockout::getFailedCount)
			.isEqualTo(1);

		assertThat(output.getAll()).doesNotContain(scopeOne, scopeTwo, sharedKey, otherKey);
	}

	@Test
	void recordFailurePersistsWhenCallerTransactionRollsBack(CapturedOutput output) {
		String scope = "LOCKOUT_TEST_SCOPE_G";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-g", "MV-ROLLBACK1");

		assertThatThrownBy(() -> transactionTemplate.executeWithoutResult(status -> {
			boolean locked = attemptLockoutService.recordFailure(scope, key);
			assertThat(locked).isFalse();
			throw new IllegalStateException("Caller transaction aborted");
		}))
			.isInstanceOf(IllegalStateException.class)
			.hasMessage("Caller transaction aborted");

		AttemptLockout persisted = attemptLockoutRepository.findByScopeAndSubjectKey(scope, key).orElseThrow();
		assertThat(persisted.getFailedCount()).isEqualTo(1);
		assertThat(persisted.getLockedUntil()).isNull();
		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		assertThat(output.getAll()).doesNotContain(scope, key, "MV-ROLLBACK1");
	}

	@Test
	void tenSimultaneousFailuresEndLockedAtFiveWithoutLostUpdatesOrDuplicates(CapturedOutput output) throws Exception {
		String scope = "LOCKOUT_TEST_SCOPE_H10";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-h10", "MV-CONC10");

		int threadCount = 10;
		CountDownLatch readyLatch = new CountDownLatch(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		try {
			List<Future<Boolean>> futures = new ArrayList<>(threadCount);
			Callable<Boolean> task = () -> {
				readyLatch.countDown();
				assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
				return attemptLockoutService.recordFailure(scope, key);
			};
			for (int i = 0; i < threadCount; i++) {
				futures.add(executor.submit(task));
			}
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();

			for (Future<Boolean> future : futures) {
				future.get(15, TimeUnit.SECONDS);
			}
		} finally {
			executor.shutdownNow();
		}

		List<AttemptLockout> allRows = attemptLockoutRepository.findAll();
		assertThat(allRows).hasSize(1);
		AttemptLockout finalRow = allRows.get(0);
		assertThat(finalRow.getScope()).isEqualTo(scope);
		assertThat(finalRow.getSubjectKey()).isEqualTo(key);
		assertThat(finalRow.getFailedCount()).isEqualTo(5);
		assertThat(finalRow.getLockedUntil()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));
		assertThat(attemptLockoutService.isLocked(scope, key)).isTrue();

		assertThat(output.getAll()).doesNotContain(scope, key, "MV-CONC10");
	}

	@Test
	void fourSimultaneousFailuresEndAtFourWithoutLostUpdates(CapturedOutput output) throws Exception {
		String scope = "LOCKOUT_TEST_SCOPE_H4";
		String key = attemptLockoutService.buildSubjectKey(scope, "hosp-h4", "MV-CONC04");

		int threadCount = 4;
		CountDownLatch readyLatch = new CountDownLatch(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		try {
			List<Future<Boolean>> futures = new ArrayList<>(threadCount);
			Callable<Boolean> task = () -> {
				readyLatch.countDown();
				assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
				return attemptLockoutService.recordFailure(scope, key);
			};
			for (int i = 0; i < threadCount; i++) {
				futures.add(executor.submit(task));
			}
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();

			for (Future<Boolean> future : futures) {
				assertThat(future.get(15, TimeUnit.SECONDS)).isFalse();
			}
		} finally {
			executor.shutdownNow();
		}

		List<AttemptLockout> allRows = attemptLockoutRepository.findAll();
		assertThat(allRows).hasSize(1);
		AttemptLockout finalRow = allRows.get(0);
		assertThat(finalRow.getFailedCount()).isEqualTo(4);
		assertThat(finalRow.getLockedUntil()).isNull();
		assertThat(attemptLockoutService.isLocked(scope, key)).isFalse();

		assertThat(output.getAll()).doesNotContain(scope, key, "MV-CONC04");
	}

	@Test
	void keyDerivationValidationAndLogsNeverLeakInputsScopesOrKeys(CapturedOutput output) {
		String sensitiveMvId = "MV-SENSITIVE99";
		String sensitiveHpId = "HP-SENSITIVE88";
		String sensitiveMobile = "9876501234";
		String sensitiveName = "Ananya Deshmukh";
		String scope = AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID;

		String key1 = attemptLockoutService.buildSubjectKey(scope, sensitiveMvId, sensitiveHpId, sensitiveMobile, sensitiveName);
		String key2 = attemptLockoutService.buildSubjectKey(scope, sensitiveMvId, sensitiveHpId, sensitiveMobile, sensitiveName);
		assertThat(key1).isEqualTo(key2).hasSize(64).matches("^[0-9a-f]{64}$");
		assertThat(key1).doesNotContain(sensitiveMvId, sensitiveHpId, sensitiveMobile, sensitiveName);

		assertThat(attemptLockoutService.buildSubjectKey(scope, "ab", "c"))
			.isNotEqualTo(attemptLockoutService.buildSubjectKey(scope, "a", "bc"));

		attemptLockoutService.recordFailure(scope, key1);
		assertThat(attemptLockoutService.isLocked(scope, key1)).isFalse();

		String overlongScope = "X".repeat(41);
		String overlongKey = "Y".repeat(129);
		assertThatThrownBy(() -> attemptLockoutService.isLocked(overlongScope, key1))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongScope));
		assertThatThrownBy(() -> attemptLockoutService.recordFailure("   ", key1))
			.isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> attemptLockoutService.recordSuccess(scope, overlongKey))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongKey));

		assertThat(output.getAll()).doesNotContain(
			scope,
			key1,
			sensitiveMvId,
			sensitiveHpId,
			sensitiveMobile,
			sensitiveName,
			overlongScope,
			overlongKey
		);
	}

}
