package com.medivault.backend.visit;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.access.AccessRole;
import com.medivault.backend.access.AccessStatus;
import com.medivault.backend.access.ProfileAccess;
import com.medivault.backend.access.ProfileAccessRepository;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditLog;
import com.medivault.backend.audit.AuditLogRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.hospital.AddHospitalStaffRequest;
import com.medivault.backend.hospital.Hospital;
import com.medivault.backend.hospital.HospitalPatientLink;
import com.medivault.backend.hospital.HospitalPatientLinkRepository;
import com.medivault.backend.hospital.HospitalPatientLinkStatus;
import com.medivault.backend.hospital.HospitalRepository;
import com.medivault.backend.hospital.HospitalRole;
import com.medivault.backend.hospital.HospitalStaff;
import com.medivault.backend.hospital.HospitalStaffRepository;
import com.medivault.backend.hospital.HospitalStaffStatus;
import com.medivault.backend.hospital.RegisterHospitalRequest;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.web.bind.annotation.RequestMethod;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerMapping;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers tests for Module C visits and prescriptions APIs.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class VisitControllerIntegrationTest {

	private static final String SUPER_ADMIN_MOBILE = "9999999991";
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
	private MockMvc mockMvc;

	@Autowired
	private ObjectMapper objectMapper;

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
	private ProfileAccessRepository profileAccessRepository;

	@Autowired
	private HospitalPatientLinkRepository hospitalPatientLinkRepository;

	@Autowired
	private VisitRepository visitRepository;

	@Autowired
	private PrescriptionItemRepository prescriptionItemRepository;

	@Autowired
	private AuditLogRepository auditLogRepository;

	@Autowired
	private JwtEncoder jwtEncoder;

	@Autowired
	@Qualifier("requestMappingHandlerMapping")
	private RequestMappingHandlerMapping handlerMapping;

	private int nextDemoAadhaarSuffix = 1;

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@DynamicPropertySource
	static void configureProperties(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", postgres::getJdbcUrl);
		registry.add("spring.datasource.username", postgres::getUsername);
		registry.add("spring.datasource.password", postgres::getPassword);
		registry.add("OTP_HMAC_SECRET", () -> "test-otp-hmac-secret-do-not-use-in-prod");
		registry.add("AADHAAR_HMAC_SECRET", () -> "test-aadhaar-hmac-secret-do-not-use-in-prod");
		registry.add("JWT_SECRET", () -> "test-jwt-secret-at-least-32-bytes-long");
		registry.add("SUPER_ADMIN_MOBILES", () -> SUPER_ADMIN_MOBILE);
	}

	@BeforeEach
	void cleanTables() {
		nextDemoAadhaarSuffix = 1;
		jdbcTemplate.execute(
			"TRUNCATE TABLE prescription_items, visits, refresh_tokens, otp_requests, profile_access, hospital_patient_links, audit_logs, profiles, hospital_staff, hospitals, accounts"
		);
	}

	@Test
	void noJwtGives401() throws Exception {
		UUID hospitalId = UUID.randomUUID();
		UUID profileId = UUID.randomUUID();

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Headache",
					  "diagnosis": "Tension headache",
					  "prescriptions": []
					}
					""".formatted(LocalDate.now())))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void doctorCreatesVisitWithPrescriptionsAndAuditRowWithoutLoggingPhi(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account doctor = createAccount("9876543211");
		Account frontDesk = createAccount("9876543212");
		Account patient = createAccount("9123456789");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String doctorJwt = issueAccessToken(doctor);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Apollo Demo Clinic", "REG-V1");
		addStaff(adminJwt, hospitalId, doctor.getMobile(), "Dr. Meera Iyer", HospitalRole.DOCTOR);
		addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);

		UUID unclaimedProfileId = createHospitalPatient(frontDeskJwt, hospitalId, "Asha Rao", "1985-08-20", patient.getMobile());
		LocalDate today = LocalDate.now();

		String complaint = "Persistent high fever and chills";
		String diagnosis = "Acute viral syndrome";
		String advice = "Drink fluids and rest for 3 days";
		String med1 = "Paracetamol";
		String med2 = "Cetirizine";

		MvcResult createResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + unclaimedProfileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "  %s  ",
					  "diagnosis": "  %s  ",
					  "advice": "  %s  ",
					  "vitals": {
					    "bpSystolic": 118,
					    "bpDiastolic": 76,
					    "pulse": 84,
					    "temperatureC": 38.4,
					    "weightKg": 62.5,
					    "spo2": 98
					  },
					  "prescriptions": [
					    {
					      "medicineName": "%s",
					      "strength": "650mg",
					      "morning": 1,
					      "afternoon": 0.5,
					      "night": 1,
					      "foodRelation": "AFTER_FOOD",
					      "durationDays": 5,
					      "notes": "Take if fever > 38C"
					    },
					    {
					      "medicineName": "%s",
					      "durationDays": 3
					    }
					  ]
					}
					""".formatted(today, complaint, diagnosis, advice, med1, med2)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.hospitalId").value(hospitalId.toString()))
			.andExpect(jsonPath("$.hospitalName").value("Apollo Demo Clinic"))
			.andExpect(jsonPath("$.profileId").value(unclaimedProfileId.toString()))
			.andExpect(jsonPath("$.doctorName").value("Dr. Meera Iyer"))
			.andExpect(jsonPath("$.visitDate").value(today.toString()))
			.andExpect(jsonPath("$.chiefComplaint").value(complaint))
			.andExpect(jsonPath("$.diagnosis").value(diagnosis))
			.andExpect(jsonPath("$.advice").value(advice))
			.andExpect(jsonPath("$.vitals.bpSystolic").value(118))
			.andExpect(jsonPath("$.vitals.bpDiastolic").value(76))
			.andExpect(jsonPath("$.vitals.pulse").value(84))
			.andExpect(jsonPath("$.vitals.temperatureC").value(38.4))
			.andExpect(jsonPath("$.vitals.weightKg").value(62.5))
			.andExpect(jsonPath("$.vitals.spo2").value(98))
			.andExpect(jsonPath("$.prescriptions", hasSize(2)))
			.andExpect(jsonPath("$.prescriptions[0].medicineName").value(med1))
			.andExpect(jsonPath("$.prescriptions[0].strength").value("650mg"))
			.andExpect(jsonPath("$.prescriptions[0].morning").value(1))
			.andExpect(jsonPath("$.prescriptions[0].afternoon").value(0.5))
			.andExpect(jsonPath("$.prescriptions[0].night").value(1))
			.andExpect(jsonPath("$.prescriptions[0].foodRelation").value("AFTER_FOOD"))
			.andExpect(jsonPath("$.prescriptions[0].durationDays").value(5))
			.andExpect(jsonPath("$.prescriptions[0].notes").value("Take if fever > 38C"))
			.andExpect(jsonPath("$.prescriptions[1].medicineName").value(med2))
			.andExpect(jsonPath("$.prescriptions[1].morning").value(0))
			.andExpect(jsonPath("$.prescriptions[1].afternoon").value(0))
			.andExpect(jsonPath("$.prescriptions[1].night").value(0))
			.andExpect(jsonPath("$.prescriptions[1].foodRelation").value("ANY"))
			.andExpect(jsonPath("$.prescriptions[1].durationDays").value(3))
			.andExpect(jsonPath("$.source").value("HOSPITAL_VERIFIED"))
			.andExpect(jsonPath("$.createdAt").isNotEmpty())
			.andReturn();

		UUID visitId = UUID.fromString(objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText());
		assertThat(visitRepository.findById(visitId)).isPresent();
		assertThat(prescriptionItemRepository.findByVisit_IdIn(List.of(visitId))).hasSize(2);

		// Also allowed with empty prescriptions and omitted vitals/advice on an ACTIVE profile.
		Profile claimedProfile = profileRepository.findById(unclaimedProfileId).orElseThrow();
		claimedProfile.setStatus(ProfileStatus.ACTIVE);
		profileRepository.saveAndFlush(claimedProfile);

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + unclaimedProfileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Follow up check",
					  "diagnosis": "Recovering well",
					  "prescriptions": []
					}
					""".formatted(today)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.advice").value(nullValue()))
			.andExpect(jsonPath("$.vitals.bpSystolic").value(nullValue()))
			.andExpect(jsonPath("$.prescriptions", hasSize(0)));

		List<AuditLog> visitAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(unclaimedProfileId).stream()
			.filter(a -> AuditService.VISIT_CREATED.equals(a.getAction()))
			.toList();
		assertThat(visitAudits).hasSize(2);
		for (AuditLog audit : visitAudits) {
			assertThat(audit.getActorAccount().getId()).isEqualTo(doctor.getId());
			assertThat(audit.getHospitalId()).isEqualTo(hospitalId);
			assertThat(audit.getProfileId()).isEqualTo(unclaimedProfileId);
		}

		// Audit rows hold IDs and action only.
		List<Map<String, Object>> auditRows = jdbcTemplate.queryForList("SELECT * FROM audit_logs");
		for (Map<String, Object> row : auditRows) {
			for (Object value : row.values()) {
				if (value != null) {
					assertThat(value.toString())
						.doesNotContain(complaint, diagnosis, advice, med1, med2, "Asha", "Meera", "Apollo", patient.getMobile());
				}
			}
		}

		// Logs never contain complaints, diagnoses, medicine names, names, or mobiles.
		assertThat(output.getAll())
			.doesNotContain(complaint, diagnosis, advice, med1, med2, "Asha Rao", "Dr. Meera Iyer", "Apollo Demo Clinic", patient.getMobile());
	}

	@Test
	void unauthorizedRolesOtherHospitalPendingHospitalAndUnlinkedProfileGet404OnCreate() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account nurseA = createAccount("9876543212");
		Account frontDeskA = createAccount("9876543213");
		Account labTechA = createAccount("9876543214");
		Account removedDoctorA = createAccount("9876543215");
		Account doctorB = createAccount("9876543216");
		Account adminB = createAccount("9876543217");
		Account pendingDoctor = createAccount("9876543218");
		Account pendingAdmin = createAccount("9876543219");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String doctorAJwt = issueAccessToken(doctorA);
		String nurseAJwt = issueAccessToken(nurseA);
		String frontDeskAJwt = issueAccessToken(frontDeskA);
		String labTechAJwt = issueAccessToken(labTechA);
		String removedDoctorAJwt = issueAccessToken(removedDoctorA);
		String doctorBJwt = issueAccessToken(doctorB);
		String adminBJwt = issueAccessToken(adminB);
		String pendingDoctorJwt = issueAccessToken(pendingDoctor);
		String pendingAdminJwt = issueAccessToken(pendingAdmin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-B");
		UUID pendingHospitalId = registerHospital(pendingAdminJwt, "Pending Hospital", "REG-P");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr A", HospitalRole.DOCTOR);
		addStaff(adminAJwt, hospitalAId, nurseA.getMobile(), "Nurse A", HospitalRole.NURSE);
		addStaff(adminAJwt, hospitalAId, frontDeskA.getMobile(), "Desk A", HospitalRole.FRONT_DESK);
		addStaff(adminAJwt, hospitalAId, labTechA.getMobile(), "Lab A", HospitalRole.LAB_TECH);
		HospitalStaff removedDoctorStaff = addStaff(adminAJwt, hospitalAId, removedDoctorA.getMobile(), "Removed Doc", HospitalRole.DOCTOR);
		removedDoctorStaff.setStatus(HospitalStaffStatus.REMOVED);
		removedDoctorStaff.setRemovedAt(Instant.now());
		hospitalStaffRepository.saveAndFlush(removedDoctorStaff);

		addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr B", HospitalRole.DOCTOR);

		// Add doctor directly to PENDING hospital.
		Hospital pendingHospital = hospitalRepository.findById(pendingHospitalId).orElseThrow();
		HospitalStaff pendingDoctorStaff = new HospitalStaff();
		pendingDoctorStaff.setHospital(pendingHospital);
		pendingDoctorStaff.setAccount(pendingDoctor);
		pendingDoctorStaff.setFullName("Pending Dr");
		pendingDoctorStaff.setRole(HospitalRole.DOCTOR);
		hospitalStaffRepository.saveAndFlush(pendingDoctorStaff);

		UUID profileAId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Patient A", "1990-01-01", "9100000001");
		UUID profileBId = createHospitalPatient(adminBJwt, hospitalBId, "Patient B", "1990-01-02", "9100000002");

		// Also create an UNLINKED link in Hospital A.
		UUID unlinkedProfileId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Unlinked Patient", "1990-01-03", "9100000003");
		HospitalPatientLink linkToUnlink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalAId, unlinkedProfileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		linkToUnlink.setStatus(HospitalPatientLinkStatus.UNLINKED);
		linkToUnlink.setUnlinkedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(linkToUnlink);

		// Link a patient directly to the PENDING hospital to isolate the hospital status check.
		HospitalPatientLink pendingLink = new HospitalPatientLink();
		pendingLink.setHospital(pendingHospital);
		pendingLink.setProfile(profileRepository.findById(profileBId).orElseThrow());
		pendingLink.setLinkedByStaff(pendingDoctorStaff);
		hospitalPatientLinkRepository.saveAndFlush(pendingLink);

		String body = """
			{
			  "visitDate": "%s",
			  "chiefComplaint": "Cough",
			  "diagnosis": "Bronchitis",
			  "prescriptions": []
			}
			""".formatted(LocalDate.now());

		// Nurse, front desk, hospital admin, lab tech, removed doctor, and doctor of Hospital B all get 404 (never 403).
		for (String jwt : new String[]{nurseAJwt, frontDeskAJwt, adminAJwt, labTechAJwt, removedDoctorAJwt, doctorBJwt}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/" + profileAId + "/visits")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andExpect(status().isNotFound());
		}

		// PENDING hospital cannot create (404).
		mockMvc.perform(post("/api/hospitals/" + pendingHospitalId + "/patients/" + profileBId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingDoctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(body))
			.andExpect(status().isNotFound());

		// Unlinked / wrong-hospital / non-existent profile gives 404 even for active doctor of Hospital A.
		for (UUID badProfileId : new UUID[]{profileBId, unlinkedProfileId, UUID.randomUUID()}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/" + badProfileId + "/visits")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorAJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(body))
				.andExpect(status().isNotFound());
		}

		assertThat(visitRepository.count()).isZero();
	}

	@Test
	void validationRejectsFutureDateOutOfRangeVitalsAndMoreThan20Prescriptions(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account doctor = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminJwt = issueAccessToken(admin);
		String doctorJwt = issueAccessToken(doctor);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Care Hospital", "REG-VAL");
		addStaff(adminJwt, hospitalId, doctor.getMobile(), "Dr. Vikram", HospitalRole.DOCTOR);
		UUID profileId = createHospitalPatient(adminJwt, hospitalId, "Patient Val", "1991-02-02", "9111111111");

		LocalDate today = LocalDate.now();
		LocalDate tomorrow = today.plusDays(1);
		String url = "/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits";

		// Future visit date rejected with generic 400.
		mockMvc.perform(post(url)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "SecretComplaint",
					  "diagnosis": "SecretDiagnosis",
					  "prescriptions": []
					}
					""".formatted(tomorrow)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Invalid request"));

		// Out-of-range vitals rejected with generic 400.
		List<String> badVitals = List.of(
			"{\"bpSystolic\": 49}",
			"{\"bpSystolic\": 261}",
			"{\"bpDiastolic\": 29}",
			"{\"bpDiastolic\": 161}",
			"{\"pulse\": 19}",
			"{\"pulse\": 251}",
			"{\"temperatureC\": 29.9}",
			"{\"temperatureC\": 45.1}",
			"{\"weightKg\": 0.9}",
			"{\"weightKg\": 400.1}",
			"{\"spo2\": 49}",
			"{\"spo2\": 101}"
		);
		for (String vitalJson : badVitals) {
			mockMvc.perform(post(url)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "visitDate": "%s",
						  "chiefComplaint": "SecretComplaint",
						  "diagnosis": "SecretDiagnosis",
						  "vitals": %s,
						  "prescriptions": []
						}
						""".formatted(today, vitalJson)))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("Invalid request"));
		}

		// More than 20 prescription items rejected; exactly 20 succeeds.
		List<String> twentyOneItems = new ArrayList<>();
		for (int i = 1; i <= 21; i++) {
			twentyOneItems.add("""
				{
				  "medicineName": "SecretMed-%d",
				  "durationDays": 3
				}
				""".formatted(i));
		}
		mockMvc.perform(post(url)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "SecretComplaint",
					  "diagnosis": "SecretDiagnosis",
					  "prescriptions": [%s]
					}
					""".formatted(today, String.join(",", twentyOneItems))))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Invalid request"));

		// Invalid prescription field values rejected.
		mockMvc.perform(post(url)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "SecretComplaint",
					  "diagnosis": "SecretDiagnosis",
					  "prescriptions": [
					    {
					      "medicineName": "SecretMed",
					      "morning": 4.5,
					      "durationDays": 3
					    }
					  ]
					}
					""".formatted(today)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Invalid request"));

		mockMvc.perform(post(url)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "SecretComplaint",
					  "diagnosis": "SecretDiagnosis",
					  "prescriptions": [
					    {
					      "medicineName": "SecretMed",
					      "durationDays": 366
					    }
					  ]
					}
					""".formatted(today)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Invalid request"));

		assertThat(visitRepository.count()).isZero();

		// Exactly 20 prescription items succeeds.
		mockMvc.perform(post(url)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Multiple meds",
					  "diagnosis": "Complex case",
					  "prescriptions": [%s]
					}
					""".formatted(today, String.join(",", twentyOneItems.subList(0, 20)))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.prescriptions", hasSize(20)));

		assertThat(output.getAll())
			.doesNotContain("SecretComplaint", "SecretDiagnosis", "SecretMed", "Multiple meds", "Complex case");
	}

	@Test
	void hospitalListAllowsDoctorAndNurseShowsOnlyThisHospitalAndAudits() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account nurseA = createAccount("9876543212");
		Account frontDeskA = createAccount("9876543213");
		Account adminB = createAccount("9876543214");
		Account doctorB = createAccount("9876543215");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String doctorAJwt = issueAccessToken(doctorA);
		String nurseAJwt = issueAccessToken(nurseA);
		String frontDeskAJwt = issueAccessToken(frontDeskA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-HA");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-HB");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr A", HospitalRole.DOCTOR);
		addStaff(adminAJwt, hospitalAId, nurseA.getMobile(), "Nurse A", HospitalRole.NURSE);
		addStaff(adminAJwt, hospitalAId, frontDeskA.getMobile(), "Desk A", HospitalRole.FRONT_DESK);
		HospitalStaff doctorBStaff = addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr B", HospitalRole.DOCTOR);

		UUID profileId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Shared Patient", "1989-07-12", "9222222222");
		Profile profile = profileRepository.findById(profileId).orElseThrow();

		// Link the same profile to Hospital B as well.
		Hospital hospitalB = hospitalRepository.findById(hospitalBId).orElseThrow();
		HospitalPatientLink linkB = new HospitalPatientLink();
		linkB.setHospital(hospitalB);
		linkB.setProfile(profile);
		linkB.setLinkedByStaff(doctorBStaff);
		hospitalPatientLinkRepository.saveAndFlush(linkB);

		LocalDate today = LocalDate.now();
		LocalDate twoDaysAgo = today.minusDays(2);
		LocalDate yesterday = today.minusDays(1);

		createVisit(doctorAJwt, hospitalAId, profileId, twoDaysAgo, "A Old", "Diag A1");
		createVisit(doctorAJwt, hospitalAId, profileId, today, "A Newest", "Diag A2");
		createVisit(doctorBJwt, hospitalBId, profileId, yesterday, "B Only", "Diag B1");

		// DOCTOR and NURSE can list Hospital A visits, newest first, and never see Hospital B visits.
		for (String allowedJwt : new String[]{doctorAJwt, nurseAJwt}) {
			MvcResult res = mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients/" + profileId + "/visits?page=0&size=20")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + allowedJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(2)))
				.andExpect(jsonPath("$.totalElements").value(2))
				.andExpect(jsonPath("$.content[0].chiefComplaint").value("A Newest"))
				.andExpect(jsonPath("$.content[1].chiefComplaint").value("A Old"))
				.andExpect(jsonPath("$.content[0].hospitalName").value("Hospital A"))
				.andReturn();
			assertThat(res.getResponse().getContentAsString()).doesNotContain("B Only", "Hospital B");
		}

		// FRONT_DESK and HOSPITAL_ADMIN get 404 on list.
		for (String deniedJwt : new String[]{frontDeskAJwt, adminAJwt, doctorBJwt}) {
			mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients/" + profileId + "/visits")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + deniedJwt))
				.andExpect(status().isNotFound());
		}

		// Paging bounds: max 20.
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients/" + profileId + "/visits?size=21")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorAJwt))
			.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients/" + profileId + "/visits?page=-1")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorAJwt))
			.andExpect(status().isBadRequest());

		List<AuditLog> hospitalViewAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId).stream()
			.filter(a -> AuditService.VISIT_LIST_VIEWED_BY_HOSPITAL.equals(a.getAction()))
			.toList();
		assertThat(hospitalViewAudits).hasSize(2);
		assertThat(hospitalViewAudits)
			.extracting(a -> a.getActorAccount().getId())
			.containsExactly(doctorA.getId(), nurseA.getId());
	}

	@Test
	void patientSeesVisitsAcrossTwoHospitalsIncludingPreClaimVisitsAndUnrelatedGets404() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account adminB = createAccount("9876543212");
		Account doctorB = createAccount("9876543213");
		Account patientAccount = createAccount("9333333331");
		Account familyViewer = createAccount("9333333332");
		Account unrelatedAccount = createAccount("9333333333");
		Account revokedAccount = createAccount("9333333334");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String doctorAJwt = issueAccessToken(doctorA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String patientJwt = issueAccessToken(patientAccount);
		String familyViewerJwt = issueAccessToken(familyViewer);
		String unrelatedJwt = issueAccessToken(unrelatedAccount);
		String revokedJwt = issueAccessToken(revokedAccount);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital One", "REG-1");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital Two", "REG-2");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr. Asha", HospitalRole.DOCTOR);
		HospitalStaff doctorBStaff = addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. Bose", HospitalRole.DOCTOR);

		// Hospital A creates an UNCLAIMED profile and records a visit BEFORE the patient claims it.
		String demoAadhaar = "090000001001";
		UUID profileId = createHospitalPatient(adminAJwt, hospitalAId, "Rohan Verma", "1992-05-05", patientAccount.getMobile(), demoAadhaar);
		LocalDate twoDaysAgo = LocalDate.now().minusDays(2);
		LocalDate yesterday = LocalDate.now().minusDays(1);
		LocalDate today = LocalDate.now();

		createVisit(doctorAJwt, hospitalAId, profileId, twoDaysAgo, "Knee pain", "Mild sprain");

		// Before claiming, patient cannot read profile visits (404).
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isNotFound());

		// Patient claims the profile via MV-ID + DOB + demo Aadhaar.
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1992-05-05",
					  "aadhaar": "%s"
					}
					""".formatted(profile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		// Link the claimed profile to Hospital B and create visits from Hospital B and Hospital A.
		Hospital hospitalB = hospitalRepository.findById(hospitalBId).orElseThrow();
		HospitalPatientLink linkB = new HospitalPatientLink();
		linkB.setHospital(hospitalB);
		linkB.setProfile(profile);
		linkB.setLinkedByStaff(doctorBStaff);
		linkB.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(linkB);

		createVisit(doctorBJwt, hospitalBId, profileId, yesterday, "Sore throat", "Pharyngitis");
		createVisit(doctorAJwt, hospitalAId, profileId, today, "Follow up knee", "Improved");

		// Patient sees visits from both hospitals, newest first, including the pre-claim visit.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits?page=0&size=2")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2))
			.andExpect(jsonPath("$.content[0].hospitalName").value("Hospital One"))
			.andExpect(jsonPath("$.content[0].doctorName").value("Dr. Asha"))
			.andExpect(jsonPath("$.content[0].visitDate").value(today.toString()))
			.andExpect(jsonPath("$.content[0].chiefComplaint").value("Follow up knee"))
			.andExpect(jsonPath("$.content[0].source").value("HOSPITAL_VERIFIED"))
			.andExpect(jsonPath("$.content[1].hospitalName").value("Hospital Two"))
			.andExpect(jsonPath("$.content[1].doctorName").value("Dr. Bose"))
			.andExpect(jsonPath("$.content[1].visitDate").value(yesterday.toString()))
			.andExpect(jsonPath("$.content[1].chiefComplaint").value("Sore throat"))
			.andExpect(jsonPath("$.content[1].source").value("HOSPITAL_VERIFIED"));

		// Page 1 shows the oldest pre-claim visit from Hospital One.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits?page=1&size=2")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].hospitalName").value("Hospital One"))
			.andExpect(jsonPath("$.content[0].visitDate").value(twoDaysAgo.toString()))
			.andExpect(jsonPath("$.content[0].chiefComplaint").value("Knee pain"))
			.andExpect(jsonPath("$.content[0].source").value("HOSPITAL_VERIFIED"));

		// Any ACTIVE profile_access role (e.g. VIEWER) can read; REVOKED and unrelated get 404.
		ProfileAccess viewerAccess = new ProfileAccess();
		viewerAccess.setProfile(profile);
		viewerAccess.setAccount(familyViewer);
		viewerAccess.setRole(AccessRole.VIEWER);
		viewerAccess.setStatus(AccessStatus.ACTIVE);
		viewerAccess.setGrantedByAccount(patientAccount);
		profileAccessRepository.saveAndFlush(viewerAccess);

		ProfileAccess revokedAccess = new ProfileAccess();
		revokedAccess.setProfile(profile);
		revokedAccess.setAccount(revokedAccount);
		revokedAccess.setRole(AccessRole.FAMILY);
		revokedAccess.setStatus(AccessStatus.REVOKED);
		revokedAccess.setRevokedAt(Instant.now());
		revokedAccess.setGrantedByAccount(patientAccount);
		profileAccessRepository.saveAndFlush(revokedAccess);

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyViewerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(3)));

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + unrelatedJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + revokedJwt))
			.andExpect(status().isNotFound());

		List<AuditLog> patientViewAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId).stream()
			.filter(a -> AuditService.VISIT_LIST_VIEWED_BY_PATIENT.equals(a.getAction()))
			.toList();
		assertThat(patientViewAudits).hasSize(3);
		assertThat(patientViewAudits)
			.allSatisfy(audit -> assertThat(audit.getHospitalId()).isNull());
	}

	@Test
	void visitsHaveNoUpdateOrDeleteEndpointsInApi() throws Exception {
		// Verify no PUT, PATCH, or DELETE handler exists for any /visits path.
		handlerMapping.getHandlerMethods().forEach((info, method) -> {
			Set<String> patterns = info.getPatternValues();
			boolean isVisitPath = patterns.stream().anyMatch(p -> p.contains("/visits"));
			if (isVisitPath) {
				assertThat(info.getMethodsCondition().getMethods())
					.doesNotContain(RequestMethod.PUT, RequestMethod.PATCH, RequestMethod.DELETE);
			}
		});

		Account caller = createAccount("9876543210");
		String jwt = issueAccessToken(caller);
		UUID hospitalId = UUID.randomUUID();
		UUID profileId = UUID.randomUUID();
		UUID visitId = UUID.randomUUID();

		String hospitalCollection = "/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits";
		String hospitalItem = hospitalCollection + "/" + visitId;
		String profileCollection = "/api/profiles/" + profileId + "/visits";
		String profileItem = profileCollection + "/" + visitId;

		mockMvc.perform(put(hospitalCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());
		mockMvc.perform(patch(hospitalCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());
		mockMvc.perform(delete(hospitalCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());

		mockMvc.perform(put(hospitalItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());
		mockMvc.perform(patch(hospitalItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());
		mockMvc.perform(delete(hospitalItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(put(profileCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());
		mockMvc.perform(patch(profileCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());
		mockMvc.perform(delete(profileCollection).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isMethodNotAllowed());

		mockMvc.perform(put(profileItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());
		mockMvc.perform(patch(profileItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());
		mockMvc.perform(delete(profileItem).header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt))
			.andExpect(status().isNotFound());
	}

	@Test
	void visitResponsesIncludeDoctorSpecializationAndPreserveHistoryOnRemovalOrReadd(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account doctorWithSpec = createAccount("9876543211");
		Account doctorWithoutSpec = createAccount("9876543212");
		Account nurse = createAccount("9876543213");
		Account patient = createAccount("9444444441");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String doctorWithSpecJwt = issueAccessToken(doctorWithSpec);
		String doctorWithoutSpecJwt = issueAccessToken(doctorWithoutSpec);
		String nurseJwt = issueAccessToken(nurse);
		String patientJwt = issueAccessToken(patient);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Specialty Clinic", "REG-SPEC");
		HospitalStaff firstDoctorStaff = addStaff(
			adminJwt,
			hospitalId,
			doctorWithSpec.getMobile(),
			"Dr. Kavya Rao",
			HospitalRole.DOCTOR,
			"Cardiology"
		);
		addStaff(
			adminJwt,
			hospitalId,
			doctorWithoutSpec.getMobile(),
			"Dr. Vikram Mehta",
			HospitalRole.DOCTOR,
			null
		);
		addStaff(adminJwt, hospitalId, nurse.getMobile(), "Nurse Leela", HospitalRole.NURSE, null);

		String demoAadhaar = "090000001002";
		UUID profileId = createHospitalPatient(adminJwt, hospitalId, "Suresh Kumar", "1988-06-15", patient.getMobile(), demoAadhaar);
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1988-06-15",
					  "aadhaar": "%s"
					}
					""".formatted(profile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk());

		LocalDate twoDaysAgo = LocalDate.now().minusDays(2);
		LocalDate yesterday = LocalDate.now().minusDays(1);
		LocalDate today = LocalDate.now();

		// Visit 1: doctor with specialization -> create response includes doctorSpecialization.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorWithSpecJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Chest tightness",
					  "diagnosis": "Mild angina evaluation",
					  "prescriptions": []
					}
					""".formatted(twoDaysAgo)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.doctorSpecialization").value("Cardiology"));

		// Visit 2: doctor without specialization -> doctorSpecialization is null.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorWithoutSpecJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Routine check",
					  "diagnosis": "Normal exam",
					  "prescriptions": []
					}
					""".formatted(yesterday)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.doctorName").value("Dr. Vikram Mehta"))
			.andExpect(jsonPath("$.doctorSpecialization").value(nullValue()));

		// Hospital visit list (read by NURSE) returns specialization accurately.
		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits?page=0&size=20")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nurseJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.content[0].doctorName").value("Dr. Vikram Mehta"))
			.andExpect(jsonPath("$.content[0].doctorSpecialization").value(nullValue()))
			.andExpect(jsonPath("$.content[1].doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.content[1].doctorSpecialization").value("Cardiology"));

		// Remove Dr. Kavya Rao -> patient visit timeline still shows her original specialization.
		mockMvc.perform(delete("/api/hospitals/" + hospitalId + "/staff/" + firstDoctorStaff.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
			.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits?page=0&size=20")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.content[1].doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.content[1].doctorSpecialization").value("Cardiology"));

		// Re-add the same doctor account with a new specialization -> old visit keeps Cardiology, new visit shows Neurology.
		addStaff(
			adminJwt,
			hospitalId,
			doctorWithSpec.getMobile(),
			"Dr. Kavya Rao",
			HospitalRole.DOCTOR,
			"Neurology"
		);

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorWithSpecJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Migraine",
					  "diagnosis": "Episodic migraine",
					  "prescriptions": []
					}
					""".formatted(today)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.doctorSpecialization").value("Neurology"));

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits?page=0&size=20")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(3)))
			.andExpect(jsonPath("$.content[0].doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.content[0].doctorSpecialization").value("Neurology"))
			.andExpect(jsonPath("$.content[1].doctorName").value("Dr. Vikram Mehta"))
			.andExpect(jsonPath("$.content[1].doctorSpecialization").value(nullValue()))
			.andExpect(jsonPath("$.content[2].doctorName").value("Dr. Kavya Rao"))
			.andExpect(jsonPath("$.content[2].doctorSpecialization").value("Cardiology"));

		// Neither logs nor audit rows contain doctor, nurse, or patient names.
		assertThat(output.getAll())
			.doesNotContain("Dr. Kavya Rao", "Dr. Vikram Mehta", "Nurse Leela", "Suresh Kumar", patient.getMobile());
	}

	@Test
	void familyVisitAccessRequiresActiveStatusAndViewPermissionOrOwner() throws Exception {
		Account admin = createAccount("9876543210");
		Account doctor = createAccount("9876543211");
		Account nurse = createAccount("9876543212");
		Account owner = createAccount("9555555551");
		Account viewOnFamily = createAccount("9555555552");
		Account viewOffFamily = createAccount("9555555553");
		Account pendingFamily = createAccount("9555555554");
		Account revokedFamily = createAccount("9555555555");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String doctorJwt = issueAccessToken(doctor);
		String nurseJwt = issueAccessToken(nurse);
		String ownerJwt = issueAccessToken(owner);
		String viewOnJwt = issueAccessToken(viewOnFamily);
		String viewOffJwt = issueAccessToken(viewOffFamily);
		String pendingJwt = issueAccessToken(pendingFamily);
		String revokedJwt = issueAccessToken(revokedFamily);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Care Clinic", "REG-FAM1");
		addStaff(adminJwt, hospitalId, doctor.getMobile(), "Dr. Menon", HospitalRole.DOCTOR);
		addStaff(adminJwt, hospitalId, nurse.getMobile(), "Nurse Maya", HospitalRole.NURSE);

		String demoAadhaar = "090000001003";
		UUID profileId = createHospitalPatient(adminJwt, hospitalId, "Ananya Iyer", "1994-03-20", owner.getMobile(), demoAadhaar);
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1994-03-20",
					  "aadhaar": "%s"
					}
					""".formatted(profile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk());

		createVisit(doctorJwt, hospitalId, profileId, LocalDate.now().minusDays(1), "Fever", "Viral fever");

		ProfileAccess viewOnGrant = new ProfileAccess();
		viewOnGrant.setProfile(profile);
		viewOnGrant.setAccount(viewOnFamily);
		viewOnGrant.setRole(AccessRole.FAMILY);
		viewOnGrant.setCanView(true);
		viewOnGrant.setStatus(AccessStatus.ACTIVE);
		viewOnGrant.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(viewOnGrant);

		ProfileAccess viewOffGrant = new ProfileAccess();
		viewOffGrant.setProfile(profile);
		viewOffGrant.setAccount(viewOffFamily);
		viewOffGrant.setRole(AccessRole.FAMILY);
		viewOffGrant.setCanView(false);
		viewOffGrant.setStatus(AccessStatus.ACTIVE);
		viewOffGrant.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(viewOffGrant);

		ProfileAccess pendingGrant = new ProfileAccess();
		pendingGrant.setProfile(profile);
		pendingGrant.setAccount(pendingFamily);
		pendingGrant.setRole(AccessRole.FAMILY);
		pendingGrant.setCanView(true);
		pendingGrant.setStatus(AccessStatus.PENDING);
		pendingGrant.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(pendingGrant);

		ProfileAccess revokedGrant = new ProfileAccess();
		revokedGrant.setProfile(profile);
		revokedGrant.setAccount(revokedFamily);
		revokedGrant.setRole(AccessRole.FAMILY);
		revokedGrant.setCanView(true);
		revokedGrant.setStatus(AccessStatus.REVOKED);
		revokedGrant.setRevokedAt(Instant.now());
		revokedGrant.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(revokedGrant);

		// OWNER can read visits (including when can_view is false).
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		jdbcTemplate.update(
			"UPDATE profile_access SET can_view = FALSE WHERE profile_id = ? AND account_id = ?",
			profileId,
			owner.getId()
		);
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// ACTIVE family access with View on can read.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewOnJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// ACTIVE with View off, PENDING, and REVOKED all receive 404.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewOffJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + revokedJwt))
			.andExpect(status().isNotFound());

		// Hospital DOCTOR and NURSE access remains unchanged.
		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nurseJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// Only the 3 allowed patient/owner reads generated VISIT_LIST_VIEWED_BY_PATIENT audit rows.
		List<AuditLog> patientAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId).stream()
			.filter(a -> AuditService.VISIT_LIST_VIEWED_BY_PATIENT.equals(a.getAction()))
			.toList();
		assertThat(patientAudits)
			.extracting(a -> a.getActorAccount().getId())
			.containsExactly(owner.getId(), owner.getId(), viewOnFamily.getId());
	}

	@Test
	void unconfirmedLinkHidesVisitsFromPatientAndFamilyUntilConfirmedAndDoctorCanStillAddVisits(
		CapturedOutput output
	) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account doctorB = createAccount("9876543212");
		Account nurseB = createAccount("9876543213");
		Account owner = createAccount("9777777771");
		Account familyViewer = createAccount("9777777772");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String nurseBJwt = issueAccessToken(nurseB);
		String ownerJwt = issueAccessToken(owner);
		String familyViewerJwt = issueAccessToken(familyViewer);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-UNC-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-UNC-B");
		HospitalStaff doctorBStaff = addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. Bose", HospitalRole.DOCTOR);
		addStaff(adminBJwt, hospitalBId, nurseB.getMobile(), "Nurse Nina", HospitalRole.NURSE);

		String demoAadhaar = "090000001010";
		String patientName = "Kavita Sharma";
		UUID profileId = createHospitalPatient(adminAJwt, hospitalAId, patientName, "1991-04-18", owner.getMobile(), demoAadhaar);
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1991-04-18",
					  "aadhaar": "%s"
					}
					""".formatted(profile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk());

		ProfileAccess familyAccess = new ProfileAccess();
		familyAccess.setProfile(profile);
		familyAccess.setAccount(familyViewer);
		familyAccess.setRole(AccessRole.FAMILY);
		familyAccess.setCanView(true);
		familyAccess.setStatus(AccessStatus.ACTIVE);
		familyAccess.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(familyAccess);

		Hospital hospitalB = hospitalRepository.findById(hospitalBId).orElseThrow();
		String hospitalPatientId = "HP-7QK4M2XD";
		String deskName = "Kavita S";
		HospitalPatientLink unconfirmedLinkB = new HospitalPatientLink();
		unconfirmedLinkB.setHospital(hospitalB);
		unconfirmedLinkB.setProfile(profile);
		unconfirmedLinkB.setStatus(HospitalPatientLinkStatus.ACTIVE);
		unconfirmedLinkB.setLinkedByStaff(doctorBStaff);
		unconfirmedLinkB.setHospitalPatientId(hospitalPatientId);
		unconfirmedLinkB.setDeskName(deskName);
		unconfirmedLinkB.setConfirmedAt(null);
		unconfirmedLinkB = hospitalPatientLinkRepository.saveAndFlush(unconfirmedLinkB);

		// Doctor at Hospital B can still add and read visits on an unconfirmed ACTIVE link.
		UUID visitBId = createVisitAndReturnId(
			doctorBJwt,
			hospitalBId,
			profileId,
			LocalDate.now(),
			"Acute migraine",
			"Migraine without aura"
		);

		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].id").value(visitBId.toString()));

		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nurseBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// While unconfirmed, OWNER and FAMILY (with View access) do not see Hospital B's visit on timeline or by ID.
		for (String readerJwt : new String[]{ownerJwt, familyViewerJwt}) {
			mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + readerJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(0)))
				.andExpect(jsonPath("$.totalElements").value(0))
				.andExpect(jsonPath("$.totalPages").value(0));

			mockMvc.perform(get("/api/profiles/" + profileId + "/visits/" + visitBId)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + readerJwt))
				.andExpect(status().isNotFound());
		}

		// After setting confirmed_at, both OWNER and FAMILY (with View access) see the visit.
		unconfirmedLinkB.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(unconfirmedLinkB);

		for (String readerJwt : new String[]{ownerJwt, familyViewerJwt}) {
			mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + readerJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(1)))
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.content[0].id").value(visitBId.toString()))
				.andExpect(jsonPath("$.content[0].hospitalName").value("Hospital B"));
		}

		assertThat(output.getAll())
			.doesNotContain(
				patientName,
				deskName,
				profile.getMvId(),
				owner.getMobile(),
				familyViewer.getMobile(),
				hospitalPatientId,
				"Acute migraine",
				"Migraine without aura"
			);
	}

	@Test
	void patientAndFamilySeeOnlyConfirmedHospitalVisitsWhenOneOfTwoHospitalsIsUnconfirmed() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account adminB = createAccount("9876543212");
		Account doctorB = createAccount("9876543213");
		Account owner = createAccount("9888888881");
		Account familyViewer = createAccount("9888888882");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String doctorAJwt = issueAccessToken(doctorA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String ownerJwt = issueAccessToken(owner);
		String familyViewerJwt = issueAccessToken(familyViewer);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Confirmed Hospital", "REG-TWO-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Unconfirmed Hospital", "REG-TWO-B");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr. Asha", HospitalRole.DOCTOR);
		HospitalStaff doctorBStaff = addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. Vikram", HospitalRole.DOCTOR);

		String demoAadhaar = "090000001011";
		UUID profileId = createHospitalPatient(adminAJwt, hospitalAId, "Ramesh Nair", "1986-09-12", owner.getMobile(), demoAadhaar);
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1986-09-12",
					  "aadhaar": "%s"
					}
					""".formatted(profile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk());

		ProfileAccess familyAccess = new ProfileAccess();
		familyAccess.setProfile(profile);
		familyAccess.setAccount(familyViewer);
		familyAccess.setRole(AccessRole.FAMILY);
		familyAccess.setCanView(true);
		familyAccess.setStatus(AccessStatus.ACTIVE);
		familyAccess.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(familyAccess);

		Hospital hospitalB = hospitalRepository.findById(hospitalBId).orElseThrow();
		HospitalPatientLink unconfirmedLinkB = new HospitalPatientLink();
		unconfirmedLinkB.setHospital(hospitalB);
		unconfirmedLinkB.setProfile(profile);
		unconfirmedLinkB.setStatus(HospitalPatientLinkStatus.ACTIVE);
		unconfirmedLinkB.setLinkedByStaff(doctorBStaff);
		unconfirmedLinkB.setHospitalPatientId("HP-2HOSP99");
		unconfirmedLinkB.setDeskName("Ramesh N");
		unconfirmedLinkB.setConfirmedAt(null);
		hospitalPatientLinkRepository.saveAndFlush(unconfirmedLinkB);

		LocalDate yesterday = LocalDate.now().minusDays(1);
		LocalDate today = LocalDate.now();
		UUID visitAId = createVisitAndReturnId(doctorAJwt, hospitalAId, profileId, yesterday, "Confirmed fever", "Viral fever");
		UUID visitBId = createVisitAndReturnId(doctorBJwt, hospitalBId, profileId, today, "Unconfirmed sprain", "Ankle sprain");

		for (String readerJwt : new String[]{ownerJwt, familyViewerJwt}) {
			MvcResult result = mockMvc.perform(get("/api/profiles/" + profileId + "/visits?page=0&size=20")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + readerJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(1)))
				.andExpect(jsonPath("$.totalElements").value(1))
				.andExpect(jsonPath("$.totalPages").value(1))
				.andExpect(jsonPath("$.content[0].id").value(visitAId.toString()))
				.andExpect(jsonPath("$.content[0].hospitalName").value("Confirmed Hospital"))
				.andExpect(jsonPath("$.content[0].chiefComplaint").value("Confirmed fever"))
				.andReturn();

			assertThat(result.getResponse().getContentAsString())
				.doesNotContain(visitBId.toString(), "Unconfirmed Hospital", "Unconfirmed sprain", "Ankle sprain", "Dr. Vikram");

			mockMvc.perform(get("/api/profiles/" + profileId + "/visits/" + visitBId)
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + readerJwt))
				.andExpect(status().isNotFound());
		}

		// Hospital B doctor still sees Hospital B's visit via hospital endpoint.
		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].id").value(visitBId.toString()));
	}

	private void createVisit(
		String doctorJwt,
		UUID hospitalId,
		UUID profileId,
		LocalDate visitDate,
		String chiefComplaint,
		String diagnosis
	) throws Exception {
		createVisitAndReturnId(doctorJwt, hospitalId, profileId, visitDate, chiefComplaint, diagnosis);
	}

	private UUID createVisitAndReturnId(
		String doctorJwt,
		UUID hospitalId,
		UUID profileId,
		LocalDate visitDate,
		String chiefComplaint,
		String diagnosis
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "%s",
					  "diagnosis": "%s",
					  "prescriptions": [
					    {
					      "medicineName": "Ibuprofen",
					      "morning": 1,
					      "durationDays": 3
					    }
					  ]
					}
					""".formatted(visitDate, chiefComplaint, diagnosis)))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
	}

	private UUID createHospitalPatient(
		String staffJwt,
		UUID hospitalId,
		String fullName,
		String dob,
		String contactMobile
	) throws Exception {
		return createHospitalPatient(staffJwt, hospitalId, fullName, dob, contactMobile, nextUniqueDemoAadhaar());
	}

	private UUID createHospitalPatient(
		String staffJwt,
		UUID hospitalId,
		String fullName,
		String dob,
		String contactMobile,
		String aadhaar
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + staffJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "%s",
					  "gender": "FEMALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(fullName, dob, contactMobile, aadhaar)))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
	}

	private String nextUniqueDemoAadhaar() {
		return String.format("09000000%04d", nextDemoAadhaarSuffix++);
	}

	private UUID registerHospital(String jwt, String name, String regNumber) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new RegisterHospitalRequest(name, regNumber, "Bengaluru", "Admin")
				)))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
	}

	private UUID registerAndApproveHospital(
		String adminJwt,
		String superAdminJwt,
		String name,
		String regNumber
	) throws Exception {
		UUID hospitalId = registerHospital(adminJwt, name, regNumber);
		mockMvc.perform(post("/api/admin/hospitals/" + hospitalId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));
		return hospitalId;
	}

	private HospitalStaff addStaff(
		String adminJwt,
		UUID hospitalId,
		String mobile,
		String fullName,
		HospitalRole role
	) throws Exception {
		return addStaff(adminJwt, hospitalId, mobile, fullName, role, null);
	}

	private HospitalStaff addStaff(
		String adminJwt,
		UUID hospitalId,
		String mobile,
		String fullName,
		HospitalRole role,
		String specialization
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new AddHospitalStaffRequest(mobile, fullName, role, specialization)
				)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID staffId = UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
		return hospitalStaffRepository.findById(staffId).orElseThrow();
	}

	private Account createAccount(String mobile) {
		Account account = new Account();
		account.setMobile(mobile);
		return accountRepository.saveAndFlush(account);
	}

	private String issueAccessToken(Account account) {
		Instant now = Instant.now();
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(account.getId().toString())
			.issuedAt(now)
			.expiresAt(now.plus(Duration.ofMinutes(15)))
			.build();
		return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

}
