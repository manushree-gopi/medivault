package com.medivault.backend.security;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Fast unit tests (no Docker) for AttemptLockoutService key derivation, input validation, and constants.
 */
class AttemptLockoutServiceTest {

	private static final String TEST_SECRET = "test-aadhaar-hmac-secret-do-not-use-in-prod";

	private JdbcTemplate jdbcTemplate;
	private AttemptLockoutService attemptLockoutService;

	@BeforeEach
	void setUp() {
		jdbcTemplate = new JdbcTemplate();
		Clock fixedClock = Clock.fixed(Instant.parse("2027-01-01T10:00:00Z"), ZoneOffset.UTC);
		attemptLockoutService = new AttemptLockoutService(jdbcTemplate, fixedClock, TEST_SECRET);
	}

	@Test
	void exposesConfiguredLockoutConstantsAndRequiresNonBlankSecret() {
		assertThat(AttemptLockoutService.MAX_FAILED_ATTEMPTS).isEqualTo(5);
		assertThat(AttemptLockoutService.LOCK_DURATION).isEqualTo(Duration.ofMinutes(15));
		assertThat(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID).isEqualTo("HOSPITAL_LINK_BY_MV_ID");
		assertThat(AttemptLockoutService.SCOPE_HOSPITAL_PATIENT_ID_ENTRY).isEqualTo("HOSPITAL_PATIENT_ID_ENTRY");

		Clock fixedClock = Clock.fixed(Instant.parse("2027-01-01T10:00:00Z"), ZoneOffset.UTC);
		assertThatThrownBy(() -> new AttemptLockoutService(jdbcTemplate, fixedClock, null))
			.isInstanceOf(IllegalStateException.class);
		assertThatThrownBy(() -> new AttemptLockoutService(jdbcTemplate, fixedClock, "   "))
			.isInstanceOf(IllegalStateException.class);
	}

	@Test
	void buildSubjectKeyIsDeterministicDistinctAndCollisionFree() {
		String scopeA = AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID;
		String scopeB = AttemptLockoutService.SCOPE_HOSPITAL_PATIENT_ID_ENTRY;
		String mvId = "MV-7QK4M2XD";
		String hospitalId = "11111111-1111-1111-1111-111111111111";

		String keyOne = attemptLockoutService.buildSubjectKey(scopeA, hospitalId, mvId);
		String keyTwo = attemptLockoutService.buildSubjectKey(scopeA, hospitalId, mvId);
		assertThat(keyOne)
			.isEqualTo(keyTwo)
			.hasSize(64)
			.matches("^[0-9a-f]{64}$")
			.doesNotContain(scopeA, hospitalId, mvId);

		String differentScope = attemptLockoutService.buildSubjectKey(scopeB, hospitalId, mvId);
		String differentPart = attemptLockoutService.buildSubjectKey(scopeA, hospitalId, "MV-OTHER999");
		assertThat(differentScope).isNotEqualTo(keyOne);
		assertThat(differentPart).isNotEqualTo(keyOne);

		String shiftedLeft = attemptLockoutService.buildSubjectKey(scopeA, "ab", "c");
		String shiftedRight = attemptLockoutService.buildSubjectKey(scopeA, "a", "bc");
		assertThat(shiftedLeft).isNotEqualTo(shiftedRight);

		String delimiterInjectionA = attemptLockoutService.buildSubjectKey(scopeA, "a|1:b", "c");
		String delimiterInjectionB = attemptLockoutService.buildSubjectKey(scopeA, "a", "b|1:c");
		assertThat(delimiterInjectionA).isNotEqualTo(delimiterInjectionB);
	}

	@Test
	void blankOrOverlongScopeOrSubjectKeyThrowsWithoutLeakingInputValues() {
		String validScope = "VALID_SCOPE";
		String validKey = "a".repeat(64);
		String overlongScope = "S".repeat(41);
		String overlongKey = "K".repeat(129);
		String blankPadded = "   ";
		String secretPart = "MV-SECRET-99";

		for (String badScope : new String[]{null, "", blankPadded, overlongScope}) {
			assertThatThrownBy(() -> attemptLockoutService.isLocked(badScope, validKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongScope, validKey));

			assertThatThrownBy(() -> attemptLockoutService.recordFailure(badScope, validKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongScope, validKey));

			assertThatThrownBy(() -> attemptLockoutService.recordSuccess(badScope, validKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongScope, validKey));

			assertThatThrownBy(() -> attemptLockoutService.buildSubjectKey(badScope, secretPart))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongScope, secretPart));
		}

		for (String badKey : new String[]{null, "", blankPadded, overlongKey}) {
			assertThatThrownBy(() -> attemptLockoutService.isLocked(validScope, badKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongKey, validScope));

			assertThatThrownBy(() -> attemptLockoutService.recordFailure(validScope, badKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongKey, validScope));

			assertThatThrownBy(() -> attemptLockoutService.recordSuccess(validScope, badKey))
				.isInstanceOf(IllegalArgumentException.class)
				.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(overlongKey, validScope));
		}

		assertThatThrownBy(() -> attemptLockoutService.buildSubjectKey(validScope))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(validScope));
		assertThatThrownBy(() -> attemptLockoutService.buildSubjectKey(validScope, (String[]) null))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(validScope));
		assertThatThrownBy(() -> attemptLockoutService.buildSubjectKey(validScope, secretPart, blankPadded))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(validScope, secretPart));
		assertThatThrownBy(() -> attemptLockoutService.buildSubjectKey(validScope, (String) null))
			.isInstanceOf(IllegalArgumentException.class)
			.satisfies(ex -> assertThat(ex.getMessage()).doesNotContain(validScope));
	}

}
