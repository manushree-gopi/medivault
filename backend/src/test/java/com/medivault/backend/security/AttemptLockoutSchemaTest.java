package com.medivault.backend.security;

import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests verifying Flyway V11 attempt_lockouts schema, constraints, and additive safety.
 */
@Testcontainers
@SpringBootTest
class AttemptLockoutSchemaTest {

	private static final TimeZone ORIGINAL_TIME_ZONE = TimeZone.getDefault();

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
	private DataSource dataSource;

	@Autowired
	private AttemptLockoutRepository attemptLockoutRepository;

	@Autowired
	private Clock clock;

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
	void cleanTables() {
		jdbcTemplate.execute("TRUNCATE TABLE attempt_lockouts");
	}

	@Test
	void migrationV11AppliesTableConstraintsAndLeavesExistingDataUnchanged() {
		assertThat(clock).isNotInstanceOf(MutableClockTestConfig.MutableClock.class);

		Integer v11Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '11' AND success = true",
			Integer.class
		);
		assertThat(v11Applied).isEqualTo(1);

		List<String> tables = jdbcTemplate.queryForList(
			"""
				SELECT tablename
				FROM pg_tables
				WHERE schemaname = 'public'
				  AND tablename = 'attempt_lockouts'
				""",
			String.class
		);
		assertThat(tables).containsExactly("attempt_lockouts");

		Map<String, Object> scopeCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'attempt_lockouts'
				  AND column_name = 'scope'
				"""
		);
		assertThat(scopeCol.get("is_nullable")).isEqualTo("NO");
		assertThat(((Number) scopeCol.get("character_maximum_length")).intValue()).isEqualTo(40);

		Map<String, Object> subjectKeyCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'attempt_lockouts'
				  AND column_name = 'subject_key'
				"""
		);
		assertThat(subjectKeyCol.get("is_nullable")).isEqualTo("NO");
		assertThat(((Number) subjectKeyCol.get("character_maximum_length")).intValue()).isEqualTo(128);

		Map<String, Object> failedCountCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, column_default
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'attempt_lockouts'
				  AND column_name = 'failed_count'
				"""
		);
		assertThat(failedCountCol.get("is_nullable")).isEqualTo("NO");
		assertThat(failedCountCol.get("column_default").toString()).contains("0");

		Map<String, Object> lockedUntilCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'attempt_lockouts'
				  AND column_name = 'locked_until'
				"""
		);
		assertThat(lockedUntilCol.get("is_nullable")).isEqualTo("YES");

		List<String> constraints = jdbcTemplate.queryForList(
			"""
				SELECT constraint_name
				FROM information_schema.table_constraints
				WHERE constraint_schema = 'public'
				  AND table_name = 'attempt_lockouts'
				  AND constraint_name IN (
					'uk_attempt_lockouts_scope_subject_key',
					'chk_attempt_lockouts_failed_count_non_negative',
					'chk_attempt_lockouts_scope_not_blank',
					'chk_attempt_lockouts_subject_key_not_blank'
				  )
				""",
			String.class
		);
		assertThat(constraints).containsExactlyInAnyOrder(
			"uk_attempt_lockouts_scope_subject_key",
			"chk_attempt_lockouts_failed_count_non_negative",
			"chk_attempt_lockouts_scope_not_blank",
			"chk_attempt_lockouts_subject_key_not_blank"
		);

		jdbcTemplate.execute("DROP SCHEMA IF EXISTS v11_additive_test CASCADE");
		jdbcTemplate.execute("CREATE SCHEMA v11_additive_test");
		try {
			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v11_additive_test")
				.locations("classpath:db/migration")
				.target("10")
				.load()
				.migrate();

			UUID accountId = jdbcTemplate.queryForObject(
				"INSERT INTO v11_additive_test.accounts (mobile) VALUES ('9333333301') RETURNING id",
				UUID.class
			);
			UUID hospitalId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v11_additive_test.hospitals (name, registration_number, city, status, created_by_account_id)
					VALUES ('Pre V11 Hospital', 'REG-V11-01', 'Bengaluru', 'ACTIVE', ?)
					RETURNING id
					""",
				UUID.class,
				accountId
			);
			UUID staffId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v11_additive_test.hospital_staff (hospital_id, account_id, full_name, role)
					VALUES (?, ?, 'Desk Staff', 'FRONT_DESK')
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				accountId
			);
			UUID profileId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v11_additive_test.profiles (mv_id, full_name, dob, gender, contact_mobile, status, created_by_hospital_id)
					VALUES ('MV-V11TEST', 'Pre V11 Patient', DATE '1992-05-10', 'FEMALE', '9333333302', 'UNCLAIMED', ?)
					RETURNING id
					""",
				UUID.class,
				hospitalId
			);
			UUID linkId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v11_additive_test.hospital_patient_links (hospital_id, profile_id, status, linked_by_staff_id, hospital_patient_id, desk_name)
					VALUES (?, ?, 'ACTIVE', ?, 'HP-V11TEST1', 'Pre V11 Desk')
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				profileId,
				staffId
			);

			Long linkCountBefore = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM v11_additive_test.hospital_patient_links",
				Long.class
			);
			Long profileCountBefore = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM v11_additive_test.profiles",
				Long.class
			);

			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v11_additive_test")
				.locations("classpath:db/migration")
				.load()
				.migrate();

			Long linkCountAfter = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM v11_additive_test.hospital_patient_links",
				Long.class
			);
			Long profileCountAfter = jdbcTemplate.queryForObject(
				"SELECT COUNT(*) FROM v11_additive_test.profiles",
				Long.class
			);
			assertThat(linkCountAfter).isEqualTo(linkCountBefore).isEqualTo(1L);
			assertThat(profileCountAfter).isEqualTo(profileCountBefore).isEqualTo(1L);

			Map<String, Object> linkRow = jdbcTemplate.queryForMap(
				"""
					SELECT hospital_patient_id, desk_name, confirmed_at
					FROM v11_additive_test.hospital_patient_links
					WHERE id = ?
					""",
				linkId
			);
			assertThat(linkRow.get("hospital_patient_id")).isEqualTo("HP-V11TEST1");
			assertThat(linkRow.get("desk_name")).isEqualTo("Pre V11 Desk");
			assertThat(linkRow.get("confirmed_at")).isNull();
		} finally {
			jdbcTemplate.execute("DROP SCHEMA IF EXISTS v11_additive_test CASCADE");
		}
	}

	@Test
	void enforcesUniqueScopeAndSubjectKeyAndNonNegativeCheckConstraint() {
		AttemptLockout first = new AttemptLockout();
		first.setScope(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID);
		first.setSubjectKey("a".repeat(64));
		first.setFailedCount(0);
		first.setUpdatedAt(Instant.now());
		attemptLockoutRepository.saveAndFlush(first);

		// Duplicate (scope, subject_key) is rejected.
		AttemptLockout duplicate = new AttemptLockout();
		duplicate.setScope(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID);
		duplicate.setSubjectKey("a".repeat(64));
		duplicate.setFailedCount(1);
		duplicate.setUpdatedAt(Instant.now());
		assertThatThrownBy(() -> attemptLockoutRepository.saveAndFlush(duplicate))
			.isInstanceOf(DataIntegrityViolationException.class);

		// Same subject_key in a different scope succeeds.
		AttemptLockout differentScope = new AttemptLockout();
		differentScope.setScope(AttemptLockoutService.SCOPE_HOSPITAL_PATIENT_ID_ENTRY);
		differentScope.setSubjectKey("a".repeat(64));
		differentScope.setFailedCount(2);
		differentScope.setUpdatedAt(Instant.now());
		attemptLockoutRepository.saveAndFlush(differentScope);

		// Negative failed_count is rejected by chk_attempt_lockouts_failed_count_non_negative.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO attempt_lockouts (scope, subject_key, failed_count, updated_at)
				VALUES ('TEST_SCOPE', 'b', -1, now())
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);

		// Blank scope and blank subject_key are rejected by check constraints.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO attempt_lockouts (scope, subject_key, failed_count, updated_at)
				VALUES ('   ', 'b', 0, now())
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO attempt_lockouts (scope, subject_key, failed_count, updated_at)
				VALUES ('TEST_SCOPE', '   ', 0, now())
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);
	}

}
