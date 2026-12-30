package com.medivault.backend.hospital;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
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
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers integration tests for hospital onboarding,
 * super-admin review, and hospital staff role/access enforcement.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class HospitalControllerIntegrationTest {

	private static final String SUPER_ADMIN_MOBILE_ONE = "9999999991";
	private static final String SUPER_ADMIN_MOBILE_TWO = "9999999992";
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
	private JwtEncoder jwtEncoder;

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
		registry.add("SUPER_ADMIN_MOBILES", () -> SUPER_ADMIN_MOBILE_ONE + ", " + SUPER_ADMIN_MOBILE_TWO);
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
	void noJwtGives401AcrossAllHospitalAndAdminEndpoints() throws Exception {
		UUID someHospitalId = UUID.randomUUID();
		UUID someStaffId = UUID.randomUUID();

		mockMvc.perform(post("/api/hospitals")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "name": "City Care",
					  "registrationNumber": "REG-100",
					  "city": "Bengaluru",
					  "adminName": "Dr. Rao"
					}
					"""))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/hospitals/mine"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/admin/hospitals?status=PENDING"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/admin/hospitals/" + someHospitalId + "/approve"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/admin/hospitals/" + someHospitalId + "/reject"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/hospitals/" + someHospitalId + "/staff")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543210",
					  "fullName": "Dr. Sen",
					  "role": "DOCTOR"
					}
					"""))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/hospitals/" + someHospitalId + "/staff"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(delete("/api/hospitals/" + someHospitalId + "/staff/" + someStaffId))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void registerCreatesPendingHospitalWithCallerAsAdminAndListsInMine() throws Exception {
		Account caller = createAccount("9876543210");
		String callerJwt = issueAccessToken(caller);

		MvcResult result = mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + callerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "name": "Apollo Health Center",
					  "registrationNumber": "KA/BLR/2026/0091",
					  "city": "Bengaluru",
					  "adminName": "Dr. Meera Nair"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.name").value("Apollo Health Center"))
			.andExpect(jsonPath("$.registrationNumber").value("KA/BLR/2026/0091"))
			.andExpect(jsonPath("$.city").value("Bengaluru"))
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andExpect(jsonPath("$.decidedAt").value(nullValue()))
			.andReturn();

		UUID hospitalId = UUID.fromString(
			objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText()
		);

		Hospital storedHospital = hospitalRepository.findById(hospitalId).orElseThrow();
		assertThat(storedHospital.getStatus()).isEqualTo(HospitalStatus.PENDING);
		assertThat(storedHospital.getCreatedByAccount().getId()).isEqualTo(caller.getId());
		assertThat(storedHospital.getDecidedAt()).isNull();

		List<HospitalStaff> staffList = hospitalStaffRepository.findByHospitalIdAndStatusWithAccount(
			hospitalId,
			HospitalStaffStatus.ACTIVE
		);
		assertThat(staffList).hasSize(1);
		HospitalStaff adminStaff = staffList.get(0);
		assertThat(adminStaff.getAccount().getId()).isEqualTo(caller.getId());
		assertThat(adminStaff.getFullName()).isEqualTo("Dr. Meera Nair");
		assertThat(adminStaff.getRole()).isEqualTo(HospitalRole.HOSPITAL_ADMIN);
		assertThat(adminStaff.getStatus()).isEqualTo(HospitalStaffStatus.ACTIVE);

		mockMvc.perform(get("/api/hospitals/mine")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + callerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(hospitalId.toString()))
			.andExpect(jsonPath("$[0].name").value("Apollo Health Center"))
			.andExpect(jsonPath("$[0].status").value("PENDING"))
			.andExpect(jsonPath("$[0].role").value("HOSPITAL_ADMIN"));
	}

	@Test
	void nonSuperAdminGets404AndSuperAdminCanListApproveAndReject(CapturedOutput output) throws Exception {
		Account creator = createAccount("9876543210");
		Account nonSuperAdmin = createAccount("9876543211");
		Account superAdminOne = createAccount(SUPER_ADMIN_MOBILE_ONE);
		Account superAdminTwo = createAccount(SUPER_ADMIN_MOBILE_TWO);

		String creatorJwt = issueAccessToken(creator);
		String nonSuperAdminJwt = issueAccessToken(nonSuperAdmin);
		String superAdminOneJwt = issueAccessToken(superAdminOne);
		String superAdminTwoJwt = issueAccessToken(superAdminTwo);

		UUID hospitalAId = registerHospital(creatorJwt, "Sunrise Hospital", "REG-A", "Pune", "Admin A");
		UUID hospitalBId = registerHospital(creatorJwt, "Metro Clinic", "REG-B", "Mumbai", "Admin B");

		// Non-super-admin gets 404 on every admin endpoint.
		mockMvc.perform(get("/api/admin/hospitals?status=PENDING")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonSuperAdminJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/admin/hospitals/" + hospitalAId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonSuperAdminJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/admin/hospitals/" + hospitalBId + "/reject")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonSuperAdminJwt))
			.andExpect(status().isNotFound());

		// Super admin lists pending hospitals.
		mockMvc.perform(get("/api/admin/hospitals?status=PENDING")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[0].id").value(hospitalAId.toString()))
			.andExpect(jsonPath("$[1].id").value(hospitalBId.toString()));

		// Super admin 1 approves hospital A; super admin 2 rejects hospital B.
		mockMvc.perform(post("/api/admin/hospitals/" + hospitalAId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(hospitalAId.toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.decidedAt").isNotEmpty());

		mockMvc.perform(post("/api/admin/hospitals/" + hospitalBId + "/reject")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminTwoJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(hospitalBId.toString()))
			.andExpect(jsonPath("$.status").value("REJECTED"))
			.andExpect(jsonPath("$.decidedAt").isNotEmpty());

		// Already decided hospitals cannot be decided again.
		mockMvc.perform(post("/api/admin/hospitals/" + hospitalAId + "/reject")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isConflict());

		mockMvc.perform(get("/api/admin/hospitals?status=PENDING")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/admin/hospitals?status=ACTIVE")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(hospitalAId.toString()));

		// Unknown hospital returns 404 even for super admin.
		mockMvc.perform(post("/api/admin/hospitals/" + UUID.randomUUID() + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminOneJwt))
			.andExpect(status().isNotFound());

		// Super admin mobile list must never be logged.
		assertThat(output.getAll())
			.doesNotContain(SUPER_ADMIN_MOBILE_ONE)
			.doesNotContain(SUPER_ADMIN_MOBILE_TWO);
	}

	@Test
	void pendingAndRejectedHospitalsCannotAddListOrRemoveStaff() throws Exception {
		Account admin = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);
		String adminJwt = issueAccessToken(admin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID pendingHospitalId = registerHospital(adminJwt, "Pending Care", "REG-P1", "Jaipur", "Admin P");

		mockMvc.perform(post("/api/hospitals/" + pendingHospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543222",
					  "fullName": "Dr. Kavya",
					  "role": "DOCTOR"
					}
					"""))
			.andExpect(status().isConflict());

		mockMvc.perform(get("/api/hospitals/" + pendingHospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
			.andExpect(status().isConflict());

		assertThat(hospitalStaffRepository.findByHospitalIdAndStatusWithAccount(
			pendingHospitalId,
			HospitalStaffStatus.ACTIVE
		)).hasSize(1);

		// Reject the hospital and verify staff actions remain blocked.
		mockMvc.perform(post("/api/admin/hospitals/" + pendingHospitalId + "/reject")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("REJECTED"));

		mockMvc.perform(post("/api/hospitals/" + pendingHospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543222",
					  "fullName": "Dr. Kavya",
					  "role": "DOCTOR"
					}
					"""))
			.andExpect(status().isConflict());
	}

	@Test
	void staffIsolationDoctorRestrictionDuplicate409AndNewAccountCreation(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerHospital(adminAJwt, "Hospital A", "REG-A1", "Delhi", "Admin A");
		UUID hospitalBId = registerHospital(adminBJwt, "Hospital B", "REG-B1", "Noida", "Admin B");
		approveHospital(superAdminJwt, hospitalAId);
		approveHospital(superAdminJwt, hospitalBId);

		// Staff member of hospital A gets 404 (never 403) on hospital B resources.
		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543299",
					  "fullName": "Unauthorized Add",
					  "role": "NURSE"
					}
					"""))
			.andExpect(status().isNotFound());

		HospitalStaff adminBStaff = hospitalStaffRepository
			.findByHospitalIdAndStatusWithAccount(hospitalBId, HospitalStaffStatus.ACTIVE)
			.get(0);
		mockMvc.perform(delete("/api/hospitals/" + hospitalBId + "/staff/" + adminBStaff.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isNotFound());

		// Admin A adds a doctor whose mobile has no account yet -> account is created (mobile only).
		String doctorMobile = "9111222333";
		assertThat(accountRepository.findByMobile(doctorMobile)).isEmpty();

		MvcResult addDoctorResult = mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "fullName": "Dr. Vikram Joshi",
					  "role": "DOCTOR"
					}
					""".formatted(doctorMobile)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.hospitalId").value(hospitalAId.toString()))
			.andExpect(jsonPath("$.fullName").value("Dr. Vikram Joshi"))
			.andExpect(jsonPath("$.role").value("DOCTOR"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.mobileMasked").value("XXXXXX2333"))
			.andReturn();

		String addBody = addDoctorResult.getResponse().getContentAsString();
		assertThat(addBody).doesNotContain(doctorMobile);

		Account doctorAccount = accountRepository.findByMobile(doctorMobile).orElseThrow();
		assertThat(doctorAccount.getLastLoginAt()).isNull();
		String doctorJwt = issueAccessToken(doctorAccount);

		// Doctor sees Hospital A in /mine with DOCTOR role.
		mockMvc.perform(get("/api/hospitals/mine")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(hospitalAId.toString()))
			.andExpect(jsonPath("$[0].role").value("DOCTOR"))
			.andExpect(jsonPath("$[0].status").value("ACTIVE"));

		// Doctor gets 404 on hospital B too.
		mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt))
			.andExpect(status().isNotFound());

		// A DOCTOR cannot add, list, or delete staff on Hospital A.
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9111222444",
					  "fullName": "Nurse Asha",
					  "role": "NURSE"
					}
					"""))
			.andExpect(status().isForbidden());

		mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt))
			.andExpect(status().isForbidden());

		mockMvc.perform(delete("/api/hospitals/" + hospitalAId + "/staff/" + adminBStaff.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt))
			.andExpect(status().isForbidden());

		// Duplicate staff gives 409 with a generic message that does not leak mobile or existing details.
		MvcResult duplicateResult = mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "fullName": "Another Name",
					  "role": "NURSE"
					}
					""".formatted(doctorMobile)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Staff member already exists for this hospital"))
			.andReturn();

		assertThat(duplicateResult.getResponse().getContentAsString())
			.doesNotContain(doctorMobile)
			.doesNotContain("Dr. Vikram Joshi")
			.doesNotContain("DOCTOR");

		// Admin A lists active staff (2 members) and never sees raw mobiles.
		MvcResult staffListResult = mockMvc.perform(get("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andReturn();

		assertThat(staffListResult.getResponse().getContentAsString())
			.doesNotContain(doctorMobile)
			.doesNotContain(adminA.getMobile());
		assertThat(output.getAll())
			.doesNotContain(doctorMobile)
			.doesNotContain(adminA.getMobile());
	}

	@Test
	void removedStaffLosesAccessImmediatelyAndLastAdminCannotBeRemoved() throws Exception {
		Account primaryAdmin = createAccount("9876543210");
		Account secondaryAdmin = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);

		String primaryAdminJwt = issueAccessToken(primaryAdmin);
		String secondaryAdminJwt = issueAccessToken(secondaryAdmin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerHospital(primaryAdminJwt, "Care Plus", "REG-CP1", "Chennai", "Primary Admin");
		approveHospital(superAdminJwt, hospitalId);

		// Add secondary admin so there are two active HOSPITAL_ADMINs.
		MvcResult addSecondAdminResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + primaryAdminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "fullName": "Secondary Admin",
					  "role": "HOSPITAL_ADMIN"
					}
					""".formatted(secondaryAdmin.getMobile())))
			.andExpect(status().isCreated())
			.andReturn();

		UUID secondaryStaffId = UUID.fromString(
			objectMapper.readTree(addSecondAdminResult.getResponse().getContentAsString()).get("id").asText()
		);

		// Secondary admin can access staff list while active.
		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + secondaryAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)));

		// Primary admin removes secondary admin.
		mockMvc.perform(delete("/api/hospitals/" + hospitalId + "/staff/" + secondaryStaffId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + primaryAdminJwt))
			.andExpect(status().isNoContent());

		HospitalStaff removedRecord = hospitalStaffRepository.findById(secondaryStaffId).orElseThrow();
		assertThat(removedRecord.getStatus()).isEqualTo(HospitalStaffStatus.REMOVED);
		assertThat(removedRecord.getRemovedAt()).isNotNull();

		// Removed staff member loses access on the very next request (with the exact same JWT).
		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + secondaryAdminJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + secondaryAdminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543255",
					  "fullName": "Lab Tech",
					  "role": "LAB_TECH"
					}
					"""))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/hospitals/mine")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + secondaryAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		// Last active HOSPITAL_ADMIN cannot be removed.
		HospitalStaff primaryStaffRecord = hospitalStaffRepository
			.findByHospitalIdAndStatusWithAccount(hospitalId, HospitalStaffStatus.ACTIVE)
			.get(0);

		mockMvc.perform(delete("/api/hospitals/" + hospitalId + "/staff/" + primaryStaffRecord.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + primaryAdminJwt))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Hospital must keep at least one active admin"));

		HospitalStaff stillActive = hospitalStaffRepository.findById(primaryStaffRecord.getId()).orElseThrow();
		assertThat(stillActive.getStatus()).isEqualTo(HospitalStaffStatus.ACTIVE);
		assertThat(stillActive.getRemovedAt()).isNull();

		// Previously removed staff member can be re-added as active staff.
		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + primaryAdminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "fullName": "Rejoined Desk",
					  "role": "FRONT_DESK"
					}
					""".formatted(secondaryAdmin.getMobile())))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("FRONT_DESK"))
			.andExpect(jsonPath("$.status").value("ACTIVE"));
	}

	@Test
	void invalidPayloadsReturn400BadRequest() throws Exception {
		Account caller = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);
		String callerJwt = issueAccessToken(caller);
		String superAdminJwt = issueAccessToken(superAdmin);

		mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + callerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "name": " ",
					  "registrationNumber": "REG-1",
					  "city": "Pune",
					  "adminName": "Admin"
					}
					"""))
			.andExpect(status().isBadRequest());

		UUID hospitalId = registerHospital(callerJwt, "Valid Hospital", "REG-V1", "Pune", "Valid Admin");
		approveHospital(superAdminJwt, hospitalId);

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + callerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "12345",
					  "fullName": "Dr. Test",
					  "role": "DOCTOR"
					}
					"""))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + callerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9876543219",
					  "fullName": "Dr. Test",
					  "role": "UNKNOWN_ROLE"
					}
					"""))
			.andExpect(status().isBadRequest());
	}

	@Test
	void doctorSpecializationIsSavedReturnedInStaffListAndBlankStoredAsNull(CapturedOutput output) throws Exception {
		Account admin = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);
		String adminJwt = issueAccessToken(admin);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalId = registerHospital(adminJwt, "Spec Hospital", "REG-SP1", "Chennai", "Admin Spec");
		approveHospital(superAdminJwt, hospitalId);

		// Doctor with specialization (trimmed).
		MvcResult withSpecResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9111111001",
					  "fullName": "Dr. Kavya Nair",
					  "role": "DOCTOR",
					  "specialization": "  Cardiology  "
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("DOCTOR"))
			.andExpect(jsonPath("$.specialization").value("Cardiology"))
			.andReturn();
		UUID docWithSpecId = UUID.fromString(
			objectMapper.readTree(withSpecResult.getResponse().getContentAsString()).get("id").asText()
		);
		assertThat(hospitalStaffRepository.findById(docWithSpecId).orElseThrow().getSpecialization())
			.isEqualTo("Cardiology");

		// Doctor without specialization.
		MvcResult withoutSpecResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9111111002",
					  "fullName": "Dr. Arjun Rao",
					  "role": "DOCTOR"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("DOCTOR"))
			.andExpect(jsonPath("$.specialization").value(nullValue()))
			.andReturn();
		UUID docWithoutSpecId = UUID.fromString(
			objectMapper.readTree(withoutSpecResult.getResponse().getContentAsString()).get("id").asText()
		);
		assertThat(hospitalStaffRepository.findById(docWithoutSpecId).orElseThrow().getSpecialization())
			.isNull();

		// Doctor with blank specialization -> stored as null.
		MvcResult blankDocResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9111111003",
					  "fullName": "Dr. Priya Sen",
					  "role": "DOCTOR",
					  "specialization": "   "
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.specialization").value(nullValue()))
			.andReturn();
		UUID blankDocId = UUID.fromString(
			objectMapper.readTree(blankDocResult.getResponse().getContentAsString()).get("id").asText()
		);
		assertThat(hospitalStaffRepository.findById(blankDocId).orElseThrow().getSpecialization())
			.isNull();

		// Non-doctor with blank specialization -> allowed and stored as null.
		MvcResult blankNurseResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9111111004",
					  "fullName": "Nurse Rekha",
					  "role": "NURSE",
					  "specialization": "  "
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("NURSE"))
			.andExpect(jsonPath("$.specialization").value(nullValue()))
			.andReturn();
		UUID blankNurseId = UUID.fromString(
			objectMapper.readTree(blankNurseResult.getResponse().getContentAsString()).get("id").asText()
		);
		assertThat(hospitalStaffRepository.findById(blankNurseId).orElseThrow().getSpecialization())
			.isNull();

		// Staff list returns specialization (and null when unset).
		mockMvc.perform(get("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(5)))
			.andExpect(jsonPath("$[0].specialization").value(nullValue()))
			.andExpect(jsonPath("$[1].fullName").value("Dr. Kavya Nair"))
			.andExpect(jsonPath("$[1].specialization").value("Cardiology"))
			.andExpect(jsonPath("$[2].fullName").value("Dr. Arjun Rao"))
			.andExpect(jsonPath("$[2].specialization").value(nullValue()))
			.andExpect(jsonPath("$[3].fullName").value("Dr. Priya Sen"))
			.andExpect(jsonPath("$[3].specialization").value(nullValue()))
			.andExpect(jsonPath("$[4].fullName").value("Nurse Rekha"))
			.andExpect(jsonPath("$[4].specialization").value(nullValue()));

		// Logs never contain staff or doctor names or raw mobiles.
		assertThat(output.getAll())
			.doesNotContain("Dr. Kavya Nair", "Dr. Arjun Rao", "Dr. Priya Sen", "Nurse Rekha", "Admin Spec")
			.doesNotContain("9111111001", "9111111002", "9111111003", "9111111004");
	}

	@Test
	void nonDoctorWithSpecializationAndOver100CharsReturn400WithoutWeakening404Rules(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account doctorA = createAccount("9876543212");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE_ONE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String doctorAJwt = issueAccessToken(doctorA);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerHospital(adminAJwt, "Hospital A", "REG-A1", "Delhi", "Admin A");
		UUID hospitalBId = registerHospital(adminBJwt, "Hospital B", "REG-B1", "Noida", "Admin B");
		approveHospital(superAdminJwt, hospitalAId);
		approveHospital(superAdminJwt, hospitalBId);

		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "fullName": "Dr. Active Member",
					  "role": "DOCTOR"
					}
					""".formatted(doctorA.getMobile())))
			.andExpect(status().isCreated());

		// Every non-DOCTOR role with non-blank specialization gets 400 and creates no account or staff row.
		for (HospitalRole nonDoctorRole : List.of(
			HospitalRole.NURSE,
			HospitalRole.FRONT_DESK,
			HospitalRole.LAB_TECH,
			HospitalRole.HOSPITAL_ADMIN
		)) {
			String unusedMobile = "922222200" + nonDoctorRole.ordinal();
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "mobile": "%s",
						  "fullName": "Non Doctor Staff",
						  "role": "%s",
						  "specialization": "Cardiology"
						}
						""".formatted(unusedMobile, nonDoctorRole.name())))
				.andExpect(status().isBadRequest());
			assertThat(accountRepository.findByMobile(unusedMobile)).isEmpty();
		}

		// Over 100 characters gets 400 (non-blank and blank > 100).
		String over100 = "x".repeat(101);
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9222222010",
					  "fullName": "Dr. Too Long Spec",
					  "role": "DOCTOR",
					  "specialization": "%s"
					}
					""".formatted(over100)))
			.andExpect(status().isBadRequest());
		assertThat(accountRepository.findByMobile("9222222010")).isEmpty();

		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9222222011",
					  "fullName": "Dr. Too Long Blank",
					  "role": "DOCTOR",
					  "specialization": "%s"
					}
					""".formatted(" ".repeat(101))))
			.andExpect(status().isBadRequest());

		// Existing 404 isolation and 403 admin rules take precedence over payload checks.
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9222222012",
					  "fullName": "Stranger Staff",
					  "role": "NURSE",
					  "specialization": "Cardiology"
					}
					"""))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "9222222013",
					  "fullName": "Non Admin Attempt",
					  "role": "NURSE",
					  "specialization": "Cardiology"
					}
					"""))
			.andExpect(status().isForbidden());

		assertThat(output.getAll())
			.doesNotContain("Non Doctor Staff", "Dr. Too Long Spec", "Dr. Too Long Blank", "Stranger Staff", "Non Admin Attempt", "Dr. Active Member");
	}

	private UUID registerHospital(
		String jwt,
		String name,
		String registrationNumber,
		String city,
		String adminName
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new RegisterHospitalRequest(name, registrationNumber, city, adminName)
				)))
			.andExpect(status().isCreated())
			.andReturn();
		JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
		return UUID.fromString(json.get("id").asText());
	}

	private void approveHospital(String superAdminJwt, UUID hospitalId) throws Exception {
		mockMvc.perform(post("/api/admin/hospitals/" + hospitalId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));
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
