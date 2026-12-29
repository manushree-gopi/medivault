package com.medivault.backend.visit;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.hospital.Hospital;
import com.medivault.backend.hospital.HospitalRepository;
import com.medivault.backend.hospital.HospitalRole;
import com.medivault.backend.hospital.HospitalStaff;
import com.medivault.backend.hospital.HospitalStaffRepository;
import com.medivault.backend.hospital.HospitalStatus;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileStatus;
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

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Integration tests verifying Flyway V6 schema, indexes, check constraints, and cascade deletion.
 */
@Testcontainers
@SpringBootTest
class VisitsAndPrescriptionsSchemaTest {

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
	private VisitRepository visitRepository;

	@Autowired
	private PrescriptionItemRepository prescriptionItemRepository;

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
	void migrationV6AppliesTablesAndIndexes() {
		Integer v6Applied = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '6' AND success = true",
			Integer.class
		);
		assertThat(v6Applied).isEqualTo(1);

		List<String> tables = jdbcTemplate.queryForList(
			"""
				SELECT tablename
				FROM pg_tables
				WHERE schemaname = 'public'
				  AND tablename IN ('visits', 'prescription_items')
				""",
			String.class
		);
		assertThat(tables).containsExactlyInAnyOrder("visits", "prescription_items");

		List<String> indexes = jdbcTemplate.queryForList(
			"""
				SELECT indexname
				FROM pg_indexes
				WHERE schemaname = 'public'
				  AND indexname IN (
					'idx_visits_profile_id_visit_date_desc',
					'idx_visits_hospital_id',
					'idx_prescription_items_visit_id'
				  )
				""",
			String.class
		);
		assertThat(indexes).containsExactlyInAnyOrder(
			"idx_visits_profile_id_visit_date_desc",
			"idx_visits_hospital_id",
			"idx_prescription_items_visit_id"
		);
	}

	@Test
	void enforcesVisitAndPrescriptionCheckConstraintsAndCascadeDelete() {
		Fixture fixture = createFixture();
		LocalDate today = LocalDate.now();
		LocalDate tomorrow = today.plusDays(1);

		// Future visit date rejected.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO visits (hospital_id, profile_id, doctor_staff_id, visit_date, chief_complaint, diagnosis)
				VALUES (?, ?, ?, ?, 'Fever', 'Viral')
				""",
			fixture.hospitalId(), fixture.profileId(), fixture.doctorStaffId(), tomorrow
		)).isInstanceOf(DataIntegrityViolationException.class);

		// Text length checks on chief_complaint, diagnosis, advice.
		String over500 = "x".repeat(501);
		String over1000 = "y".repeat(1001);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO visits (hospital_id, profile_id, doctor_staff_id, visit_date, chief_complaint, diagnosis)
				VALUES (?, ?, ?, ?, ?, 'Viral')
				""",
			fixture.hospitalId(), fixture.profileId(), fixture.doctorStaffId(), today, over500
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO visits (hospital_id, profile_id, doctor_staff_id, visit_date, chief_complaint, diagnosis)
				VALUES (?, ?, ?, ?, 'Fever', ?)
				""",
			fixture.hospitalId(), fixture.profileId(), fixture.doctorStaffId(), today, over500
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO visits (hospital_id, profile_id, doctor_staff_id, visit_date, chief_complaint, diagnosis, advice)
				VALUES (?, ?, ?, ?, 'Fever', 'Viral', ?)
				""",
			fixture.hospitalId(), fixture.profileId(), fixture.doctorStaffId(), today, over1000
		)).isInstanceOf(DataIntegrityViolationException.class);

		// Out-of-range vitals rejected at DB level.
		assertVitalRejected(fixture, today, "bp_systolic", 49);
		assertVitalRejected(fixture, today, "bp_systolic", 261);
		assertVitalRejected(fixture, today, "bp_diastolic", 29);
		assertVitalRejected(fixture, today, "bp_diastolic", 161);
		assertVitalRejected(fixture, today, "pulse", 19);
		assertVitalRejected(fixture, today, "pulse", 251);
		assertVitalRejected(fixture, today, "temperature_c", new BigDecimal("29.9"));
		assertVitalRejected(fixture, today, "temperature_c", new BigDecimal("45.1"));
		assertVitalRejected(fixture, today, "weight_kg", new BigDecimal("0.9"));
		assertVitalRejected(fixture, today, "weight_kg", new BigDecimal("400.1"));
		assertVitalRejected(fixture, today, "spo2", 49);
		assertVitalRejected(fixture, today, "spo2", 101);

		// Valid visit persists via JPA.
		Visit visit = new Visit();
		visit.setHospital(fixture.hospital());
		visit.setProfile(fixture.profile());
		visit.setDoctorStaff(fixture.doctorStaff());
		visit.setVisitDate(today);
		visit.setChiefComplaint("Fever");
		visit.setDiagnosis("Viral fever");
		visit.setBpSystolic(120);
		visit.setBpDiastolic(80);
		visit.setPulse(72);
		visit.setTemperatureC(new BigDecimal("37.5"));
		visit.setWeightKg(new BigDecimal("65.5"));
		visit.setSpo2(99);
		visit = visitRepository.saveAndFlush(visit);

		UUID visitId = visit.getId();

		// Prescription checks: dosage 0..4, food_relation enum, duration_days 1..365.
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, morning, duration_days)
				VALUES (?, 'Med A', 4.5, 5)
				""",
			visitId
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, afternoon, duration_days)
				VALUES (?, 'Med A', -0.5, 5)
				""",
			visitId
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, food_relation, duration_days)
				VALUES (?, 'Med A', 'DURING_SLEEP', 5)
				""",
			visitId
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, duration_days)
				VALUES (?, 'Med A', 0)
				""",
			visitId
		)).isInstanceOf(DataIntegrityViolationException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, duration_days)
				VALUES (?, 'Med A', 366)
				""",
			visitId
		)).isInstanceOf(DataIntegrityViolationException.class);

		// Defaults apply when omitted in SQL insert.
		jdbcTemplate.update(
			"""
				INSERT INTO prescription_items (visit_id, medicine_name, duration_days)
				VALUES (?, 'Paracetamol', 3)
				""",
			visitId
		);
		List<PrescriptionItem> items = prescriptionItemRepository.findByVisit_IdIn(List.of(visitId));
		assertThat(items).hasSize(1);
		assertThat(items.get(0).getMorning()).isEqualByComparingTo("0.0");
		assertThat(items.get(0).getAfternoon()).isEqualByComparingTo("0.0");
		assertThat(items.get(0).getNight()).isEqualByComparingTo("0.0");
		assertThat(items.get(0).getFoodRelation()).isEqualTo(FoodRelation.ANY);

		// Deleting visit cascades to prescription_items.
		jdbcTemplate.update("DELETE FROM visits WHERE id = ?", visitId);
		assertThat(prescriptionItemRepository.count()).isZero();
	}

	private void assertVitalRejected(Fixture fixture, LocalDate visitDate, String column, Object value) {
		String sql = """
			INSERT INTO visits (hospital_id, profile_id, doctor_staff_id, visit_date, chief_complaint, diagnosis, %s)
			VALUES (?, ?, ?, ?, 'Fever', 'Viral', ?)
			""".formatted(column);
		assertThatThrownBy(() -> jdbcTemplate.update(
			sql,
			fixture.hospitalId(), fixture.profileId(), fixture.doctorStaffId(), visitDate, value
		)).isInstanceOf(DataIntegrityViolationException.class);
	}

	private Fixture createFixture() {
		Account account = new Account();
		account.setMobile("9876543210");
		account = accountRepository.saveAndFlush(account);

		Hospital hospital = new Hospital();
		hospital.setName("City Care");
		hospital.setRegistrationNumber("REG-V6");
		hospital.setCity("Bengaluru");
		hospital.setStatus(HospitalStatus.ACTIVE);
		hospital.setCreatedByAccount(account);
		hospital = hospitalRepository.saveAndFlush(hospital);

		HospitalStaff doctor = new HospitalStaff();
		doctor.setHospital(hospital);
		doctor.setAccount(account);
		doctor.setFullName("Dr. Kavita");
		doctor.setRole(HospitalRole.DOCTOR);
		doctor = hospitalStaffRepository.saveAndFlush(doctor);

		Profile profile = new Profile();
		profile.setMvId("MV-VISIT001");
		profile.setFullName("Asha Rao");
		profile.setDob(LocalDate.of(1990, 1, 1));
		profile.setGender(Gender.FEMALE);
		profile.setContactMobile("9876543299");
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setCreatedByHospitalId(hospital.getId());
		profile = profileRepository.saveAndFlush(profile);

		return new Fixture(hospital, doctor, profile);
	}

	private record Fixture(Hospital hospital, HospitalStaff doctorStaff, Profile profile) {
		UUID hospitalId() {
			return hospital.getId();
		}

		UUID doctorStaffId() {
			return doctorStaff.getId();
		}

		UUID profileId() {
			return profile.getId();
		}
	}

}
