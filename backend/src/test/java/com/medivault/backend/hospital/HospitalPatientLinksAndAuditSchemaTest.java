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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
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

}
