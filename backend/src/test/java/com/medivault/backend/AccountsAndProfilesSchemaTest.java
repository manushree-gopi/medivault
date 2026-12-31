package com.medivault.backend;

import com.medivault.backend.access.AccessRole;
import com.medivault.backend.access.AccessStatus;
import com.medivault.backend.access.ProfileAccess;
import com.medivault.backend.access.ProfileAccessRepository;
import com.medivault.backend.access.ShareRelation;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.auth.OtpRequest;
import com.medivault.backend.auth.OtpRequestRepository;
import com.medivault.backend.auth.RefreshToken;
import com.medivault.backend.auth.RefreshTokenRepository;
import com.medivault.backend.hospital.Hospital;
import com.medivault.backend.hospital.HospitalRepository;
import com.medivault.backend.hospital.HospitalStatus;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileStatus;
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
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests verifying the V2 Flyway schema, PostgreSQL constraints, and JPA entity mappings.
 */
@Testcontainers
@SpringBootTest
class AccountsAndProfilesSchemaTest {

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
	private AccountRepository accountRepository;

	@Autowired
	private ProfileRepository profileRepository;

	@Autowired
	private ProfileAccessRepository profileAccessRepository;

	@Autowired
	private OtpRequestRepository otpRequestRepository;

	@Autowired
	private RefreshTokenRepository refreshTokenRepository;

	@Autowired
	private HospitalRepository hospitalRepository;

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", postgres::getJdbcUrl);
		registry.add("spring.datasource.username", postgres::getUsername);
		registry.add("spring.datasource.password", postgres::getPassword);
		registry.add("AADHAAR_HMAC_SECRET", () -> "test-aadhaar-hmac-secret-do-not-use-in-prod");
		registry.add("JWT_SECRET", () -> "test-jwt-secret-at-least-32-bytes-long");
	}

	@BeforeEach
	void cleanTables() {
		jdbcTemplate.execute("DELETE FROM refresh_tokens");
		jdbcTemplate.execute("DELETE FROM otp_requests");
		jdbcTemplate.execute("DELETE FROM profile_access");
		jdbcTemplate.execute("DELETE FROM profiles");
		jdbcTemplate.execute("DELETE FROM hospital_staff");
		jdbcTemplate.execute("DELETE FROM hospitals");
		jdbcTemplate.execute("DELETE FROM accounts");
	}

	@Test
	void migrationAppliesWithAllTablesAndIndexes() {
		Integer v2Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '2' AND success = true",
			Integer.class
		);
		assertThat(v2Applied).isEqualTo(1);

		Integer v3Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '3' AND success = true",
			Integer.class
		);
		assertThat(v3Applied).isEqualTo(1);

		Integer v8Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '8' AND success = true",
			Integer.class
		);
		assertThat(v8Applied).isEqualTo(1);

		List<String> tables = jdbcTemplate.queryForList(
			"""
				SELECT tablename
				FROM pg_tables
				WHERE schemaname = 'public'
				  AND tablename IN ('accounts', 'profiles', 'profile_access', 'otp_requests', 'refresh_tokens')
				""",
			String.class
		);
		assertThat(tables).containsExactlyInAnyOrder(
			"accounts",
			"profiles",
			"profile_access",
			"otp_requests",
			"refresh_tokens"
		);

		List<String> indexes = jdbcTemplate.queryForList(
			"""
				SELECT indexname
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND indexname IN (
					'idx_profiles_contact_mobile',
					'uq_profile_access_active_or_pending_account_profile',
					'uq_profile_access_active_owner',
					'idx_profile_access_profile_id',
					'idx_profile_access_account_id',
					'idx_otp_requests_mobile',
					'idx_refresh_tokens_account_id'
				  )
				""",
			String.class
		);
		assertThat(indexes).containsExactlyInAnyOrder(
			"idx_profiles_contact_mobile",
			"uq_profile_access_active_or_pending_account_profile",
			"uq_profile_access_active_owner",
			"idx_profile_access_profile_id",
			"idx_profile_access_account_id",
			"idx_otp_requests_mobile",
			"idx_refresh_tokens_account_id"
		);

		Integer oldIndexCount = jdbcTemplate.queryForObject(
			"""
				SELECT COUNT(*)
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND indexname = 'uq_profile_access_active_account_profile'
				""",
			Integer.class
		);
		assertThat(oldIndexCount).isZero();

		List<String> permissionColumns = jdbcTemplate.queryForList(
			"""
				SELECT column_name
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'profile_access'
				  AND column_name IN ('can_view', 'can_download')
				""",
			String.class
		);
		assertThat(permissionColumns).containsExactlyInAnyOrder("can_view", "can_download");
	}

	@Test
	void rejectsInvalidRoleOrStatusAndInvalidFormats() {
		Account account = createAndSaveAccount("9876543210");
		Profile profile = createAndSaveProfile("MV-0001", "9876543210", "hash-1");

		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status) VALUES (?, ?, 'ADMIN', 'ACTIVE')",
			profile.getId(),
			account.getId()
		)).isInstanceOf(DataIntegrityViolationException.class);

		// V8 allows PENDING alongside ACTIVE and REVOKED; other statuses remain rejected.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status) VALUES (?, ?, 'VIEWER', 'EXPIRED')",
			profile.getId(),
			account.getId()
		)).isInstanceOf(DataIntegrityViolationException.class);

		jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status) VALUES (?, ?, 'FAMILY', 'PENDING')",
			profile.getId(),
			account.getId()
		);
		Map<String, Object> pendingRow = jdbcTemplate.queryForMap(
			"SELECT status, can_view, can_download FROM profile_access WHERE profile_id = ? AND account_id = ?",
			profile.getId(),
			account.getId()
		);
		assertThat(pendingRow.get("status")).isEqualTo("PENDING");
		assertThat(pendingRow.get("can_view")).isEqualTo(true);
		assertThat(pendingRow.get("can_download")).isEqualTo(false);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO profiles (mv_id, full_name, dob, gender, contact_mobile, status)
				VALUES ('MV-0002', 'Test User', DATE '1990-01-01', 'MALE', '9876543210', 'ARCHIVED')
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO profiles (mv_id, full_name, dob, gender, contact_mobile, status)
				VALUES ('MV-0003', 'Test User', DATE '1990-01-01', 'UNKNOWN', '9876543210', 'ACTIVE')
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO accounts (mobile) VALUES ('12345')"
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO profiles (mv_id, full_name, dob, gender, contact_mobile, aadhaar_last4)
				VALUES ('MV-0004', 'Test User', DATE '1990-01-01', 'FEMALE', '9876543210', '12ab')
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO profiles (mv_id, full_name, dob, gender, contact_mobile, claim_attempts)
				VALUES ('MV-0005', 'Test User', DATE '1990-01-01', 'FEMALE', '9876543210', -1)
				"""
		)).isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void rejectsDuplicateMobile() {
		createAndSaveAccount("9123456789");

		Account duplicate = new Account();
		duplicate.setMobile("9123456789");

		assertThatThrownBy(() -> accountRepository.saveAndFlush(duplicate))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void rejectsTwoActiveOwnersForOneProfile() {
		Account ownerOne = createAndSaveAccount("9000000001");
		Account ownerTwo = createAndSaveAccount("9000000002");
		Profile profile = createAndSaveProfile("MV-0100", "9000000001", null);

		ProfileAccess firstOwner = createAccess(profile, ownerOne, AccessRole.OWNER, AccessStatus.ACTIVE, ownerOne);
		profileAccessRepository.saveAndFlush(firstOwner);

		ProfileAccess secondOwner = createAccess(profile, ownerTwo, AccessRole.OWNER, AccessStatus.ACTIVE, ownerOne);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(secondOwner))
			.isInstanceOf(DataIntegrityViolationException.class);

		// One account cannot hold multiple active access grants for the same profile.
		ProfileAccess duplicateActiveForSameAccount = createAccess(profile, ownerOne, AccessRole.VIEWER, AccessStatus.ACTIVE, ownerOne);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(duplicateActiveForSameAccount))
			.isInstanceOf(DataIntegrityViolationException.class);

		// A different account can hold a non-OWNER active role on the same profile.
		ProfileAccess guardianAccess = createAccess(profile, ownerTwo, AccessRole.GUARDIAN, AccessStatus.ACTIVE, ownerOne);
		profileAccessRepository.saveAndFlush(guardianAccess);

		// Revoking the existing OWNER allows assigning a new active OWNER.
		firstOwner.setStatus(AccessStatus.REVOKED);
		firstOwner.setRevokedAt(Instant.now());
		profileAccessRepository.saveAndFlush(firstOwner);

		Account ownerThree = createAndSaveAccount("9000000003");
		ProfileAccess transferredOwner = createAccess(profile, ownerThree, AccessRole.OWNER, AccessStatus.ACTIVE, ownerOne);
		profileAccessRepository.saveAndFlush(transferredOwner);
	}

	@Test
	void rejectsDuplicateAadhaarHashWhileAllowingMultipleNulls() {
		createAndSaveProfile("MV-0201", "9888888881", "sha256-aadhaar-hash-1");

		Profile duplicateHashProfile = new Profile();
		duplicateHashProfile.setMvId("MV-0202");
		duplicateHashProfile.setFullName("Duplicate Aadhaar");
		duplicateHashProfile.setDob(LocalDate.of(1992, 5, 14));
		duplicateHashProfile.setGender(Gender.FEMALE);
		duplicateHashProfile.setContactMobile("9888888882");
		duplicateHashProfile.setAadhaarLast4("4321");
		duplicateHashProfile.setAadhaarHash("sha256-aadhaar-hash-1");

		assertThatThrownBy(() -> profileRepository.saveAndFlush(duplicateHashProfile))
			.isInstanceOf(DataIntegrityViolationException.class);

		Profile nullHashOne = createAndSaveProfile("MV-0203", "9888888883", null);
		Profile nullHashTwo = createAndSaveProfile("MV-0204", "9888888884", null);
		assertThat(nullHashOne.getId()).isNotNull();
		assertThat(nullHashTwo.getId()).isNotNull();
	}

	@Test
	void persistsAndQueriesAllEntitiesThroughRepositories() {
		Account account = createAndSaveAccount("9777777777");
		account.setLastLoginAt(Instant.now());
		accountRepository.saveAndFlush(account);

		Hospital hospital = new Hospital();
		hospital.setName("City Care Hospital");
		hospital.setRegistrationNumber("REG-12345");
		hospital.setCity("Bengaluru");
		hospital.setStatus(HospitalStatus.ACTIVE);
		hospital.setCreatedByAccount(account);
		hospital = hospitalRepository.saveAndFlush(hospital);

		Profile profile = new Profile();
		profile.setMvId("MV-0301");
		profile.setFullName("Asha Rao");
		profile.setDob(LocalDate.of(1985, 8, 20));
		profile.setGender(Gender.FEMALE);
		profile.setRelation("SELF");
		profile.setContactMobile("9777777777");
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setAadhaarLast4("9876");
		profile.setAadhaarHash("sha256-unique-asha");
		profile.setCreatedByHospitalId(hospital.getId());
		profile = profileRepository.saveAndFlush(profile);

		ProfileAccess access = createAccess(profile, account, AccessRole.OWNER, AccessStatus.ACTIVE, account);
		access = profileAccessRepository.saveAndFlush(access);
		assertThat(access.isCanView()).isTrue();
		assertThat(access.isCanDownload()).isFalse();
		assertThat(access.isCanGenerateQr()).isFalse();

		OtpRequest otpRequest = new OtpRequest();
		otpRequest.setMobile("9777777777");
		otpRequest.setOtpHash("sha256-otp-hash");
		otpRequest.setExpiresAt(Instant.now().plus(5, ChronoUnit.MINUTES));
		otpRequest = otpRequestRepository.saveAndFlush(otpRequest);
		assertThat(otpRequest.getAttempts()).isZero();

		RefreshToken refreshToken = new RefreshToken();
		refreshToken.setAccount(account);
		refreshToken.setTokenHash("sha256-refresh-hash");
		refreshToken.setExpiresAt(Instant.now().plus(30, ChronoUnit.DAYS));
		refreshToken = refreshTokenRepository.saveAndFlush(refreshToken);

		assertThat(accountRepository.findByMobile("9777777777")).isPresent();
		assertThat(profileRepository.findByMvId("MV-0301")).isPresent();
		assertThat(profileRepository.findByContactMobile("9777777777")).hasSize(1);
		assertThat(profileRepository.findByAadhaarHash("sha256-unique-asha")).isPresent();
		assertThat(profileAccessRepository.findByAccount_IdAndStatus(account.getId(), AccessStatus.ACTIVE)).hasSize(1);
		assertThat(profileAccessRepository.findByProfile_IdAndStatus(profile.getId(), AccessStatus.ACTIVE)).hasSize(1);
		assertThat(profileAccessRepository.findByProfile_IdAndAccount_IdAndStatus(profile.getId(), account.getId(), AccessStatus.ACTIVE))
			.isPresent();
		assertThat(otpRequestRepository.findTopByMobileOrderByCreatedAtDesc("9777777777")).isPresent();
		assertThat(refreshTokenRepository.findByTokenHash("sha256-refresh-hash")).isPresent();
		assertThat(refreshTokenRepository.findByAccount_IdAndRevokedAtIsNull(account.getId())).hasSize(1);
		assertThat(refreshToken.getId()).isNotNull();
	}

	@Test
	void enforcesSingleActiveOrPendingGrantPerAccountAndProfile() {
		Account owner = createAndSaveAccount("9000000010");
		Account familyA = createAndSaveAccount("9000000011");
		Account familyB = createAndSaveAccount("9000000012");
		Profile profile = createAndSaveProfile("MV-0401", "9000000010", null);

		ProfileAccess activeFamilyA = createAccess(profile, familyA, AccessRole.FAMILY, AccessStatus.ACTIVE, owner);
		profileAccessRepository.saveAndFlush(activeFamilyA);

		// A second ACTIVE or PENDING row for the same (profile, account) is rejected.
		ProfileAccess secondActiveA = createAccess(profile, familyA, AccessRole.VIEWER, AccessStatus.ACTIVE, owner);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(secondActiveA))
			.isInstanceOf(DataIntegrityViolationException.class);

		ProfileAccess pendingAfterActiveA = createAccess(profile, familyA, AccessRole.FAMILY, AccessStatus.PENDING, owner);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(pendingAfterActiveA))
			.isInstanceOf(DataIntegrityViolationException.class);

		ProfileAccess pendingFamilyB = createAccess(profile, familyB, AccessRole.FAMILY, AccessStatus.PENDING, owner);
		profileAccessRepository.saveAndFlush(pendingFamilyB);

		ProfileAccess secondPendingB = createAccess(profile, familyB, AccessRole.VIEWER, AccessStatus.PENDING, owner);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(secondPendingB))
			.isInstanceOf(DataIntegrityViolationException.class);

		ProfileAccess activeAfterPendingB = createAccess(profile, familyB, AccessRole.FAMILY, AccessStatus.ACTIVE, owner);
		assertThatThrownBy(() -> profileAccessRepository.saveAndFlush(activeAfterPendingB))
			.isInstanceOf(DataIntegrityViolationException.class);

		// Revoking the existing row allows a new PENDING (or ACTIVE) row for the same account and profile.
		pendingFamilyB.setStatus(AccessStatus.REVOKED);
		pendingFamilyB.setRevokedAt(Instant.now());
		profileAccessRepository.saveAndFlush(pendingFamilyB);

		ProfileAccess reinvitedPendingB = createAccess(profile, familyB, AccessRole.FAMILY, AccessStatus.PENDING, owner);
		profileAccessRepository.saveAndFlush(reinvitedPendingB);
	}

	@Test
	void v8BackfillsCanDownloadForExistingOwnersOnly() {
		jdbcTemplate.execute("DROP SCHEMA IF EXISTS v8_backfill_test CASCADE");
		jdbcTemplate.execute("CREATE SCHEMA v8_backfill_test");
		try {
			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v8_backfill_test")
				.locations("classpath:db/migration")
				.target("7")
				.load()
				.migrate();

			UUID ownerAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v8_backfill_test.accounts (mobile) VALUES ('9111111111') RETURNING id",
				UUID.class
			);
			UUID familyAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v8_backfill_test.accounts (mobile) VALUES ('9111111112') RETURNING id",
				UUID.class
			);
			UUID viewerAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v8_backfill_test.accounts (mobile) VALUES ('9111111113') RETURNING id",
				UUID.class
			);
			UUID guardianAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v8_backfill_test.accounts (mobile) VALUES ('9111111114') RETURNING id",
				UUID.class
			);
			UUID profileId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v8_backfill_test.profiles (mv_id, full_name, dob, gender, contact_mobile)
					VALUES ('MV-V8TEST1', 'Pre V8 Patient', DATE '1990-02-02', 'MALE', '9111111111')
					RETURNING id
					""",
				UUID.class
			);

			UUID ownerAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v8_backfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'OWNER', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				ownerAccountId
			);
			UUID familyAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v8_backfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'FAMILY', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				familyAccountId
			);
			UUID viewerAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v8_backfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'VIEWER', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				viewerAccountId
			);
			UUID guardianAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v8_backfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'GUARDIAN', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				guardianAccountId
			);

			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v8_backfill_test")
				.locations("classpath:db/migration")
				.load()
				.migrate();

			Map<String, Object> ownerRow = jdbcTemplate.queryForMap(
				"SELECT can_view, can_download FROM v8_backfill_test.profile_access WHERE id = ?",
				ownerAccessId
			);
			assertThat(ownerRow.get("can_view")).isEqualTo(true);
			assertThat(ownerRow.get("can_download")).isEqualTo(true);

			for (UUID nonOwnerId : List.of(familyAccessId, viewerAccessId, guardianAccessId)) {
				Map<String, Object> row = jdbcTemplate.queryForMap(
					"SELECT can_view, can_download FROM v8_backfill_test.profile_access WHERE id = ?",
					nonOwnerId
				);
				assertThat(row.get("can_view")).isEqualTo(true);
				assertThat(row.get("can_download")).isEqualTo(false);
			}
		} finally {
			jdbcTemplate.execute("DROP SCHEMA IF EXISTS v8_backfill_test CASCADE");
		}
	}

	@Test
	void migrationV9AddsNullableShareLabelColumnsWithoutBackfillAndEnforcesCheckConstraints() {
		Integer v9Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '9' AND success = true",
			Integer.class
		);
		assertThat(v9Applied).isEqualTo(1);

		Map<String, Object> sharedNameCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'profile_access'
				  AND column_name = 'shared_name'
				"""
		);
		assertThat(sharedNameCol.get("is_nullable")).isEqualTo("YES");
		assertThat(((Number) sharedNameCol.get("character_maximum_length")).intValue()).isEqualTo(100);

		Map<String, Object> sharedRelationCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'profile_access'
				  AND column_name = 'shared_relation'
				"""
		);
		assertThat(sharedRelationCol.get("is_nullable")).isEqualTo("YES");
		assertThat(((Number) sharedRelationCol.get("character_maximum_length")).intValue()).isEqualTo(20);

		// Pre-V9 rows stay null after migrating from V8 to V9 (no backfill).
		jdbcTemplate.execute("DROP SCHEMA IF EXISTS v9_nobackfill_test CASCADE");
		jdbcTemplate.execute("CREATE SCHEMA v9_nobackfill_test");
		try {
			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v9_nobackfill_test")
				.locations("classpath:db/migration")
				.target("8")
				.load()
				.migrate();

			UUID ownerAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v9_nobackfill_test.accounts (mobile) VALUES ('9211111111') RETURNING id",
				UUID.class
			);
			UUID familyAccountId = jdbcTemplate.queryForObject(
				"INSERT INTO v9_nobackfill_test.accounts (mobile) VALUES ('9211111112') RETURNING id",
				UUID.class
			);
			UUID profileId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v9_nobackfill_test.profiles (mv_id, full_name, dob, gender, contact_mobile)
					VALUES ('MV-V9TEST1', 'Pre V9 Patient', DATE '1991-03-04', 'FEMALE', '9211111111')
					RETURNING id
					""",
				UUID.class
			);
			UUID ownerAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v9_nobackfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'OWNER', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				ownerAccountId
			);
			UUID familyAccessId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v9_nobackfill_test.profile_access (profile_id, account_id, role, status)
					VALUES (?, ?, 'FAMILY', 'ACTIVE')
					RETURNING id
					""",
				UUID.class,
				profileId,
				familyAccountId
			);

			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v9_nobackfill_test")
				.locations("classpath:db/migration")
				.load()
				.migrate();

			for (UUID rowId : List.of(ownerAccessId, familyAccessId)) {
				Map<String, Object> row = jdbcTemplate.queryForMap(
					"SELECT shared_name, shared_relation FROM v9_nobackfill_test.profile_access WHERE id = ?",
					rowId
				);
				assertThat(row.get("shared_name")).isNull();
				assertThat(row.get("shared_relation")).isNull();
			}
		} finally {
			jdbcTemplate.execute("DROP SCHEMA IF EXISTS v9_nobackfill_test CASCADE");
		}

		Account owner = createAndSaveAccount("9222222221");
		Profile profile = createAndSaveProfile("MV-V9CHK", "9222222221", null);

		// Valid 100-char name and every allowed ShareRelation persist cleanly.
		int idx = 0;
		for (ShareRelation relation : ShareRelation.values()) {
			Account target = createAndSaveAccount("922222223" + idx++);
			ProfileAccess access = createAccess(profile, target, AccessRole.FAMILY, AccessStatus.PENDING, owner);
			access.setSharedName("N".repeat(100));
			access.setSharedRelation(relation);
			ProfileAccess saved = profileAccessRepository.saveAndFlush(access);
			ProfileAccess loaded = profileAccessRepository.findById(saved.getId()).orElseThrow();
			assertThat(loaded.getSharedName()).hasSize(100);
			assertThat(loaded.getSharedRelation()).isEqualTo(relation);
		}

		Account badTarget = createAndSaveAccount("9222222299");
		UUID profileId = profile.getId();
		UUID badTargetId = badTarget.getId();

		// Blank names, names over 100 chars, and invalid relations are rejected at DB level.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status, shared_name) VALUES (?, ?, 'FAMILY', 'PENDING', '')",
			profileId,
			badTargetId
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status, shared_name) VALUES (?, ?, 'FAMILY', 'PENDING', '   ')",
			profileId,
			badTargetId
		)).isInstanceOf(DataIntegrityViolationException.class);

		String over100 = "x".repeat(101);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status, shared_name) VALUES (?, ?, 'FAMILY', 'PENDING', ?)",
			profileId,
			badTargetId,
			over100
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status, shared_relation) VALUES (?, ?, 'FAMILY', 'PENDING', 'COUSIN')",
			profileId,
			badTargetId
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"INSERT INTO profile_access (profile_id, account_id, role, status, shared_relation) VALUES (?, ?, 'FAMILY', 'PENDING', 'Father')",
			profileId,
			badTargetId
		)).isInstanceOf(DataIntegrityViolationException.class);
	}

	private Account createAndSaveAccount(String mobile) {
		Account account = new Account();
		account.setMobile(mobile);
		return accountRepository.saveAndFlush(account);
	}

	private Profile createAndSaveProfile(String mvId, String contactMobile, String aadhaarHash) {
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName("Patient " + mvId);
		profile.setDob(LocalDate.of(1990, 1, 1));
		profile.setGender(Gender.OTHER);
		profile.setContactMobile(contactMobile);
		profile.setAadhaarHash(aadhaarHash);
		if (aadhaarHash != null) {
			profile.setAadhaarLast4("1234");
		}
		return profileRepository.saveAndFlush(profile);
	}

	private ProfileAccess createAccess(
		Profile profile,
		Account account,
		AccessRole role,
		AccessStatus status,
		Account grantedBy
	) {
		ProfileAccess access = new ProfileAccess();
		access.setProfile(profile);
		access.setAccount(account);
		access.setRole(role);
		access.setStatus(status);
		access.setGrantedByAccount(grantedBy);
		return access;
	}

}
