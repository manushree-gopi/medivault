package com.medivault.backend.hospital;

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
import com.medivault.backend.profile.AadhaarHmacService;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileStatus;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataAccessException;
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
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers tests for hospital front-desk patient profile creation,
 * duplicate checks, role/hospital isolation, audit logging, listing pagination, and patient claiming.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class HospitalPatientControllerIntegrationTest {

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
	private AuditLogRepository auditLogRepository;

	@Autowired
	private AadhaarHmacService aadhaarHmacService;

	@Autowired
	private JwtEncoder jwtEncoder;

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

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Asha Rao",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "contactMobile": "9876543210",
					  "aadhaar": "012345678901"
					}
					"""))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void frontDeskCreatesUnclaimedProfileWithLinkAndAuditRowAndNoProfileAccess(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account frontDesk = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Sunrise Hospital", "REG-1");
		HospitalStaff frontDeskStaff = addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);

		String demoAadhaar = "012345678901";
		String patientMobile = "9123456789";

		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "  Asha Rao  ",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(patientMobile, demoAadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.mvId").value(matchesPattern("^MV-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.fullName").value("Asha Rao"))
			.andExpect(jsonPath("$.dob").value("1985-08-20"))
			.andExpect(jsonPath("$.gender").value("FEMALE"))
			.andExpect(jsonPath("$.status").value("UNCLAIMED"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 8901"))
			.andExpect(jsonPath("$.contactMobile").doesNotExist())
			.andReturn();

		String responseBody = result.getResponse().getContentAsString();
		assertThat(responseBody).doesNotContain(demoAadhaar);
		JsonNode json = objectMapper.readTree(responseBody);
		UUID profileId = UUID.fromString(json.get("id").asText());

		Profile storedProfile = profileRepository.findById(profileId).orElseThrow();
		assertThat(storedProfile.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);
		assertThat(storedProfile.getCreatedByHospitalId()).isEqualTo(hospitalId);
		assertThat(storedProfile.getContactMobile()).isEqualTo(patientMobile);
		assertThat(storedProfile.getAadhaarLast4()).isEqualTo("8901");
		assertThat(storedProfile.getAadhaarHash()).isEqualTo(aadhaarHmacService.hash(demoAadhaar));
		assertThat(storedProfile.getClaimAttempts()).isZero();

		assertThat(profileAccessRepository.findByProfile_IdAndStatus(profileId, AccessStatus.ACTIVE)).isEmpty();
		assertThat(profileAccessRepository.findAll()).isEmpty();

		List<HospitalPatientLink> links = hospitalPatientLinkRepository.findByProfile_Id(profileId);
		assertThat(links).hasSize(1);
		HospitalPatientLink link = links.get(0);
		assertThat(link.getHospital().getId()).isEqualTo(hospitalId);
		assertThat(link.getStatus()).isEqualTo(HospitalPatientLinkStatus.ACTIVE);
		assertThat(link.getLinkedByStaff().getId()).isEqualTo(frontDeskStaff.getId());
		assertThat(link.getLinkedAt()).isNotNull();
		assertThat(link.getUnlinkedAt()).isNull();

		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId);
		assertThat(audits).hasSize(1);
		AuditLog audit = audits.get(0);
		assertThat(audit.getActorAccount().getId()).isEqualTo(frontDesk.getId());
		assertThat(audit.getHospitalId()).isEqualTo(hospitalId);
		assertThat(audit.getProfileId()).isEqualTo(profileId);
		assertThat(audit.getAction()).isEqualTo(AuditService.HOSPITAL_PROFILE_CREATED);
		assertThat(audit.getCreatedAt()).isNotNull();

		Map<String, Object> auditRow = jdbcTemplate.queryForMap(
			"SELECT * FROM audit_logs WHERE id = ?",
			audit.getId()
		);
		for (Object value : auditRow.values()) {
			if (value != null) {
				assertThat(value.toString())
					.doesNotContain("Asha", "Rao", patientMobile, demoAadhaar);
			}
		}

		// HOSPITAL_ADMIN can also create with a valid demo Aadhaar.
		String adminCreatedAadhaar = "012345678902";
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Rohan Iyer",
					  "dob": "1992-03-10",
					  "gender": "MALE",
					  "contactMobile": "9123456780",
					  "aadhaar": "%s"
					}
					""".formatted(adminCreatedAadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("UNCLAIMED"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 8902"));

		assertThat(output.getAll())
			.doesNotContain(demoAadhaar)
			.doesNotContain(adminCreatedAadhaar);
	}

	@Test
	void doctorRemovedStaffOtherHospitalStaffAndPendingHospitalGet404() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account nurseA = createAccount("9876543212");
		Account labTechA = createAccount("9876543216");
		Account removedDeskA = createAccount("9876543213");
		Account nonStaff = createAccount("9876543217");
		Account adminB = createAccount("9876543214");
		Account pendingAdmin = createAccount("9876543215");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String doctorAJwt = issueAccessToken(doctorA);
		String nurseAJwt = issueAccessToken(nurseA);
		String labTechAJwt = issueAccessToken(labTechA);
		String removedDeskAJwt = issueAccessToken(removedDeskA);
		String nonStaffJwt = issueAccessToken(nonStaff);
		String adminBJwt = issueAccessToken(adminB);
		String pendingAdminJwt = issueAccessToken(pendingAdmin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-B");
		UUID pendingHospitalId = registerHospital(pendingAdminJwt, "Pending Hospital", "REG-P");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr. Vikram", HospitalRole.DOCTOR);
		addStaff(adminAJwt, hospitalAId, nurseA.getMobile(), "Nurse Meera", HospitalRole.NURSE);
		addStaff(adminAJwt, hospitalAId, labTechA.getMobile(), "Lab Tech", HospitalRole.LAB_TECH);
		HospitalStaff removedDesk = addStaff(adminAJwt, hospitalAId, removedDeskA.getMobile(), "Desk Removed", HospitalRole.FRONT_DESK);
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete(
				"/api/hospitals/" + hospitalAId + "/staff/" + removedDesk.getId()
			).header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isNoContent());

		String payload = """
			{
			  "fullName": "Test Patient",
			  "dob": "1990-01-01",
			  "gender": "OTHER",
			  "contactMobile": "9000000001",
			  "aadhaar": "012345678903"
			}
			""";

		// DOCTOR, NURSE, LAB_TECH, REMOVED FRONT_DESK, and non-staff get 404 on create.
		for (String unauthorizedCreateJwt : new String[]{doctorAJwt, nurseAJwt, labTechAJwt, removedDeskAJwt, nonStaffJwt}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + unauthorizedCreateJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(payload))
				.andExpect(status().isNotFound());
		}

		// DOCTOR and NURSE of the ACTIVE hospital can list patients (200).
		for (String allowedListJwt : new String[]{doctorAJwt, nurseAJwt}) {
			mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + allowedListJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(0)));
		}

		// LAB_TECH, REMOVED FRONT_DESK, and non-staff still get 404 on list.
		for (String unauthorizedListJwt : new String[]{labTechAJwt, removedDeskAJwt, nonStaffJwt}) {
			mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + unauthorizedListJwt))
				.andExpect(status().isNotFound());
		}

		// Staff of Hospital A cannot create or list in Hospital B (404).
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isNotFound());

		// PENDING hospital cannot create or list (404).
		mockMvc.perform(post("/api/hospitals/" + pendingHospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingAdminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/hospitals/" + pendingHospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingAdminJwt))
			.andExpect(status().isNotFound());

		assertThat(profileRepository.count()).isZero();
	}

	@Test
	void validationRejectsNonZeroAadhaarMissingMobileAndBadInputsWithoutLoggingAadhaar(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminJwt = issueAccessToken(admin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Care Hospital", "REG-C");

		String nonZeroAadhaar = "123456789012";
		String shortAadhaar = "01234567890";

		// 12-digit Aadhaar not starting with 0 must return 400 with exact message.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Asha Rao",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "contactMobile": "9876543211",
					  "aadhaar": "%s"
					}
					""".formatted(nonZeroAadhaar)))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Use a demo Aadhaar number that starts with 0"));

		// Short/malformed Aadhaar rejected.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Asha Rao",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "contactMobile": "9876543211",
					  "aadhaar": "%s"
					}
					""".formatted(shortAadhaar)))
			.andExpect(status().isBadRequest());

		String validAadhaar = "012345678904";

		// Mobile is required and must be 10 digits.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Asha Rao",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "aadhaar": "%s"
					}
					""".formatted(validAadhaar)))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Asha Rao",
					  "dob": "1985-08-20",
					  "gender": "FEMALE",
					  "contactMobile": "12345",
					  "aadhaar": "%s"
					}
					""".formatted(validAadhaar)))
			.andExpect(status().isBadRequest());

		// Future DOB rejected.
		String tomorrow = LocalDate.now().plusDays(1).toString();
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Future Baby",
					  "dob": "%s",
					  "gender": "MALE",
					  "contactMobile": "9876543211",
					  "aadhaar": "%s"
					}
					""".formatted(tomorrow, validAadhaar)))
			.andExpect(status().isBadRequest());

		assertThat(profileRepository.count()).isZero();
		assertThat(output.getAll())
			.doesNotContain(nonZeroAadhaar)
			.doesNotContain(shortAadhaar)
			.doesNotContain(validAadhaar);
	}

	@Test
	void duplicateAadhaarAndDuplicateMobileDobNameReturnGeneric409AndNoAadhaarLeaks(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-B");

		String demoAadhaar = "099988887777";
		MvcResult created = mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Priya Nair",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "9111111111",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isCreated())
			.andReturn();

		String existingMvId = objectMapper.readTree(created.getResponse().getContentAsString()).get("mvId").asText();
		String existingId = objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText();

		// Mismatched details on duplicate Aadhaar gives 409 "Details don't match, please check" with no stored details.
		MvcResult dupAadhaarResult = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Different Person",
					  "dob": "1980-01-01",
					  "gender": "MALE",
					  "contactMobile": "9222222222",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Details don't match, please check"))
			.andReturn();

		assertThat(dupAadhaarResult.getResponse().getContentAsString())
			.doesNotContain("Priya", "Nair", "9111111111", existingMvId, existingId, demoAadhaar, hospitalAId.toString());

		// Duplicate mobile + dob + case-insensitive full name with a DIFFERENT Aadhaar gives the exact same generic 409.
		MvcResult dupNameMobileResult = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "  PRIYA nair ",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "9111111111",
					  "aadhaar": "099988887778"
					}
					"""))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Details don't match, please check"))
			.andReturn();

		assertThat(dupNameMobileResult.getResponse().getContentAsString())
			.isEqualTo(dupAadhaarResult.getResponse().getContentAsString());
		assertThat(dupNameMobileResult.getResponse().getContentAsString())
			.doesNotContain("Priya", "Nair", "9111111111", existingMvId, existingId, demoAadhaar, "099988887778", hospitalAId.toString());

		// Same mobile + dob but different name (with a different Aadhaar) is allowed (e.g., family member sharing phone).
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Twin Sister",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "9111111111",
					  "aadhaar": "099988887779"
					}
					"""))
			.andExpect(status().isCreated());

		Map<String, Object> row = jdbcTemplate.queryForMap(
			"SELECT * FROM profiles WHERE id = ?",
			UUID.fromString(existingId)
		);
		assertThat(row.get("aadhaar_last4")).isEqualTo("7777");
		assertThat(row.get("aadhaar_hash")).isEqualTo(aadhaarHmacService.hash(demoAadhaar));
		for (Object value : row.values()) {
			if (value != null) {
				assertThat(value.toString()).doesNotContain(demoAadhaar);
			}
		}

		assertThat(output.getAll()).doesNotContain(demoAadhaar);
	}

	@Test
	void listShowsOnlyActiveLinksForHospitalWithPagingAndEndToEndClaimWorks() throws Exception {
		Account adminA = createAccount("9876543210");
		Account frontDeskA = createAccount("9876543211");
		Account adminB = createAccount("9876543212");
		Account patientAccount = createAccount("9333333331");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String frontDeskAJwt = issueAccessToken(frontDeskA);
		String adminBJwt = issueAccessToken(adminB);
		String patientJwt = issueAccessToken(patientAccount);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-B");
		addStaff(adminAJwt, hospitalAId, frontDeskA.getMobile(), "Front Desk A", HospitalRole.FRONT_DESK);

		String patientOneId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Patient One", "1985-08-20", patientAccount.getMobile(), "011122223331");
		String patientTwoId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Patient Two", "1986-01-01", "9333333332", "011122223332");
		String patientThreeId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Patient Three", "1987-02-02", "9333333333", "011122223333");
		String hospitalBPatientId = createHospitalPatient(adminBJwt, hospitalBId, "Hospital B Patient", "1988-03-03", "9444444444", "011122223334");

		// Create an UNLINKED row in Hospital A and ensure it is excluded from listing.
		Profile unlinkedProfile = new Profile();
		unlinkedProfile.setMvId("MV-UNLINK01");
		unlinkedProfile.setFullName("Unlinked Patient");
		unlinkedProfile.setDob(LocalDate.of(1980, 1, 1));
		unlinkedProfile.setGender(Gender.MALE);
		unlinkedProfile.setContactMobile("9555555555");
		unlinkedProfile.setStatus(ProfileStatus.UNCLAIMED);
		unlinkedProfile.setCreatedByHospitalId(hospitalAId);
		unlinkedProfile = profileRepository.saveAndFlush(unlinkedProfile);

		Hospital hospitalA = hospitalRepository.findById(hospitalAId).orElseThrow();
		HospitalStaff adminAStaff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalAId, adminA.getId(), HospitalStaffStatus.ACTIVE)
			.orElseThrow();
		HospitalPatientLink unlinkedRow = new HospitalPatientLink();
		unlinkedRow.setHospital(hospitalA);
		unlinkedRow.setProfile(unlinkedProfile);
		unlinkedRow.setLinkedByStaff(adminAStaff);
		unlinkedRow.setStatus(HospitalPatientLinkStatus.UNLINKED);
		unlinkedRow.setUnlinkedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(unlinkedRow);

		// Hospital A page 0 size 2 -> newest 2 of 3 active links.
		MvcResult page0Result = mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients?page=0&size=2")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskAJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(2)))
			.andExpect(jsonPath("$.page").value(0))
			.andExpect(jsonPath("$.size").value(2))
			.andExpect(jsonPath("$.totalElements").value(3))
			.andExpect(jsonPath("$.totalPages").value(2))
			.andExpect(jsonPath("$.content[0].profileId").value(patientThreeId))
			.andExpect(jsonPath("$.content[0].fullName").value("Patient Three"))
			.andExpect(jsonPath("$.content[0].status").value("UNCLAIMED"))
			.andExpect(jsonPath("$.content[0].mvId").isNotEmpty())
			.andExpect(jsonPath("$.content[0].linkedAt").isNotEmpty())
			.andExpect(jsonPath("$.content[1].profileId").value(patientTwoId))
			.andExpect(jsonPath("$.content[1].fullName").value("Patient Two"))
			.andReturn();

		assertThat(page0Result.getResponse().getContentAsString())
			.doesNotContain("Hospital B Patient", "Unlinked Patient", "9333333333", "011122223331", "011122223332", "011122223333", "011122223334");

		// Hospital A page 1 size 2 -> oldest 1 of 3 active links.
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients?page=1&size=2")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskAJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].profileId").value(patientOneId))
			.andExpect(jsonPath("$.content[0].fullName").value("Patient One"))
			.andExpect(jsonPath("$.content[0].status").value("UNCLAIMED"));

		// Hospital B sees only its own patient.
		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].profileId").value(hospitalBPatientId))
			.andExpect(jsonPath("$.content[0].fullName").value("Hospital B Patient"));

		// Invalid paging bounds are rejected with 400.
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients?page=0&size=51")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskAJwt))
			.andExpect(status().isBadRequest());
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients?page=-1&size=10")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskAJwt))
			.andExpect(status().isBadRequest());

		// Matching mobile account sees Patient One in GET /api/profiles/claimable (masked name only) and can claim it via MV-ID.
		Profile patientOne = profileRepository.findById(UUID.fromString(patientOneId)).orElseThrow();

		mockMvc.perform(get("/api/profiles/claimable")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].maskedName").value("P**********"))
			.andExpect(jsonPath("$[0].id").doesNotExist());

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1985-08-20",
					  "aadhaar": "011122223331"
					}
					""".formatted(patientOne.getMvId())))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(patientOneId))
			.andExpect(jsonPath("$.mvId").value(patientOne.getMvId()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 3331"));

		List<AuditLog> patientOneAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(patientOne.getId());
		assertThat(patientOneAudits)
			.extracting(AuditLog::getAction)
			.containsExactly(AuditService.HOSPITAL_PROFILE_CREATED, AuditService.PROFILE_CLAIMED);
		AuditLog claimedAudit = patientOneAudits.get(1);
		assertThat(claimedAudit.getActorAccount().getId()).isEqualTo(patientAccount.getId());
		assertThat(claimedAudit.getHospitalId()).isEqualTo(hospitalAId);
		assertThat(claimedAudit.getProfileId()).isEqualTo(patientOne.getId());

		// After claiming, Hospital A list reflects the profile's updated ACTIVE status.
		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients?page=1&size=2")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskAJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content[0].fullName").value("Patient One"))
			.andExpect(jsonPath("$.content[0].status").value("ACTIVE"));

		// Verify audit_logs rows created during this test cannot be updated or deleted.
		UUID anyAuditId = auditLogRepository.findAll().get(0).getId();
		assertThatThrownBy(() -> jdbcTemplate.update(
			"UPDATE audit_logs SET action = 'OTHER' WHERE id = ?",
			anyAuditId
		)).isInstanceOf(DataAccessException.class);
		assertThatThrownBy(() -> jdbcTemplate.update(
			"DELETE FROM audit_logs WHERE id = ?",
			anyAuditId
		)).isInstanceOf(DataAccessException.class);
	}

	@Test
	void doctorAndNurseCanListPatientsWithProfileIdAndWithoutSensitiveFieldsOrAuditLogs(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account frontDeskA = createAccount("9876543211");
		Account doctorA = createAccount("9876543212");
		Account nurseA = createAccount("9876543213");
		Account labTechA = createAccount("9876543214");
		Account adminB = createAccount("9876543215");
		Account doctorB = createAccount("9876543216");
		Account nonStaff = createAccount("9876543217");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String frontDeskAJwt = issueAccessToken(frontDeskA);
		String doctorAJwt = issueAccessToken(doctorA);
		String nurseAJwt = issueAccessToken(nurseA);
		String labTechAJwt = issueAccessToken(labTechA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String nonStaffJwt = issueAccessToken(nonStaff);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-B");
		addStaff(adminAJwt, hospitalAId, frontDeskA.getMobile(), "Front Desk A", HospitalRole.FRONT_DESK);
		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr. Asha", HospitalRole.DOCTOR);
		addStaff(adminAJwt, hospitalAId, nurseA.getMobile(), "Nurse Nina", HospitalRole.NURSE);
		addStaff(adminAJwt, hospitalAId, labTechA.getMobile(), "Lab Tech", HospitalRole.LAB_TECH);
		addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. Bose", HospitalRole.DOCTOR);

		String firstDob = "1988-04-12";
		String firstMobile = "9111222333";
		String firstAadhaar = "012345678901";
		String secondDob = "1979-11-05";
		String secondMobile = "9444555666";
		String secondAadhaar = "012345678902";
		String otherHospitalAadhaar = "012345678903";

		String firstPatientId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Kavya Menon", firstDob, firstMobile, firstAadhaar);
		String secondPatientId = createHospitalPatient(frontDeskAJwt, hospitalAId, "Suresh Verma", secondDob, secondMobile, secondAadhaar);
		createHospitalPatient(adminBJwt, hospitalBId, "Other Hospital Patient", "1990-02-02", "9777888999", otherHospitalAadhaar);

		Profile firstProfile = profileRepository.findById(UUID.fromString(firstPatientId)).orElseThrow();
		Profile secondProfile = profileRepository.findById(UUID.fromString(secondPatientId)).orElseThrow();
		long auditCountBeforeList = auditLogRepository.count();

		// DOCTOR, NURSE, FRONT_DESK, and HOSPITAL_ADMIN all get 200 with profileId and no dob/aadhaar/contactMobile.
		for (String allowedJwt : new String[]{doctorAJwt, nurseAJwt, frontDeskAJwt, adminAJwt}) {
			MvcResult result = mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + allowedJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(2)))
				.andExpect(jsonPath("$.content[0].profileId").value(secondPatientId))
				.andExpect(jsonPath("$.content[0].mvId").value(secondProfile.getMvId()))
				.andExpect(jsonPath("$.content[0].fullName").value("Suresh Verma"))
				.andExpect(jsonPath("$.content[0].status").value("UNCLAIMED"))
				.andExpect(jsonPath("$.content[0].linkedAt").isNotEmpty())
				.andExpect(jsonPath("$.content[1].profileId").value(firstPatientId))
				.andExpect(jsonPath("$.content[1].mvId").value(firstProfile.getMvId()))
				.andExpect(jsonPath("$.content[1].fullName").value("Kavya Menon"))
				.andExpect(jsonPath("$.content[1].status").value("UNCLAIMED"))
				.andExpect(jsonPath("$.content[1].linkedAt").isNotEmpty())
				.andReturn();

			assertListResponseContainsOnlySafeFields(
				result.getResponse().getContentAsString(),
				firstDob,
				secondDob,
				firstAadhaar,
				"XXXX XXXX 8901",
				firstMobile,
				secondMobile,
				"Other Hospital Patient"
			);
		}

		// LAB_TECH, other-hospital staff, and non-staff get 404 on list.
		for (String unauthorizedListJwt : new String[]{labTechAJwt, doctorBJwt, adminBJwt, nonStaffJwt}) {
			mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + unauthorizedListJwt))
				.andExpect(status().isNotFound());
		}

		// DOCTOR and NURSE still get 404 when trying POST create patient.
		String createPayload = """
			{
			  "fullName": "Blocked Create",
			  "dob": "1991-01-01",
			  "gender": "FEMALE",
			  "contactMobile": "9555666777",
			  "aadhaar": "012345678904"
			}
			""";
		for (String clinicalJwt : new String[]{doctorAJwt, nurseAJwt}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + clinicalJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(createPayload))
				.andExpect(status().isNotFound());
		}

		// Listing must not write audit log rows or log names/MV-IDs.
		assertThat(auditLogRepository.count()).isEqualTo(auditCountBeforeList);
		assertThat(output.getAll())
			.doesNotContain(
				"Kavya Menon",
				"Suresh Verma",
				firstProfile.getMvId(),
				secondProfile.getMvId(),
				firstAadhaar,
				secondAadhaar,
				otherHospitalAadhaar,
				firstMobile,
				secondMobile
			);
	}

	@Test
	void missingNullAndBlankAadhaarReturn400WithoutCreatingProfileLinkOrAuditForFrontDeskAndAdmin() throws Exception {
		Account admin = createAccount("9876543210");
		Account frontDesk = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Sunrise Hospital", "REG-REQ-1");
		addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);

		long auditCountBefore = auditLogRepository.count();
		List<String> invalidBodies = List.of(
			"""
				{
				  "fullName": "Asha Rao",
				  "dob": "1985-08-20",
				  "gender": "FEMALE",
				  "contactMobile": "9123456789"
				}
				""",
			"""
				{
				  "fullName": "Asha Rao",
				  "dob": "1985-08-20",
				  "gender": "FEMALE",
				  "contactMobile": "9123456789",
				  "aadhaar": null
				}
				""",
			"""
				{
				  "fullName": "Asha Rao",
				  "dob": "1985-08-20",
				  "gender": "FEMALE",
				  "contactMobile": "9123456789",
				  "aadhaar": ""
				}
				""",
			"""
				{
				  "fullName": "Asha Rao",
				  "dob": "1985-08-20",
				  "gender": "FEMALE",
				  "contactMobile": "9123456789",
				  "aadhaar": "   "
				}
				"""
		);

		for (String staffJwt : new String[]{frontDeskJwt, adminJwt}) {
			for (String body : invalidBodies) {
				mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + staffJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content(body))
					.andExpect(status().isBadRequest())
					.andExpect(jsonPath("$.error").value("Demo Aadhaar is required"));
			}
		}

		assertThat(profileRepository.count()).isZero();
		assertThat(hospitalPatientLinkRepository.count()).isZero();
		assertThat(auditLogRepository.count()).isEqualTo(auditCountBefore);
	}

	@Test
	void existingProfileWithoutAadhaarAppearsInListAndCanBeClaimedWithoutAadhaar() throws Exception {
		Account admin = createAccount("9876543210");
		Account frontDesk = createAccount("9876543211");
		Account patientAccount = createAccount("9333333344");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String patientJwt = issueAccessToken(patientAccount);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Legacy Hospital", "REG-LEG-1");
		HospitalStaff frontDeskStaff = addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);
		Hospital hospital = hospitalRepository.findById(hospitalId).orElseThrow();

		Profile legacyProfile = new Profile();
		legacyProfile.setMvId("MV-LEGACY01");
		legacyProfile.setFullName("Meena Devi");
		legacyProfile.setDob(LocalDate.of(1990, 4, 15));
		legacyProfile.setGender(Gender.FEMALE);
		legacyProfile.setContactMobile(patientAccount.getMobile());
		legacyProfile.setStatus(ProfileStatus.UNCLAIMED);
		legacyProfile.setAadhaarLast4(null);
		legacyProfile.setAadhaarHash(null);
		legacyProfile.setCreatedByHospitalId(hospitalId);
		legacyProfile.setClaimAttempts(0);
		legacyProfile = profileRepository.saveAndFlush(legacyProfile);

		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(legacyProfile);
		link.setStatus(HospitalPatientLinkStatus.ACTIVE);
		link.setLinkedByStaff(frontDeskStaff);
		link.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(link);

		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].profileId").value(legacyProfile.getId().toString()))
			.andExpect(jsonPath("$.content[0].mvId").value("MV-LEGACY01"))
			.andExpect(jsonPath("$.content[0].fullName").value("Meena Devi"))
			.andExpect(jsonPath("$.content[0].status").value("UNCLAIMED"));

		mockMvc.perform(get("/api/profiles/claimable")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].maskedName").value("M*********"));

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-LEGACY01",
					  "dob": "1990-04-15"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(legacyProfile.getId().toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()));

		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].status").value("ACTIVE"));
	}

	@Test
	void deskCreatedProfileCannotBeClaimedWithoutAadhaarAndCanBeClaimedWithCorrectAadhaar() throws Exception {
		Account admin = createAccount("9876543210");
		Account frontDesk = createAccount("9876543211");
		Account patientAccount = createAccount("9333333355");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String patientJwt = issueAccessToken(patientAccount);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Desk Claim Hospital", "REG-DESK-1");
		addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);

		String demoAadhaar = "012345678905";
		String profileId = createHospitalPatient(
			frontDeskJwt,
			hospitalId,
			"Lakshmi Nair",
			"1987-09-25",
			patientAccount.getMobile(),
			demoAadhaar
		);
		Profile createdProfile = profileRepository.findById(UUID.fromString(profileId)).orElseThrow();

		// Missing Aadhaar on claim returns the same generic 404 as other claim failures.
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1987-09-25"
					}
					""".formatted(createdProfile.getMvId())))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"));

		// Claiming with the matching Aadhaar succeeds.
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + patientJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1987-09-25",
					  "aadhaar": "%s"
					}
					""".formatted(createdProfile.getMvId(), demoAadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(profileId))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 8905"));
	}

	@Test
	void deskRegistrationCreatesConfirmedLinkWithNullHospitalPatientIdAndDeskName() throws Exception {
		Account admin = createAccount("9876543210");
		Account frontDesk = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String frontDeskJwt = issueAccessToken(frontDesk);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerAndApproveHospital(adminJwt, superAdminJwt, "Sunrise Hospital", "REG-V10-DESK");
		addStaff(adminJwt, hospitalId, frontDesk.getMobile(), "Front Desk Clerk", HospitalRole.FRONT_DESK);

		String frontDeskProfileId = createHospitalPatient(
			frontDeskJwt,
			hospitalId,
			"Asha Rao",
			"1985-08-20",
			"9123456789",
			"012345678911"
		);
		assertConfirmedDeskLinkWithNullSecondaryFields(UUID.fromString(frontDeskProfileId));

		String adminProfileId = createHospitalPatient(
			adminJwt,
			hospitalId,
			"Rohan Iyer",
			"1992-03-10",
			"9123456780",
			"012345678912"
		);
		assertConfirmedDeskLinkWithNullSecondaryFields(UUID.fromString(adminProfileId));
	}

	@Test
	void unconfirmedLinkHidesMvIdAndStoredNameInHospitalPatientListWithRoleScopedProfileId(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account frontDeskB = createAccount("9876543212");
		Account doctorB = createAccount("9876543213");
		Account nurseB = createAccount("9876543214");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String frontDeskBJwt = issueAccessToken(frontDeskB);
		String doctorBJwt = issueAccessToken(doctorB);
		String nurseBJwt = issueAccessToken(nurseB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-UNCONF-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-UNCONF-B");
		HospitalStaff frontDeskBStaff = addStaff(adminBJwt, hospitalBId, frontDeskB.getMobile(), "Desk B", HospitalRole.FRONT_DESK);
		addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. B", HospitalRole.DOCTOR);
		addStaff(adminBJwt, hospitalBId, nurseB.getMobile(), "Nurse B", HospitalRole.NURSE);

		String storedMobile = "9666666661";
		String storedAadhaar = "012345678921";
		String storedName = "Priya Stored Name";
		String priyaId = createHospitalPatient(adminAJwt, hospitalAId, storedName, "1990-05-10", storedMobile, storedAadhaar);
		Profile priyaProfile = profileRepository.findById(UUID.fromString(priyaId)).orElseThrow();

		String localConfirmedName = "Confirmed Local Patient";
		String localConfirmedMobile = "9666666662";
		String localConfirmedAadhaar = "012345678922";
		String localConfirmedId = createHospitalPatient(frontDeskBJwt, hospitalBId, localConfirmedName, "1988-02-14", localConfirmedMobile, localConfirmedAadhaar);
		Profile localConfirmedProfile = profileRepository.findById(UUID.fromString(localConfirmedId)).orElseThrow();

		Hospital hospitalB = hospitalRepository.findById(hospitalBId).orElseThrow();
		String hospitalPatientId = "HP-8XM3K9PL";
		String deskTypedName = "Priya Desk Typed";
		HospitalPatientLink unconfirmedLink = new HospitalPatientLink();
		unconfirmedLink.setHospital(hospitalB);
		unconfirmedLink.setProfile(priyaProfile);
		unconfirmedLink.setStatus(HospitalPatientLinkStatus.ACTIVE);
		unconfirmedLink.setLinkedByStaff(frontDeskBStaff);
		unconfirmedLink.setLinkedAt(Instant.now().plusSeconds(5));
		unconfirmedLink.setHospitalPatientId(hospitalPatientId);
		unconfirmedLink.setDeskName(deskTypedName);
		unconfirmedLink.setConfirmedAt(null);
		unconfirmedLink = hospitalPatientLinkRepository.saveAndFlush(unconfirmedLink);

		// FRONT_DESK and HOSPITAL_ADMIN: unconfirmed row hides profileId, mvId, fullName, and ProfileStatus.
		for (String deskJwt : new String[]{frontDeskBJwt, adminBJwt}) {
			MvcResult result = mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + deskJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(2)))
				.andExpect(jsonPath("$.content[0].profileId").value(nullValue()))
				.andExpect(jsonPath("$.content[0].mvId").value(nullValue()))
				.andExpect(jsonPath("$.content[0].fullName").value(nullValue()))
				.andExpect(jsonPath("$.content[0].status").value("Not linked yet"))
				.andExpect(jsonPath("$.content[0].linkedAt").isNotEmpty())
				.andExpect(jsonPath("$.content[0].deskName").value(deskTypedName))
				.andExpect(jsonPath("$.content[0].hospitalPatientId").value(hospitalPatientId))
				.andExpect(jsonPath("$.content[1].profileId").value(localConfirmedId))
				.andExpect(jsonPath("$.content[1].mvId").value(localConfirmedProfile.getMvId()))
				.andExpect(jsonPath("$.content[1].fullName").value(localConfirmedName))
				.andExpect(jsonPath("$.content[1].status").value("UNCLAIMED"))
				.andExpect(jsonPath("$.content[1].deskName").value(nullValue()))
				.andExpect(jsonPath("$.content[1].hospitalPatientId").value(nullValue()))
				.andReturn();

			assertUnconfirmedItemHasNoStoredData(
				result.getResponse().getContentAsString(),
				priyaProfile,
				storedName,
				storedMobile,
				storedAadhaar,
				false
			);
		}

		// DOCTOR and NURSE: unconfirmed row returns profileId (for Visits button) and still hides mvId, fullName, and ProfileStatus.
		for (String clinicalJwt : new String[]{doctorBJwt, nurseBJwt}) {
			MvcResult result = mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + clinicalJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(2)))
				.andExpect(jsonPath("$.content[0].profileId").value(priyaId))
				.andExpect(jsonPath("$.content[0].mvId").value(nullValue()))
				.andExpect(jsonPath("$.content[0].fullName").value(nullValue()))
				.andExpect(jsonPath("$.content[0].status").value("Not linked yet"))
				.andExpect(jsonPath("$.content[0].linkedAt").isNotEmpty())
				.andExpect(jsonPath("$.content[0].deskName").value(deskTypedName))
				.andExpect(jsonPath("$.content[0].hospitalPatientId").value(hospitalPatientId))
				.andExpect(jsonPath("$.content[1].profileId").value(localConfirmedId))
				.andExpect(jsonPath("$.content[1].mvId").value(localConfirmedProfile.getMvId()))
				.andExpect(jsonPath("$.content[1].fullName").value(localConfirmedName))
				.andExpect(jsonPath("$.content[1].status").value("UNCLAIMED"))
				.andReturn();

			assertUnconfirmedItemHasNoStoredData(
				result.getResponse().getContentAsString(),
				priyaProfile,
				storedName,
				storedMobile,
				storedAadhaar,
				true
			);
		}

		// Once confirmed, all roles see the stored profileId, mvId, fullName, and ProfileStatus.
		unconfirmedLink.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(unconfirmedLink);

		for (String allowedJwt : new String[]{frontDeskBJwt, adminBJwt, doctorBJwt, nurseBJwt}) {
			mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + allowedJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.content", hasSize(2)))
				.andExpect(jsonPath("$.content[0].profileId").value(priyaId))
				.andExpect(jsonPath("$.content[0].mvId").value(priyaProfile.getMvId()))
				.andExpect(jsonPath("$.content[0].fullName").value(storedName))
				.andExpect(jsonPath("$.content[0].status").value("UNCLAIMED"))
				.andExpect(jsonPath("$.content[0].deskName").value(deskTypedName))
				.andExpect(jsonPath("$.content[0].hospitalPatientId").value(hospitalPatientId));
		}

		assertThat(output.getAll())
			.doesNotContain(
				storedName,
				deskTypedName,
				localConfirmedName,
				priyaProfile.getMvId(),
				localConfirmedProfile.getMvId(),
				storedMobile,
				localConfirmedMobile,
				storedAadhaar,
				localConfirmedAadhaar,
				hospitalPatientId
			);
	}

	@Test
	void secondHospitalLinksExistingAadhaarAndPreservesProfileFieldsWithoutLeakingToDeskOrLogs(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account frontDeskB = createAccount("9876543212");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String frontDeskBJwt = issueAccessToken(frontDeskB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-LINK-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-LINK-B");
		HospitalStaff frontDeskBStaff = addStaff(adminBJwt, hospitalBId, frontDeskB.getMobile(), "Desk B", HospitalRole.FRONT_DESK);

		String sharedAadhaar = "077766665555";
		String storedName = "Priya Stored";
		String storedMobile = "9111111111";
		String profileIdStr = createHospitalPatient(adminAJwt, hospitalAId, storedName, "1991-06-15", storedMobile, sharedAadhaar);
		UUID profileId = UUID.fromString(profileIdStr);
		Profile storedBefore = profileRepository.findById(profileId).orElseThrow();

		// Hospital B links the same Aadhaar with matching DOB & gender, different mobile, and different desk name.
		String deskTypedName = "Priya Desk B";
		String deskMobile = "9222222222";
		MvcResult linkResult = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "  %s  ",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(deskTypedName, deskMobile, sharedAadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.dob").value(nullValue()))
			.andExpect(jsonPath("$.gender").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.deskName").value(deskTypedName))
			.andExpect(jsonPath("$.hospitalPatientId").value(matchesPattern("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(false))
			.andExpect(jsonPath("$.message").value(nullValue()))
			.andReturn();

		String linkBody = linkResult.getResponse().getContentAsString();
		String hpId = objectMapper.readTree(linkBody).get("hospitalPatientId").asText();
		assertThat(linkBody).doesNotContain(
			storedBefore.getMvId(),
			storedName,
			storedMobile,
			sharedAadhaar,
			"1991-06-15",
			"FEMALE",
			"UNCLAIMED",
			profileIdStr,
			"XXXX"
		);

		// Profile count and stored profile fields are completely unchanged.
		assertThat(profileRepository.count()).isEqualTo(1L);
		Profile storedAfter = profileRepository.findById(profileId).orElseThrow();
		assertThat(storedAfter.getFullName()).isEqualTo(storedName);
		assertThat(storedAfter.getContactMobile()).isEqualTo(storedMobile);
		assertThat(storedAfter.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);
		assertThat(storedAfter.getCreatedByHospitalId()).isEqualTo(hospitalAId);

		// Hospital B link is ACTIVE, unconfirmed, and carries HP-ID and desk_name.
		HospitalPatientLink linkB = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalBId, profileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		assertThat(linkB.getConfirmedAt()).isNull();
		assertThat(linkB.getDeskName()).isEqualTo(deskTypedName);
		assertThat(linkB.getHospitalPatientId()).isEqualTo(hpId);
		assertThat(linkB.getLinkedByStaff().getId()).isEqualTo(frontDeskBStaff.getId());

		// Audit log row records HOSPITAL_PATIENT_LINKED with IDs only.
		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId);
		assertThat(audits).extracting(AuditLog::getAction)
			.containsExactly(AuditService.HOSPITAL_PROFILE_CREATED, AuditService.HOSPITAL_PATIENT_LINKED);
		Map<String, Object> linkedAuditRow = jdbcTemplate.queryForMap(
			"SELECT * FROM audit_logs WHERE id = ?",
			audits.get(1).getId()
		);
		assertThat(linkedAuditRow.get("actor_account_id")).isEqualTo(frontDeskB.getId());
		assertThat(linkedAuditRow.get("hospital_id")).isEqualTo(hospitalBId);
		assertThat(linkedAuditRow.get("profile_id")).isEqualTo(profileId);
		for (Object value : linkedAuditRow.values()) {
			if (value != null) {
				assertThat(value.toString()).doesNotContain(
					storedName, deskTypedName, storedBefore.getMvId(), storedMobile, deskMobile, sharedAadhaar, hpId
				);
			}
		}

		assertThat(output.getAll()).doesNotContain(
			storedName, deskTypedName, storedBefore.getMvId(), storedMobile, deskMobile, sharedAadhaar, hpId
		);
	}

	@Test
	void mismatchedDobGenderOrConflictingAadhaarReturnByteIdenticalGeneric409WithoutLeakingOrLogging(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-MIS-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-MIS-B");

		String aadhaarOne = "077711112222";
		String mobileOne = "9111111111";
		String nameOne = "Priya Nair";
		String idOne = createHospitalPatient(adminAJwt, hospitalAId, nameOne, "1991-06-15", mobileOne, aadhaarOne);
		Profile profileOne = profileRepository.findById(UUID.fromString(idOne)).orElseThrow();

		// Create a second profile with same DOB & gender as profileOne but different mobile/name/Aadhaar.
		String aadhaarTwo = "077711113333";
		String mobileTwo = "9222222222";
		String nameTwo = "Kiran Rao";
		createHospitalPatient(adminAJwt, hospitalAId, nameTwo, "1991-06-15", mobileTwo, aadhaarTwo);

		// Create a legacy profile WITHOUT Aadhaar.
		Profile noAadhaarProfile = new Profile();
		noAadhaarProfile.setMvId("MV-NOAAD01");
		noAadhaarProfile.setFullName("Meena Devi");
		noAadhaarProfile.setDob(LocalDate.of(1990, 4, 15));
		noAadhaarProfile.setGender(Gender.FEMALE);
		noAadhaarProfile.setContactMobile("9333333344");
		noAadhaarProfile.setStatus(ProfileStatus.UNCLAIMED);
		noAadhaarProfile.setCreatedByHospitalId(hospitalAId);
		noAadhaarProfile = profileRepository.saveAndFlush(noAadhaarProfile);

		long profilesBefore = profileRepository.count();
		long linksBefore = hospitalPatientLinkRepository.count();
		long auditsBefore = auditLogRepository.count();

		String wrongDobBody = performRejectedRegistration(adminBJwt, hospitalBId, nameOne, "1991-06-16", "FEMALE", mobileOne, aadhaarOne);
		String wrongGenderBody = performRejectedRegistration(adminBJwt, hospitalBId, nameOne, "1991-06-15", "MALE", mobileOne, aadhaarOne);
		String diffAadhaarBody = performRejectedRegistration(adminBJwt, hospitalBId, "  PRIYA nair ", "1991-06-15", "FEMALE", mobileOne, "077711114444");
		String noAadhaarBody = performRejectedRegistration(adminBJwt, hospitalBId, "Meena Devi", "1990-04-15", "FEMALE", "9333333344", "077711115555");
		String mixedProfileBody = performRejectedRegistration(adminBJwt, hospitalBId, nameTwo, "1991-06-15", "FEMALE", mobileTwo, aadhaarOne);

		assertThat(wrongDobBody).isEqualTo("{\"error\":\"Details don't match, please check\"}");
		assertThat(wrongGenderBody).isEqualTo(wrongDobBody);
		assertThat(diffAadhaarBody).isEqualTo(wrongDobBody);
		assertThat(noAadhaarBody).isEqualTo(wrongDobBody);
		assertThat(mixedProfileBody).isEqualTo(wrongDobBody);

		assertThat(profileRepository.count()).isEqualTo(profilesBefore);
		assertThat(hospitalPatientLinkRepository.count()).isEqualTo(linksBefore);
		assertThat(auditLogRepository.count()).isEqualTo(auditsBefore);

		assertThat(output.getAll()).doesNotContain(
			nameOne, nameTwo, "Meena Devi",
			profileOne.getMvId(), noAadhaarProfile.getMvId(),
			mobileOne, mobileTwo, "9333333344",
			aadhaarOne, aadhaarTwo, "077711114444", "077711115555"
		);
	}

	@Test
	void sameHospitalReregistrationReturnsAlreadyRegisteredWithoutCreatingRowsOrLeaking(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-DUP-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-DUP-B");

		String aadhaar = "088811112222";
		String storedName = "Priya Nair";
		String storedMobile = "9111111111";
		String profileIdStr = createHospitalPatient(adminAJwt, hospitalAId, storedName, "1991-06-15", storedMobile, aadhaar);
		UUID profileId = UUID.fromString(profileIdStr);
		Profile profile = profileRepository.findById(profileId).orElseThrow();

		// Hospital B links the patient first.
		String deskNameB = "Priya Desk B";
		MvcResult linkBResult = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "9222222222",
					  "aadhaar": "%s"
					}
					""".formatted(deskNameB, aadhaar)))
			.andExpect(status().isCreated())
			.andReturn();
		String hpIdB = objectMapper.readTree(linkBResult.getResponse().getContentAsString()).get("hospitalPatientId").asText();

		long profilesBefore = profileRepository.count();
		long linksBefore = hospitalPatientLinkRepository.count();
		long auditsBefore = auditLogRepository.count();

		// 1. Hospital B registers again by Aadhaar (different mobile & name) -> 200 Already registered with HP-ID and "Not linked yet".
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Priya Another Name",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "9333333333",
					  "aadhaar": "%s"
					}
					""".formatted(aadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.dob").value(nullValue()))
			.andExpect(jsonPath("$.gender").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.deskName").value(deskNameB))
			.andExpect(jsonPath("$.hospitalPatientId").value(hpIdB))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(true))
			.andExpect(jsonPath("$.message").value("Already registered"));

		// 2. Hospital B registers again by stored mobile + DOB + name (with same Aadhaar).
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(storedName, storedMobile, aadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.deskName").value(deskNameB))
			.andExpect(jsonPath("$.hospitalPatientId").value(hpIdB))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(true))
			.andExpect(jsonPath("$.message").value("Already registered"));

		// 3. Hospital A (first hospital, confirmed link) registers again by Aadhaar AND by mobile + DOB + name.
		for (String[] input : new String[][]{
			{"Priya Different", "9444444444"},
			{storedName, storedMobile}
		}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "fullName": "%s",
						  "dob": "1991-06-15",
						  "gender": "FEMALE",
						  "contactMobile": "%s",
						  "aadhaar": "%s"
						}
						""".formatted(input[0], input[1], aadhaar)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.id").value(nullValue()))
				.andExpect(jsonPath("$.mvId").value(nullValue()))
				.andExpect(jsonPath("$.fullName").value(nullValue()))
				.andExpect(jsonPath("$.dob").value(nullValue()))
				.andExpect(jsonPath("$.gender").value(nullValue()))
				.andExpect(jsonPath("$.status").value("Linked"))
				.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
				.andExpect(jsonPath("$.deskName").value(nullValue()))
				.andExpect(jsonPath("$.hospitalPatientId").value(nullValue()))
				.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
				.andExpect(jsonPath("$.alreadyRegistered").value(true))
				.andExpect(jsonPath("$.message").value("Already registered"));
		}

		// 4. After Hospital B's link is confirmed, re-registering at Hospital B returns "Linked" with stored deskName and HP-ID, and still no MV-ID or stored profile fields.
		HospitalPatientLink linkB = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalBId, profileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		linkB.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(linkB);

		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "1991-06-15",
					  "gender": "FEMALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(storedName, storedMobile, aadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.dob").value(nullValue()))
			.andExpect(jsonPath("$.gender").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Linked"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.deskName").value(deskNameB))
			.andExpect(jsonPath("$.hospitalPatientId").value(hpIdB))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(true))
			.andExpect(jsonPath("$.message").value("Already registered"));

		assertThat(profileRepository.count()).isEqualTo(profilesBefore);
		assertThat(hospitalPatientLinkRepository.count()).isEqualTo(linksBefore);
		assertThat(auditLogRepository.count()).isEqualTo(auditsBefore);
		assertThat(output.getAll()).doesNotContain(
			storedName, deskNameB, "Priya Another Name", "Priya Different",
			profile.getMvId(), storedMobile, "9222222222", "9333333333", "9444444444",
			aadhaar, hpIdB
		);
	}

	@Test
	void unlinkedLinkAllowsRelinkWithFreshHpIdAndAlwaysNullConfirmedAtEvenAtCreatingHospital() throws Exception {
		Account adminA = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-RELINK-A");

		String aadhaar = "088822223333";
		String profileIdStr = createHospitalPatient(adminAJwt, hospitalAId, "Sita Menon", "1989-03-10", "9111222333", aadhaar);
		UUID profileId = UUID.fromString(profileIdStr);

		HospitalPatientLink originalLink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalAId, profileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		originalLink.setStatus(HospitalPatientLinkStatus.UNLINKED);
		originalLink.setUnlinkedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(originalLink);

		// Re-registering at the creating hospital after UNLINKED must create a new ACTIVE unconfirmed link with HP-ID.
		MvcResult relinkResult = mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Sita Relinked",
					  "dob": "1989-03-10",
					  "gender": "FEMALE",
					  "contactMobile": "9111222444",
					  "aadhaar": "%s"
					}
					""".formatted(aadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.deskName").value("Sita Relinked"))
			.andExpect(jsonPath("$.hospitalPatientId").value(matchesPattern("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(false))
			.andReturn();

		String newHpId = objectMapper.readTree(relinkResult.getResponse().getContentAsString()).get("hospitalPatientId").asText();
		HospitalPatientLink newActiveLink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalAId, profileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		assertThat(newActiveLink.getId()).isNotEqualTo(originalLink.getId());
		assertThat(newActiveLink.getConfirmedAt()).isNull();
		assertThat(newActiveLink.getHospitalPatientId()).isEqualTo(newHpId);
		assertThat(newActiveLink.getDeskName()).isEqualTo("Sita Relinked");
		assertThat(hospitalPatientLinkRepository.findByProfile_Id(profileId)).hasSize(2);
	}

	@Test
	void unconfirmedSecondHospitalLinkHidesVisitsFromPatientTimelineEndToEnd() throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account doctorB = createAccount("9876543212");
		Account owner = createAccount("9555555551");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorBJwt = issueAccessToken(doctorB);
		String ownerJwt = issueAccessToken(owner);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-VIS-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-VIS-B");
		addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. B", HospitalRole.DOCTOR);

		String aadhaar = "066655554444";
		MvcResult created = mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Rohan Verma",
					  "dob": "1992-05-05",
					  "gender": "MALE",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(owner.getMobile(), aadhaar)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID profileId = UUID.fromString(objectMapper.readTree(created.getResponse().getContentAsString()).get("id").asText());
		String mvId = objectMapper.readTree(created.getResponse().getContentAsString()).get("mvId").asText();

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "1992-05-05",
					  "aadhaar": "%s"
					}
					""".formatted(mvId, aadhaar)))
			.andExpect(status().isOk());

		// Hospital B links the same person at the desk.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Rohan Desk B",
					  "dob": "1992-05-05",
					  "gender": "MALE",
					  "contactMobile": "9666666666",
					  "aadhaar": "%s"
					}
					""".formatted(aadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("Not linked yet"));

		// Patient timeline is empty before any visit and before confirmation.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(0)))
			.andExpect(jsonPath("$.totalElements").value(0));

		// Hospital B doctor sees profileId in patient list (for Visits navigation) while MV-ID/stored name stay hidden.
		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].profileId").value(profileId.toString()))
			.andExpect(jsonPath("$.content[0].mvId").value(nullValue()))
			.andExpect(jsonPath("$.content[0].fullName").value(nullValue()))
			.andExpect(jsonPath("$.content[0].status").value("Not linked yet"));

		// Hospital B doctor adds a visit on the unconfirmed link and can read it back on the hospital endpoint.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Knee pain",
					  "diagnosis": "Mild sprain"
					}
					""".formatted(LocalDate.now())))
			.andExpect(status().isCreated());

		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].chiefComplaint").value("Knee pain"));

		// Patient timeline STILL shows nothing from Hospital B before HP-ID confirmation.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(0)))
			.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void concurrentRegistrationsAtSameHospitalProduceExactlyOneActiveLink() throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-CONC-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-CONC-B");

		String aadhaar = "055544443333";
		String profileIdStr = createHospitalPatient(adminAJwt, hospitalAId, "Ananya Concurrent", "1993-07-21", "9123456789", aadhaar);
		UUID profileId = UUID.fromString(profileIdStr);

		String payload = """
			{
			  "fullName": "Ananya B",
			  "dob": "1993-07-21",
			  "gender": "FEMALE",
			  "contactMobile": "9234567890",
			  "aadhaar": "%s"
			}
			""".formatted(aadhaar);

		CountDownLatch readyLatch = new CountDownLatch(2);
		CountDownLatch startLatch = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Callable<MvcResult> registerTask = () -> {
				readyLatch.countDown();
				startLatch.await(5, TimeUnit.SECONDS);
				return mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content(payload))
					.andReturn();
			};

			Future<MvcResult> futureOne = executor.submit(registerTask);
			Future<MvcResult> futureTwo = executor.submit(registerTask);
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();

			MvcResult resultOne = futureOne.get(15, TimeUnit.SECONDS);
			MvcResult resultTwo = futureTwo.get(15, TimeUnit.SECONDS);

			assertThat(profileRepository.count()).isEqualTo(1L);
			List<HospitalPatientLink> hospitalBActiveLinks = hospitalPatientLinkRepository
				.findByHospital_IdAndStatus(hospitalBId, HospitalPatientLinkStatus.ACTIVE);
			assertThat(hospitalBActiveLinks).hasSize(1);
			HospitalPatientLink winnerLink = hospitalBActiveLinks.get(0);
			assertThat(winnerLink.getProfile().getId()).isEqualTo(profileId);
			assertThat(winnerLink.getConfirmedAt()).isNull();
			assertThat(winnerLink.getHospitalPatientId()).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");

			for (MvcResult res : new MvcResult[]{resultOne, resultTwo}) {
				int status = res.getResponse().getStatus();
				assertThat(status).isIn(200, 201);
				JsonNode body = objectMapper.readTree(res.getResponse().getContentAsString());
				assertThat(body.get("id").isNull()).isTrue();
				assertThat(body.get("mvId").isNull()).isTrue();
				assertThat(body.get("fullName").isNull()).isTrue();
				assertThat(body.get("status").asText()).isEqualTo("Not linked yet");
				assertThat(body.get("deskName").asText()).isEqualTo("Ananya B");
				assertThat(body.get("hospitalPatientId").asText()).isEqualTo(winnerLink.getHospitalPatientId());
				assertThat(body.get("linkStatus").asText()).isEqualTo("ACTIVE");
				if (status == 201) {
					assertThat(body.get("alreadyRegistered").asBoolean()).isFalse();
					assertThat(body.get("message").isNull()).isTrue();
				} else {
					assertThat(body.get("alreadyRegistered").asBoolean()).isTrue();
					assertThat(body.get("message").asText()).isEqualTo("Already registered");
				}
			}
		} finally {
			executor.shutdownNow();
		}
	}

	private String performRejectedRegistration(
		String jwt,
		UUID hospitalId,
		String fullName,
		String dob,
		String gender,
		String mobile,
		String aadhaar
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "%s",
					  "gender": "%s",
					  "contactMobile": "%s",
					  "aadhaar": "%s"
					}
					""".formatted(fullName, dob, gender, mobile, aadhaar)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Details don't match, please check"))
			.andReturn();
		return result.getResponse().getContentAsString();
	}

	private void assertUnconfirmedItemHasNoStoredData(
		String responseBody,
		Profile hiddenProfile,
		String storedName,
		String storedMobile,
		String storedAadhaar,
		boolean expectProfileId
	) throws Exception {
		JsonNode root = objectMapper.readTree(responseBody);
		JsonNode unconfirmedItem = root.get("content").get(0);
		List<String> fieldNames = new ArrayList<>();
		unconfirmedItem.fieldNames().forEachRemaining(fieldNames::add);
		assertThat(fieldNames).containsExactlyInAnyOrder(
			"profileId", "mvId", "fullName", "status", "linkedAt", "deskName", "hospitalPatientId"
		);
		String itemJson = unconfirmedItem.toString();
		assertThat(itemJson)
			.doesNotContain(hiddenProfile.getMvId(), storedName, storedMobile, storedAadhaar, "UNCLAIMED", "ACTIVE");
		if (!expectProfileId) {
			assertThat(itemJson).doesNotContain(hiddenProfile.getId().toString());
		}
	}

	private void assertConfirmedDeskLinkWithNullSecondaryFields(UUID profileId) {
		List<HospitalPatientLink> links = hospitalPatientLinkRepository.findByProfile_Id(profileId);
		assertThat(links).hasSize(1);
		HospitalPatientLink link = links.get(0);
		assertThat(link.getStatus()).isEqualTo(HospitalPatientLinkStatus.ACTIVE);
		assertThat(link.getConfirmedAt()).isNotNull();
		assertThat(link.getHospitalPatientId()).isNull();
		assertThat(link.getDeskName()).isNull();
	}

	private void assertListResponseContainsOnlySafeFields(String responseBody, String... forbiddenFragments) throws Exception {
		JsonNode root = objectMapper.readTree(responseBody);
		for (JsonNode item : root.get("content")) {
			List<String> fieldNames = new ArrayList<>();
			item.fieldNames().forEachRemaining(fieldNames::add);
			assertThat(fieldNames).containsExactlyInAnyOrder(
				"profileId", "mvId", "fullName", "status", "linkedAt", "deskName", "hospitalPatientId"
			);
		}
		assertThat(responseBody).doesNotContain("dob", "aadhaar", "aadhaarMasked", "aadhaarLast4", "aadhaarHash", "contactMobile", "gender");
		for (String forbidden : forbiddenFragments) {
			assertThat(responseBody).doesNotContain(forbidden);
		}
	}

	private String createHospitalPatient(
		String staffJwt,
		UUID hospitalId,
		String fullName,
		String dob,
		String contactMobile,
		String aadhaar
	) throws Exception {
		String effectiveAadhaar = aadhaar != null ? aadhaar : nextUniqueDemoAadhaar();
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
					""".formatted(fullName, dob, contactMobile, effectiveAadhaar)))
			.andExpect(status().isCreated())
			.andReturn();
		return objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText();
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
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(new AddHospitalStaffRequest(mobile, fullName, role, null))))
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
