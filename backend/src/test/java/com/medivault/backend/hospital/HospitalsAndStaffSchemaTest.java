package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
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

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests verifying the V4 Flyway migration, PostgreSQL constraints, and JPA entity mappings.
 * Covers hospitals, hospital_staff partial unique index, and profiles.created_by_hospital_id foreign key.
 */
@Testcontainers
@SpringBootTest
class HospitalsAndStaffSchemaTest {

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
		jdbcTemplate.execute("DELETE FROM refresh_tokens");
		jdbcTemplate.execute("DELETE FROM otp_requests");
		jdbcTemplate.execute("DELETE FROM profile_access");
		jdbcTemplate.execute("DELETE FROM profiles");
		jdbcTemplate.execute("DELETE FROM hospital_staff");
		jdbcTemplate.execute("DELETE FROM hospitals");
		jdbcTemplate.execute("DELETE FROM accounts");
	}

	@Test
	void migrationV4AppliesTablesIndexesAndProfilesForeignKey() {
		Integer v4Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '4' AND success = true",
			Integer.class
		);
		assertThat(v4Applied).isEqualTo(1);

		List<String> tables = jdbcTemplate.queryForList(
			"""
				SELECT tablename
				FROM pg_tables
				WHERE schemaname = 'public'
				  AND tablename IN ('hospitals', 'hospital_staff')
				""",
			String.class
		);
		assertThat(tables).containsExactlyInAnyOrder("hospitals", "hospital_staff");

		List<String> indexes = jdbcTemplate.queryForList(
			"""
				SELECT indexname
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND indexname IN (
					'idx_hospitals_status',
					'idx_hospitals_created_by_account_id',
					'uq_hospital_staff_active_hospital_account',
					'idx_hospital_staff_hospital_id',
					'idx_hospital_staff_account_id'
				  )
				""",
			String.class
		);
		assertThat(indexes).containsExactlyInAnyOrder(
			"idx_hospitals_status",
			"idx_hospitals_created_by_account_id",
			"uq_hospital_staff_active_hospital_account",
			"idx_hospital_staff_hospital_id",
			"idx_hospital_staff_account_id"
		);

		Integer fkCount = jdbcTemplate.queryForObject(
			"""
				SELECT COUNT(*)
				FROM information_schema.table_constraints
				WHERE constraint_schema = 'public'
				  AND table_name = 'profiles'
				  AND constraint_name = 'fk_profiles_created_by_hospital'
				  AND constraint_type = 'FOREIGN KEY'
				""",
			Integer.class
		);
		assertThat(fkCount).isEqualTo(1);
	}

	@Test
	void enforcesCheckConstraintsPartialUniqueIndexAndProfileHospitalForeignKey() {
		Account account = new Account();
		account.setMobile("9876543210");
		account = accountRepository.saveAndFlush(account);

		UUID accountId = account.getId();
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospitals (name, registration_number, city, status, created_by_account_id)
				VALUES ('Bad Status Hospital', 'REG-1', 'Pune', 'ARCHIVED', ?)
				""",
			accountId
		)).isInstanceOf(DataIntegrityViolationException.class);

		Hospital hospital = new Hospital();
		hospital.setName("Sunrise Clinic");
		hospital.setRegistrationNumber("MH-REG-001");
		hospital.setCity("Pune");
		hospital.setCreatedByAccount(account);
		hospital = hospitalRepository.saveAndFlush(hospital);
		assertThat(hospital.getStatus()).isEqualTo(HospitalStatus.PENDING);

		UUID hospitalId = hospital.getId();
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, status)
				VALUES (?, ?, 'Bad Role', 'PHARMACIST', 'ACTIVE')
				""",
			hospitalId,
			accountId
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, status)
				VALUES (?, ?, 'Bad Status', 'DOCTOR', 'SUSPENDED')
				""",
			hospitalId,
			accountId
		)).isInstanceOf(DataIntegrityViolationException.class);

		HospitalStaff activeStaff = new HospitalStaff();
		activeStaff.setHospital(hospital);
		activeStaff.setAccount(account);
		activeStaff.setFullName("Dr. Admin");
		activeStaff.setRole(HospitalRole.HOSPITAL_ADMIN);
		activeStaff = hospitalStaffRepository.saveAndFlush(activeStaff);
		assertThat(activeStaff.getStatus()).isEqualTo(HospitalStaffStatus.ACTIVE);

		// Partial unique index rejects a second ACTIVE row for the same (hospital_id, account_id).
		HospitalStaff duplicateActive = new HospitalStaff();
		duplicateActive.setHospital(hospital);
		duplicateActive.setAccount(account);
		duplicateActive.setFullName("Dr. Admin Duplicate");
		duplicateActive.setRole(HospitalRole.DOCTOR);
		assertThatThrownBy(() -> hospitalStaffRepository.saveAndFlush(duplicateActive))
			.isInstanceOf(DataIntegrityViolationException.class);

		// Once marked REMOVED, a new ACTIVE row can be inserted for the same account and hospital.
		activeStaff.setStatus(HospitalStaffStatus.REMOVED);
		activeStaff.setRemovedAt(Instant.now());
		hospitalStaffRepository.saveAndFlush(activeStaff);

		HospitalStaff readded = new HospitalStaff();
		readded.setHospital(hospital);
		readded.setAccount(account);
		readded.setFullName("Dr. Admin Readded");
		readded.setRole(HospitalRole.DOCTOR);
		readded = hospitalStaffRepository.saveAndFlush(readded);
		assertThat(readded.getId()).isNotNull();

		// profiles.created_by_hospital_id rejects unknown hospital IDs and accepts existing ones.
		Profile invalidProfile = new Profile();
		invalidProfile.setMvId("MV-HOSP-BAD");
		invalidProfile.setFullName("Unknown Hospital Patient");
		invalidProfile.setDob(LocalDate.of(1990, 1, 1));
		invalidProfile.setGender(Gender.MALE);
		invalidProfile.setContactMobile("9876543210");
		invalidProfile.setCreatedByHospitalId(UUID.randomUUID());
		assertThatThrownBy(() -> profileRepository.saveAndFlush(invalidProfile))
			.isInstanceOf(DataIntegrityViolationException.class);

		Profile validProfile = new Profile();
		validProfile.setMvId("MV-HOSP-OK");
		validProfile.setFullName("Valid Hospital Patient");
		validProfile.setDob(LocalDate.of(1990, 1, 1));
		validProfile.setGender(Gender.FEMALE);
		validProfile.setContactMobile("9876543210");
		validProfile.setCreatedByHospitalId(hospital.getId());
		validProfile = profileRepository.saveAndFlush(validProfile);
		assertThat(validProfile.getCreatedByHospitalId()).isEqualTo(hospital.getId());
	}

	@Test
	void migrationV7AddsNullableSpecializationColumnAndEnforcesConstraints() {
		Integer v7Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '7' AND success = true",
			Integer.class
		);
		assertThat(v7Applied).isEqualTo(1);

		Map<String, Object> column = jdbcTemplate.queryForMap(
			"""
				SELECT is_nullable, character_maximum_length
				FROM information_schema.columns
				WHERE table_schema = 'public'
				  AND table_name = 'hospital_staff'
				  AND column_name = 'specialization'
				"""
		);
		assertThat(column.get("is_nullable")).isEqualTo("YES");
		assertThat(((Number) column.get("character_maximum_length")).intValue()).isEqualTo(100);

		Account doctorAccount = new Account();
		doctorAccount.setMobile("9876543210");
		doctorAccount = accountRepository.saveAndFlush(doctorAccount);

		Account nurseAccount = new Account();
		nurseAccount.setMobile("9876543211");
		nurseAccount = accountRepository.saveAndFlush(nurseAccount);

		Account existingRowAccount = new Account();
		existingRowAccount.setMobile("9876543212");
		existingRowAccount = accountRepository.saveAndFlush(existingRowAccount);

		Hospital hospital = new Hospital();
		hospital.setName("Sunrise Clinic");
		hospital.setRegistrationNumber("MH-REG-007");
		hospital.setCity("Pune");
		hospital.setCreatedByAccount(doctorAccount);
		hospital = hospitalRepository.saveAndFlush(hospital);

		UUID hospitalId = hospital.getId();
		UUID nurseAccountId = nurseAccount.getId();

		// Null specialization stays valid (equivalent to pre-V7 rows).
		jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, status)
				VALUES (?, ?, 'Legacy Staff', 'FRONT_DESK', 'ACTIVE')
				""",
			hospitalId,
			existingRowAccount.getId()
		);

		// Doctor with specialization persists cleanly.
		HospitalStaff doctor = new HospitalStaff();
		doctor.setHospital(hospital);
		doctor.setAccount(doctorAccount);
		doctor.setFullName("Dr. Kavya");
		doctor.setRole(HospitalRole.DOCTOR);
		doctor.setSpecialization("Cardiology");
		doctor = hospitalStaffRepository.saveAndFlush(doctor);
		assertThat(hospitalStaffRepository.findById(doctor.getId()).orElseThrow().getSpecialization())
			.isEqualTo("Cardiology");

		// Over 100 chars, blank values, and non-doctor specializations are rejected at DB level.
		String over100 = "a".repeat(101);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, specialization, status)
				VALUES (?, ?, 'Dr. Long', 'DOCTOR', ?, 'ACTIVE')
				""",
			hospitalId,
			nurseAccountId,
			over100
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, specialization, status)
				VALUES (?, ?, 'Dr. Blank', 'DOCTOR', '   ', 'ACTIVE')
				""",
			hospitalId,
			nurseAccountId
		)).isInstanceOf(DataIntegrityViolationException.class);

		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO hospital_staff (hospital_id, account_id, full_name, role, specialization, status)
				VALUES (?, ?, 'Nurse Spec', 'NURSE', 'Cardiology', 'ACTIVE')
				""",
			hospitalId,
			nurseAccountId
		)).isInstanceOf(DataIntegrityViolationException.class);
	}

}
