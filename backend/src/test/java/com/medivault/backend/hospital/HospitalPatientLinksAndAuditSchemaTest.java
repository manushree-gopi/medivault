package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditLog;
import com.medivault.backend.audit.AuditLogRepository;
import com.medivault.backend.audit.AuditService;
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
import org.springframework.dao.DataAccessException;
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
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests verifying the V5 Flyway migration, hospital_patient_links constraints,
 * and append-only trigger enforcement on audit_logs.
 */
@Testcontainers
@SpringBootTest
class HospitalPatientLinksAndAuditSchemaTest {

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
	private HospitalRepository hospitalRepository;

	@Autowired
	private HospitalStaffRepository hospitalStaffRepository;

	@Autowired
	private ProfileRepository profileRepository;

	@Autowired
	private HospitalPatientLinkRepository hospitalPatientLinkRepository;

	@Autowired
	private AuditLogRepository auditLogRepository;

	@Autowired
	private AuditService auditService;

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
		jdbcTemplate.execute(
			"TRUNCATE TABLE prescription_items, visits, refresh_tokens, otp_requests, profile_access, hospital_patient_links, audit_logs, profiles, hospital_staff, hospitals, accounts"
		);
	}

	@Test
	void migrationV5AppliesTablesIndexesAndTrigger() {
		Integer v5Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '5' AND success = true",
			Integer.class
		);
		assertThat(v5Applied).isEqualTo(1);

		List<String> tables = jdbcTemplate.queryForList(
			"""
				SELECT tablename
				FROM pg_tables
				WHERE schemaname = 'public'
				  AND tablename IN ('hospital_patient_links', 'audit_logs')
				""",
			String.class
		);
		assertThat(tables).containsExactlyInAnyOrder("hospital_patient_links", "audit_logs");

		List<String> indexes = jdbcTemplate.queryForList(
			"""
				SELECT indexname
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND indexname IN (
					'uq_hospital_patient_links_active_hospital_profile',
					'idx_hospital_patient_links_hospital_id',
					'idx_hospital_patient_links_profile_id',
					'idx_audit_logs_actor_account_id',
					'idx_audit_logs_hospital_id',
					'idx_audit_logs_profile_id',
					'idx_audit_logs_created_at'
				  )
				""",
			String.class
		);
		assertThat(indexes).containsExactlyInAnyOrder(
			"uq_hospital_patient_links_active_hospital_profile",
			"idx_hospital_patient_links_hospital_id",
			"idx_hospital_patient_links_profile_id",
			"idx_audit_logs_actor_account_id",
			"idx_audit_logs_hospital_id",
			"idx_audit_logs_profile_id",
			"idx_audit_logs_created_at"
		);
	}

	@Test
	void enforcesLinkCheckConstraintAndPartialUniqueIndex() {
		Account account = new Account();
		account.setMobile("9876543210");
		account = accountRepository.saveAndFlush(account);

		Hospital hospital = new Hospital();
		hospital.setName("City Care");
		hospital.setRegistrationNumber("REG-101");
		hospital.setCity("Bengaluru");
		hospital.setStatus(HospitalStatus.ACTIVE);
		hospital.setCreatedByAccount(account);
		hospital = hospitalRepository.saveAndFlush(hospital);

		HospitalStaff staff = new HospitalStaff();
		staff.setHospital(hospital);
		staff.setAccount(account);
		staff.setFullName("Front Desk One");
		staff.setRole(HospitalRole.FRONT_DESK);
		staff = hospitalStaffRepository.saveAndFlush(staff);

		Profile profile = new Profile();
		profile.setMvId("MV-LINK0001");
		profile.setFullName("Asha Rao");
		profile.setDob(LocalDate.of(1990, 1, 1));
		profile.setGender(Gender.FEMALE);
		profile.setContactMobile("9876543299");
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setCreatedByHospitalId(hospital.getId());
		profile = profileRepository.saveAndFlush(profile);

		UUID hospitalId = hospital.getId();
		UUID profileId = profile.getId();
		UUID staffId = staff.getId();

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_patient_links (hospital_id, profile_id, status, linked_by_staff_id)
				VALUES (?, ?, 'ARCHIVED', ?)
				""",
			hospitalId,
			profileId,
			staffId
		)).isInstanceOf(DataIntegrityViolationException.class);

		HospitalPatientLink activeLink = new HospitalPatientLink();
		activeLink.setHospital(hospital);
		activeLink.setProfile(profile);
		activeLink.setLinkedByStaff(staff);
		activeLink = hospitalPatientLinkRepository.saveAndFlush(activeLink);
		assertThat(activeLink.getStatus()).isEqualTo(HospitalPatientLinkStatus.ACTIVE);
		assertThat(activeLink.getLinkedAt()).isNotNull();

		// Partial unique index rejects a second ACTIVE link for the same (hospital_id, profile_id).
		HospitalPatientLink duplicateActive = new HospitalPatientLink();
		duplicateActive.setHospital(hospital);
		duplicateActive.setProfile(profile);
		duplicateActive.setLinkedByStaff(staff);
		assertThatThrownBy(() -> hospitalPatientLinkRepository.saveAndFlush(duplicateActive))
			.isInstanceOf(DataIntegrityViolationException.class);

		// Once marked UNLINKED, a new ACTIVE link can be created.
		activeLink.setStatus(HospitalPatientLinkStatus.UNLINKED);
		activeLink.setUnlinkedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(activeLink);

		HospitalPatientLink relinked = new HospitalPatientLink();
		relinked.setHospital(hospital);
		relinked.setProfile(profile);
		relinked.setLinkedByStaff(staff);
		relinked = hospitalPatientLinkRepository.saveAndFlush(relinked);
		assertThat(relinked.getId()).isNotNull();
	}

	@Test
	void auditLogsIsAppendOnlyAndRejectsUpdateAndDelete() {
		Account actor = new Account();
		actor.setMobile("9876543210");
		actor = accountRepository.saveAndFlush(actor);

		UUID hospitalId = UUID.randomUUID();
		UUID profileId = UUID.randomUUID();

		AuditLog entry = auditService.log(actor, hospitalId, profileId, AuditService.HOSPITAL_PROFILE_CREATED);
		assertThat(entry.getId()).isNotNull();
		assertThat(entry.getCreatedAt()).isNotNull();
		assertThat(entry.getAction()).isEqualTo("HOSPITAL_PROFILE_CREATED");

		// Nullable fields also succeed for system-level audit events.
		AuditLog nullableEntry = auditService.log(null, null, null, "SYSTEM_CHECK");
		assertThat(nullableEntry.getId()).isNotNull();

		UUID entryId = entry.getId();
		assertThatThrownBy(() -> jdbcTemplate.update(
			"UPDATE audit_logs SET action = 'TAMPERED' WHERE id = ?",
			entryId
		)).isInstanceOf(DataAccessException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"DELETE FROM audit_logs WHERE id = ?",
			entryId
		)).isInstanceOf(DataAccessException.class);

		AuditLog persisted = auditLogRepository.findById(entryId).orElseThrow();
		assertThat(persisted.getAction()).isEqualTo("HOSPITAL_PROFILE_CREATED");
		assertThat(persisted.getHospitalId()).isEqualTo(hospitalId);
		assertThat(persisted.getProfileId()).isEqualTo(profileId);
		assertThat(auditLogRepository.count()).isEqualTo(2);
	}

	@Test
	void migrationV10BackfillsConfirmedAtFromLinkedAtWithoutDatabaseDefault() {
		Integer v10Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '10' AND success = true",
			Integer.class
		);
		assertThat(v10Applied).isEqualTo(1);

		Map<String, Object> hospitalPatientIdCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length, column_default
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'hospital_patient_links'
				  AND column_name = 'hospital_patient_id'
				"""
		);
		assertThat(hospitalPatientIdCol.get("is_nullable")).isEqualTo("YES");
		assertThat(((Number) hospitalPatientIdCol.get("character_maximum_length")).intValue()).isEqualTo(64);
		assertThat(hospitalPatientIdCol.get("column_default")).isNull();

		Map<String, Object> deskNameCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length, column_default
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'hospital_patient_links'
				  AND column_name = 'desk_name'
				"""
		);
		assertThat(deskNameCol.get("is_nullable")).isEqualTo("YES");
		assertThat(((Number) deskNameCol.get("character_maximum_length")).intValue()).isEqualTo(255);
		assertThat(deskNameCol.get("column_default")).isNull();

		Map<String, Object> confirmedAtCol = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, column_default
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'hospital_patient_links'
				  AND column_name = 'confirmed_at'
				"""
		);
		assertThat(confirmedAtCol.get("is_nullable")).isEqualTo("YES");
		assertThat(confirmedAtCol.get("column_default")).isNull();

		Integer uniqueIndexCount = jdbcTemplate.queryForObject(
			"""
				SELECT COUNT(*)
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND tablename = 'hospital_patient_links'
				  AND indexname = 'uq_hospital_patient_links_hospital_patient_id'
				""",
			Integer.class
		);
		assertThat(uniqueIndexCount).isEqualTo(1);

		jdbcTemplate.execute("DROP SCHEMA IF EXISTS v10_backfill_test CASCADE");
		jdbcTemplate.execute("CREATE SCHEMA v10_backfill_test");
		try {
			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v10_backfill_test")
				.locations("classpath:db/migration")
				.target("9")
				.load()
				.migrate();

			UUID accountId = jdbcTemplate.queryForObject(
				"INSERT INTO v10_backfill_test.accounts (mobile) VALUES ('9111111101') RETURNING id",
				UUID.class
			);
			UUID hospitalId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.hospitals (name, registration_number, city, status, created_by_account_id)
					VALUES ('Pre V10 Hospital', 'REG-V10-01', 'Bengaluru', 'ACTIVE', ?)
					RETURNING id
					""",
				UUID.class,
				accountId
			);
			UUID staffId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.hospital_staff (hospital_id, account_id, full_name, role)
					VALUES (?, ?, 'Desk Staff', 'FRONT_DESK')
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				accountId
			);
			UUID profileOneId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.profiles (mv_id, full_name, dob, gender, contact_mobile, status, created_by_hospital_id)
					VALUES ('MV-V10OLD1', 'Old Active Patient', DATE '1990-01-01', 'FEMALE', '9111111102', 'UNCLAIMED', ?)
					RETURNING id
					""",
				UUID.class,
				hospitalId
			);
			UUID profileTwoId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.profiles (mv_id, full_name, dob, gender, contact_mobile, status, created_by_hospital_id)
					VALUES ('MV-V10OLD2', 'Old Unlinked Patient', DATE '1991-02-02', 'MALE', '9111111103', 'UNCLAIMED', ?)
					RETURNING id
					""",
				UUID.class,
				hospitalId
			);

			UUID activeLinkId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.hospital_patient_links (hospital_id, profile_id, status, linked_by_staff_id, linked_at)
					VALUES (?, ?, 'ACTIVE', ?, TIMESTAMPTZ '2026-01-15T10:30:00Z')
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				profileOneId,
				staffId
			);
			UUID unlinkedLinkId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.hospital_patient_links (hospital_id, profile_id, status, linked_by_staff_id, linked_at, unlinked_at)
					VALUES (?, ?, 'UNLINKED', ?, TIMESTAMPTZ '2026-02-20T14:45:00Z', TIMESTAMPTZ '2026-03-01T09:00:00Z')
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				profileTwoId,
				staffId
			);

			Flyway.configure()
				.dataSource(dataSource)
				.schemas("v10_backfill_test")
				.locations("classpath:db/migration")
				.load()
				.migrate();

			for (UUID oldLinkId : List.of(activeLinkId, unlinkedLinkId)) {
				Map<String, Object> row = jdbcTemplate.queryForMap(
					"""
						SELECT confirmed_at, linked_at, hospital_patient_id, desk_name
						FROM v10_backfill_test.hospital_patient_links
						WHERE id = ?
						""",
					oldLinkId
				);
				assertThat(row.get("confirmed_at")).isNotNull();
				assertThat(row.get("confirmed_at")).isEqualTo(row.get("linked_at"));
				assertThat(row.get("hospital_patient_id")).isNull();
				assertThat(row.get("desk_name")).isNull();
			}

			// New inserts without confirmed_at keep confirmed_at null (independent of status = 'ACTIVE').
			UUID newPostV10LinkId = jdbcTemplate.queryForObject(
				"""
					INSERT INTO v10_backfill_test.hospital_patient_links (hospital_id, profile_id, status, linked_by_staff_id)
					VALUES (?, ?, 'ACTIVE', ?)
					RETURNING id
					""",
				UUID.class,
				hospitalId,
				profileTwoId,
				staffId
			);
			Map<String, Object> newRow = jdbcTemplate.queryForMap(
				"SELECT status, confirmed_at FROM v10_backfill_test.hospital_patient_links WHERE id = ?",
				newPostV10LinkId
			);
			assertThat(newRow.get("status")).isEqualTo("ACTIVE");
			assertThat(newRow.get("confirmed_at")).isNull();
		} finally {
			jdbcTemplate.execute("DROP SCHEMA IF EXISTS v10_backfill_test CASCADE");
		}
	}

	@Test
	void enforcesUniqueNonNullHospitalPatientIdWhileAllowingMultipleNulls() {
		Account account = createAndSaveAccount("9876543210");
		Hospital hospitalA = createAndSaveHospital("Hospital A", "REG-V10-A", account);
		Hospital hospitalB = createAndSaveHospital("Hospital B", "REG-V10-B", account);
		HospitalStaff staffA = createAndSaveFrontDesk(hospitalA, account, "Desk A");
		HospitalStaff staffB = createAndSaveFrontDesk(hospitalB, account, "Desk B");

		Profile profileOne = createAndSaveProfile("MV-HPID01", "Patient One", "9000000001", hospitalA.getId());
		Profile profileTwo = createAndSaveProfile("MV-HPID02", "Patient Two", "9000000002", hospitalA.getId());
		Profile profileThree = createAndSaveProfile("MV-HPID03", "Patient Three", "9000000003", hospitalA.getId());
		Profile profileFour = createAndSaveProfile("MV-HPID04", "Patient Four", "9000000004", hospitalA.getId());

		// Multiple links with null hospital_patient_id succeed.
		HospitalPatientLink nullOne = createAndSaveLink(hospitalA, profileOne, staffA, HospitalPatientLinkStatus.ACTIVE, null, null, null);
		HospitalPatientLink nullTwo = createAndSaveLink(hospitalA, profileTwo, staffA, HospitalPatientLinkStatus.ACTIVE, null, null, null);
		HospitalPatientLink nullThree = createAndSaveLink(hospitalB, profileOne, staffB, HospitalPatientLinkStatus.ACTIVE, null, null, null);
		assertThat(nullOne.getId()).isNotNull();
		assertThat(nullTwo.getId()).isNotNull();
		assertThat(nullThree.getId()).isNotNull();

		// Non-null hospital_patient_id and 255-char desk_name persist cleanly.
		String maxDeskName = "D".repeat(255);
		HospitalPatientLink assigned = createAndSaveLink(
			hospitalB,
			profileTwo,
			staffB,
			HospitalPatientLinkStatus.ACTIVE,
			"HP-7QK4M2XD",
			maxDeskName,
			null
		);
		HospitalPatientLink loaded = hospitalPatientLinkRepository.findById(assigned.getId()).orElseThrow();
		assertThat(loaded.getHospitalPatientId()).isEqualTo("HP-7QK4M2XD");
		assertThat(loaded.getDeskName()).isEqualTo(maxDeskName);
		assertThat(loaded.getConfirmedAt()).isNull();

		// Duplicate non-null hospital_patient_id fails across hospitals and statuses.
		HospitalPatientLink duplicateActive = new HospitalPatientLink();
		duplicateActive.setHospital(hospitalA);
		duplicateActive.setProfile(profileThree);
		duplicateActive.setLinkedByStaff(staffA);
		duplicateActive.setHospitalPatientId("HP-7QK4M2XD");
		assertThatThrownBy(() -> hospitalPatientLinkRepository.saveAndFlush(duplicateActive))
			.isInstanceOf(DataIntegrityViolationException.class);

		HospitalPatientLink duplicateUnlinked = new HospitalPatientLink();
		duplicateUnlinked.setHospital(hospitalA);
		duplicateUnlinked.setProfile(profileFour);
		duplicateUnlinked.setStatus(HospitalPatientLinkStatus.UNLINKED);
		duplicateUnlinked.setUnlinkedAt(Instant.now());
		duplicateUnlinked.setLinkedByStaff(staffA);
		duplicateUnlinked.setHospitalPatientId("HP-7QK4M2XD");
		assertThatThrownBy(() -> hospitalPatientLinkRepository.saveAndFlush(duplicateUnlinked))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	@Test
	void unlinkedLinkPermitsNewActiveUnconfirmedLinkWithFreshHpIdEvenAtCreatingHospital() {
		Account account = createAndSaveAccount("9876543210");
		Hospital creatingHospital = createAndSaveHospital("Creating Hospital", "REG-UNLINK-SCH", account);
		HospitalStaff staff = createAndSaveFrontDesk(creatingHospital, account, "Desk A");
		Profile profile = createAndSaveProfile("MV-RELINK1", "Patient Relink", "9000000009", creatingHospital.getId());

		// First-hospital link starts confirmed with no HP-ID, then is marked UNLINKED.
		HospitalPatientLink originalLink = createAndSaveLink(
			creatingHospital,
			profile,
			staff,
			HospitalPatientLinkStatus.ACTIVE,
			null,
			null,
			Instant.now()
		);
		originalLink.setStatus(HospitalPatientLinkStatus.UNLINKED);
		originalLink.setUnlinkedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(originalLink);

		// Re-linking at the same (even creating) hospital creates a new ACTIVE link with a fresh HP-ID and confirmed_at NULL.
		HospitalPatientLink relink = createAndSaveLink(
			creatingHospital,
			profile,
			staff,
			HospitalPatientLinkStatus.ACTIVE,
			"HP-9RELINK2",
			"Patient Relink Desk",
			null
		);

		List<HospitalPatientLink> allLinks = hospitalPatientLinkRepository.findByProfile_Id(profile.getId());
		assertThat(allLinks).hasSize(2);
		HospitalPatientLink activeLink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(
				creatingHospital.getId(),
				profile.getId(),
				HospitalPatientLinkStatus.ACTIVE
			)
			.orElseThrow();
		assertThat(activeLink.getId()).isEqualTo(relink.getId());
		assertThat(activeLink.getConfirmedAt()).isNull();
		assertThat(activeLink.getHospitalPatientId()).isEqualTo("HP-9RELINK2");
		assertThat(activeLink.getDeskName()).isEqualTo("Patient Relink Desk");

		// A second ACTIVE link for the same hospital and profile is still blocked by the partial unique index.
		HospitalPatientLink concurrentDuplicate = new HospitalPatientLink();
		concurrentDuplicate.setHospital(creatingHospital);
		concurrentDuplicate.setProfile(profile);
		concurrentDuplicate.setLinkedByStaff(staff);
		concurrentDuplicate.setHospitalPatientId("HP-9RELINK3");
		assertThatThrownBy(() -> hospitalPatientLinkRepository.saveAndFlush(concurrentDuplicate))
			.isInstanceOf(DataIntegrityViolationException.class);
	}

	private Account createAndSaveAccount(String mobile) {
		Account account = new Account();
		account.setMobile(mobile);
		return accountRepository.saveAndFlush(account);
	}

	private Hospital createAndSaveHospital(String name, String regNumber, Account createdBy) {
		Hospital hospital = new Hospital();
		hospital.setName(name);
		hospital.setRegistrationNumber(regNumber);
		hospital.setCity("Bengaluru");
		hospital.setStatus(HospitalStatus.ACTIVE);
		hospital.setCreatedByAccount(createdBy);
		return hospitalRepository.saveAndFlush(hospital);
	}

	private HospitalStaff createAndSaveFrontDesk(Hospital hospital, Account account, String fullName) {
		HospitalStaff staff = new HospitalStaff();
		staff.setHospital(hospital);
		staff.setAccount(account);
		staff.setFullName(fullName);
		staff.setRole(HospitalRole.FRONT_DESK);
		return hospitalStaffRepository.saveAndFlush(staff);
	}

	private Profile createAndSaveProfile(String mvId, String fullName, String mobile, UUID createdByHospitalId) {
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName(fullName);
		profile.setDob(LocalDate.of(1990, 1, 1));
		profile.setGender(Gender.FEMALE);
		profile.setContactMobile(mobile);
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setCreatedByHospitalId(createdByHospitalId);
		return profileRepository.saveAndFlush(profile);
	}

	private HospitalPatientLink createAndSaveLink(
		Hospital hospital,
		Profile profile,
		HospitalStaff staff,
		HospitalPatientLinkStatus status,
		String hospitalPatientId,
		String deskName,
		Instant confirmedAt
	) {
		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(profile);
		link.setStatus(status);
		link.setLinkedByStaff(staff);
		link.setHospitalPatientId(hospitalPatientId);
		link.setDeskName(deskName);
		link.setConfirmedAt(confirmedAt);
		return hospitalPatientLinkRepository.saveAndFlush(link);
	}

}
