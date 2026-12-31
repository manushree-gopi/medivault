package com.medivault.backend.profile;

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
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.TimeZone;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers tests for the Profiles API, Aadhaar privacy, access scoping, and claiming.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ProfileControllerIntegrationTest {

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
	private ProfileRepository profileRepository;

	@Autowired
	private ProfileAccessRepository profileAccessRepository;

	@Autowired
	private AuditLogRepository auditLogRepository;

	@Autowired
	private AadhaarHmacService aadhaarHmacService;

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
	}

	@BeforeEach
	void cleanTables() {
		jdbcTemplate.execute(
			"TRUNCATE TABLE prescription_items, visits, refresh_tokens, otp_requests, profile_access, hospital_patient_links, audit_logs, profiles, hospital_staff, hospitals, accounts"
		);
	}

	@Test
	void createProfileWorksAndCallerBecomesOnlyOwner() throws Exception {
		Account caller = createAccount("9876543210");
		String jwt = issueAccessToken(caller);

		MvcResult result = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Aarav Mehta",
					  "dob": "1995-04-12",
					  "gender": "MALE",
					  "relation": "SELF",
					  "contactMobile": "9876543210",
					  "aadhaar": "023456789012"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.mvId").value(matchesPattern("^MV-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.fullName").value("Aarav Mehta"))
			.andExpect(jsonPath("$.dob").value("1995-04-12"))
			.andExpect(jsonPath("$.gender").value("MALE"))
			.andExpect(jsonPath("$.relation").value("SELF"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 9012"))
			.andReturn();

		JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
		UUID profileId = UUID.fromString(json.get("id").asText());
		String mvId = json.get("mvId").asText();
		assertThat(mvId).doesNotContain("Aarav", "Mehta", "1995", "9876543210", "023456789012");

		Profile storedProfile = profileRepository.findById(profileId).orElseThrow();
		assertThat(storedProfile.getStatus()).isEqualTo(ProfileStatus.ACTIVE);
		assertThat(storedProfile.getClaimAttempts()).isZero();
		assertThat(storedProfile.getAadhaarLast4()).isEqualTo("9012");
		assertThat(storedProfile.getAadhaarHash()).isEqualTo(aadhaarHmacService.hash("023456789012"));

		List<ProfileAccess> grants = profileAccessRepository.findByProfile_IdAndStatus(profileId, AccessStatus.ACTIVE);
		assertThat(grants).hasSize(1);
		ProfileAccess ownerGrant = grants.get(0);
		assertThat(ownerGrant.getAccount().getId()).isEqualTo(caller.getId());
		assertThat(ownerGrant.getRole()).isEqualTo(AccessRole.OWNER);
		assertThat(ownerGrant.isCanView()).isTrue();
		assertThat(ownerGrant.isCanDownload()).isTrue();
		assertThat(ownerGrant.isCanGenerateQr()).isTrue();
		assertThat(ownerGrant.getStatus()).isEqualTo(AccessStatus.ACTIVE);

		// Optional fields omitted and today's date as DOB also succeed.
		String today = LocalDate.now().toString();
		MvcResult optionalResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Baby Mehta",
					  "dob": "%s",
					  "gender": "FEMALE"
					}
					""".formatted(today)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.relation").value(nullValue()))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andReturn();

		UUID childProfileId = UUID.fromString(
			objectMapper.readTree(optionalResult.getResponse().getContentAsString()).get("id").asText()
		);
		Profile childProfile = profileRepository.findById(childProfileId).orElseThrow();
		assertThat(childProfile.getContactMobile()).isEqualTo(caller.getMobile());
		assertThat(childProfile.getAadhaarHash()).isNull();
		assertThat(childProfile.getAadhaarLast4()).isNull();
	}

	@Test
	void unauthenticatedRequestsReturn401() throws Exception {
		UUID someId = UUID.randomUUID();

		mockMvc.perform(get("/api/profiles"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/profiles")
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Test User",
					  "dob": "1990-01-01",
					  "gender": "OTHER"
					}
					"""))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/profiles/" + someId))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/profiles/claimable"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/profiles/claim")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mvId\":\"MV-CLM00001\",\"dob\":\"1990-01-01\"}"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void accountBCannotReadOrListAccountAProfileAndGets404() throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);
		String jwtB = issueAccessToken(accountB);

		MvcResult createResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Rohan Iyer",
					  "dob": "1988-03-15",
					  "gender": "MALE"
					}
					"""))
			.andExpect(status().isCreated())
			.andReturn();

		String profileId = objectMapper.readTree(createResult.getResponse().getContentAsString())
			.get("id")
			.asText();

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(profileId))
			.andExpect(jsonPath("$[0].role").value("OWNER"));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(profileId))
			.andExpect(jsonPath("$.role").value("OWNER"));

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
			.andExpect(status().isNotFound());

		// REVOKED access must behave identically to no access (hidden from list, 404 on read).
		Profile profile = profileRepository.findById(UUID.fromString(profileId)).orElseThrow();
		ProfileAccess revoked = new ProfileAccess();
		revoked.setProfile(profile);
		revoked.setAccount(accountB);
		revoked.setRole(AccessRole.VIEWER);
		revoked.setStatus(AccessStatus.REVOKED);
		revoked.setRevokedAt(Instant.now());
		revoked.setGrantedByAccount(accountA);
		profileAccessRepository.saveAndFlush(revoked);

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB))
			.andExpect(status().isNotFound());
	}

	@Test
	void pendingAccessIsExcludedFromProfileListAndReturns404OnDetails() throws Exception {
		Account owner = createAccount("9876543210");
		Account invited = createAccount("9876543211");
		String ownerJwt = issueAccessToken(owner);
		String invitedJwt = issueAccessToken(invited);

		MvcResult createResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Meera Nair",
					  "dob": "1991-06-10",
					  "gender": "FEMALE"
					}
					"""))
			.andExpect(status().isCreated())
			.andReturn();

		UUID profileId = UUID.fromString(
			objectMapper.readTree(createResult.getResponse().getContentAsString()).get("id").asText()
		);
		Profile profile = profileRepository.findById(profileId).orElseThrow();

		ProfileAccess pending = new ProfileAccess();
		pending.setProfile(profile);
		pending.setAccount(invited);
		pending.setRole(AccessRole.FAMILY);
		pending.setCanView(true);
		pending.setStatus(AccessStatus.PENDING);
		pending.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(pending);

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		// Active access (even with canView=false, e.g. QR-only) is visible in profile list and details.
		pending.setStatus(AccessStatus.ACTIVE);
		pending.setCanView(false);
		pending.setCanGenerateQr(true);
		profileAccessRepository.saveAndFlush(pending);

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(profileId.toString()))
			.andExpect(jsonPath("$[0].role").value("FAMILY"));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(profileId.toString()))
			.andExpect(jsonPath("$.role").value("FAMILY"));
	}

	@Test
	void aadhaarMaskedIsReturnedOnlyForOwnerAndGuardianAndNullForFamilyAndViewer() throws Exception {
		Account owner = createAccount("9876543210");
		Account family = createAccount("9876543211");
		Account guardian = createAccount("9876543212");
		Account viewer = createAccount("9876543213");

		String ownerJwt = issueAccessToken(owner);
		String familyJwt = issueAccessToken(family);
		String guardianJwt = issueAccessToken(guardian);
		String viewerJwt = issueAccessToken(viewer);

		MvcResult createResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Deepak Verma",
					  "dob": "1989-09-14",
					  "gender": "MALE",
					  "relation": "SELF",
					  "aadhaar": "023456789012"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 9012"))
			.andReturn();

		JsonNode createdJson = objectMapper.readTree(createResult.getResponse().getContentAsString());
		UUID profileId = UUID.fromString(createdJson.get("id").asText());
		String mvId = createdJson.get("mvId").asText();

		// Share with family and accept invite.
		MvcResult shareResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		String accessId = objectMapper.readTree(shareResult.getResponse().getContentAsString()).get("id").asText();

		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		// Also verify GUARDIAN receives aadhaarMasked and VIEWER receives null.
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		ProfileAccess guardianAccess = new ProfileAccess();
		guardianAccess.setProfile(profile);
		guardianAccess.setAccount(guardian);
		guardianAccess.setRole(AccessRole.GUARDIAN);
		guardianAccess.setStatus(AccessStatus.ACTIVE);
		guardianAccess.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(guardianAccess);

		ProfileAccess viewerAccess = new ProfileAccess();
		viewerAccess.setProfile(profile);
		viewerAccess.setAccount(viewer);
		viewerAccess.setRole(AccessRole.VIEWER);
		viewerAccess.setStatus(AccessStatus.ACTIVE);
		viewerAccess.setGrantedByAccount(owner);
		profileAccessRepository.saveAndFlush(viewerAccess);

		// Accepted FAMILY member gets null aadhaarMasked in both list and details, with all other fields intact.
		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(profileId.toString()))
			.andExpect(jsonPath("$[0].mvId").value(mvId))
			.andExpect(jsonPath("$[0].fullName").value("Deepak Verma"))
			.andExpect(jsonPath("$[0].dob").value("1989-09-14"))
			.andExpect(jsonPath("$[0].gender").value("MALE"))
			.andExpect(jsonPath("$[0].relation").value("SELF"))
			.andExpect(jsonPath("$[0].status").value("ACTIVE"))
			.andExpect(jsonPath("$[0].role").value("FAMILY"))
			.andExpect(jsonPath("$[0].aadhaarMasked").value(nullValue()));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(profileId.toString()))
			.andExpect(jsonPath("$.mvId").value(mvId))
			.andExpect(jsonPath("$.fullName").value("Deepak Verma"))
			.andExpect(jsonPath("$.dob").value("1989-09-14"))
			.andExpect(jsonPath("$.gender").value("MALE"))
			.andExpect(jsonPath("$.relation").value("SELF"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("FAMILY"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()));

		// OWNER still gets the masked Aadhaar in both endpoints.
		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].role").value("OWNER"))
			.andExpect(jsonPath("$[0].aadhaarMasked").value("XXXX XXXX 9012"));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 9012"));

		// GUARDIAN gets the masked Aadhaar in both endpoints; VIEWER gets null in both.
		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].role").value("GUARDIAN"))
			.andExpect(jsonPath("$[0].aadhaarMasked").value("XXXX XXXX 9012"));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("GUARDIAN"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 9012"));

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$[0].role").value("VIEWER"))
			.andExpect(jsonPath("$[0].aadhaarMasked").value(nullValue()));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + viewerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("VIEWER"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()));
	}

	@Test
	void duplicateAadhaarReturns409WithoutLeakingOwner() throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);
		String jwtB = issueAccessToken(accountB);

		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Neha Kapoor",
					  "dob": "1992-07-21",
					  "gender": "FEMALE",
					  "aadhaar": "055566667777"
					}
					"""))
			.andExpect(status().isCreated());

		MvcResult conflictResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Someone Else",
					  "dob": "1990-01-01",
					  "gender": "FEMALE",
					  "aadhaar": "055566667777"
					}
					"""))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("A profile with these details already exists"))
			.andReturn();

		assertThat(conflictResult.getResponse().getContentAsString())
			.doesNotContain("Neha", "Kapoor", accountA.getId().toString(), "055566667777");
	}

	@Test
	void fullAadhaarNeverAppearsInResponseDatabaseOrLogs(CapturedOutput output) throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);
		String jwtB = issueAccessToken(accountB);
		String demoAadhaar = "088899990000";
		String badAadhaar = "11112222333";

		MvcResult createResult = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Kavya Nair",
					  "dob": "1994-11-05",
					  "gender": "FEMALE",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 0000"))
			.andReturn();

		String createBody = createResult.getResponse().getContentAsString();
		assertThat(createBody).doesNotContain(demoAadhaar);
		String profileId = objectMapper.readTree(createBody).get("id").asText();

		MvcResult getResult = mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(getResult.getResponse().getContentAsString()).doesNotContain(demoAadhaar);

		MvcResult listResult = mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(listResult.getResponse().getContentAsString()).doesNotContain(demoAadhaar);

		// Also verify duplicate 409 and validation 400 paths do not leak full Aadhaar numbers.
		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Other User",
					  "dob": "1991-02-02",
					  "gender": "OTHER",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isConflict());

		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Bad Aadhaar",
					  "dob": "1991-02-02",
					  "gender": "OTHER",
					  "aadhaar": "%s"
					}
					""".formatted(badAadhaar)))
			.andExpect(status().isBadRequest());

		Map<String, Object> row = jdbcTemplate.queryForMap(
			"SELECT * FROM profiles WHERE id = ?",
			UUID.fromString(profileId)
		);
		assertThat(row.get("aadhaar_last4")).isEqualTo("0000");
		assertThat(row.get("aadhaar_hash")).isEqualTo(aadhaarHmacService.hash(demoAadhaar));
		for (Object columnValue : row.values()) {
			if (columnValue != null) {
				assertThat(columnValue.toString()).doesNotContain(demoAadhaar);
			}
		}

		assertThat(output.getAll())
			.doesNotContain(demoAadhaar)
			.doesNotContain(badAadhaar);
	}

	@Test
	void invalidAadhaarLengthAndFutureDobAreRejected() throws Exception {
		Account caller = createAccount("9876543210");
		String jwt = issueAccessToken(caller);

		for (String badAadhaar : new String[]{"12345678901", "1234567890123", "12345678901a", ""}) {
			mockMvc.perform(post("/api/profiles")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "fullName": "Test Person",
						  "dob": "1990-01-01",
						  "gender": "MALE",
						  "aadhaar": "%s"
						}
						""".formatted(badAadhaar)))
				.andExpect(status().isBadRequest());
		}

		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Non Demo Aadhaar",
					  "dob": "1990-01-01",
					  "gender": "MALE",
					  "aadhaar": "123456789012"
					}
					"""))
			.andExpect(status().isBadRequest())
			.andExpect(jsonPath("$.error").value("Use a demo Aadhaar number that starts with 0"));

		String tomorrow = LocalDate.now().plusDays(1).toString();
		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Future Person",
					  "dob": "%s",
					  "gender": "FEMALE"
					}
					""".formatted(tomorrow)))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "Bad Mobile",
					  "dob": "1990-01-01",
					  "gender": "OTHER",
					  "contactMobile": "12345"
					}
					"""))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "   ",
					  "dob": "1990-01-01",
					  "gender": "MALE"
					}
					"""))
			.andExpect(status().isBadRequest());

		assertThat(profileRepository.count()).isZero();
	}

	@Test
	void claimableShowsOnlyMaskedNamesAndOnlyForMatchingMobile() throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);

		Profile claimableForA = insertProfile(
			"MV-CLM00001",
			"Asha Rao",
			LocalDate.of(1985, 8, 20),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);
		insertProfile(
			"MV-CLM00002",
			"Vikram Sen",
			LocalDate.of(1991, 3, 15),
			Gender.MALE,
			accountB.getMobile(),
			ProfileStatus.UNCLAIMED
		);
		insertProfile(
			"MV-ACT00003",
			"Meera Nair",
			LocalDate.of(1978, 11, 2),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.ACTIVE
		);

		MvcResult result = mockMvc.perform(get("/api/profiles/claimable")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].maskedName").value("A*******"))
			.andExpect(jsonPath("$[0].id").doesNotExist())
			.andReturn();

		String responseBody = result.getResponse().getContentAsString();
		JsonNode items = objectMapper.readTree(responseBody);
		assertThat(items).hasSize(1);
		assertThat(items.get(0).size()).isEqualTo(1);
		assertThat(responseBody)
			.doesNotContain(
				claimableForA.getId().toString(),
				"Asha",
				"Rao",
				"1985-08-20",
				"Vikram",
				"Meera",
				"MV-CLM00001",
				accountA.getMobile()
			);
	}

	@Test
	void claimWithRightMvIdMobileDobAndAadhaarSucceedsAndWritesAuditRow(CapturedOutput output) throws Exception {
		Account accountA = createAccount("9876543210");
		String jwtA = issueAccessToken(accountA);
		String demoAadhaar = "012345678901";

		Profile unclaimed = insertProfile(
			"MV-CLM10001",
			"Asha Rao",
			LocalDate.of(1985, 8, 20),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED,
			demoAadhaar
		);
		unclaimed.setClaimAttempts(2);
		profileRepository.saveAndFlush(unclaimed);

		// Old /{id}/claim endpoint is removed.
		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1985-08-20\"}"))
			.andExpect(status().isNotFound());

		MvcResult claimResult = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM10001",
					  "dob": "1985-08-20",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(unclaimed.getId().toString()))
			.andExpect(jsonPath("$.mvId").value("MV-CLM10001"))
			.andExpect(jsonPath("$.fullName").value("Asha Rao"))
			.andExpect(jsonPath("$.dob").value("1985-08-20"))
			.andExpect(jsonPath("$.gender").value("FEMALE"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value("XXXX XXXX 8901"))
			.andReturn();

		String claimBody = claimResult.getResponse().getContentAsString();
		assertThat(claimBody).doesNotContain(demoAadhaar);

		MvcResult getResult = mockMvc.perform(get("/api/profiles/" + unclaimed.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andReturn();
		assertThat(objectMapper.readTree(claimBody))
			.isEqualTo(objectMapper.readTree(getResult.getResponse().getContentAsString()));

		Profile claimed = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(claimed.getStatus()).isEqualTo(ProfileStatus.ACTIVE);
		assertThat(claimed.getClaimAttempts()).isZero();

		List<ProfileAccess> grants = profileAccessRepository.findByProfile_IdAndStatus(unclaimed.getId(), AccessStatus.ACTIVE);
		assertThat(grants).hasSize(1);
		assertThat(grants.get(0).getAccount().getId()).isEqualTo(accountA.getId());
		assertThat(grants.get(0).getRole()).isEqualTo(AccessRole.OWNER);
		assertThat(grants.get(0).isCanGenerateQr()).isTrue();

		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(unclaimed.getId());
		assertThat(audits).hasSize(1);
		AuditLog audit = audits.get(0);
		assertThat(audit.getAction()).isEqualTo(AuditService.PROFILE_CLAIMED);
		assertThat(audit.getActorAccount().getId()).isEqualTo(accountA.getId());
		assertThat(audit.getHospitalId()).isNull();
		assertThat(audit.getProfileId()).isEqualTo(unclaimed.getId());

		Map<String, Object> auditRow = jdbcTemplate.queryForMap(
			"SELECT * FROM audit_logs WHERE id = ?",
			audit.getId()
		);
		for (Object value : auditRow.values()) {
			if (value != null) {
				assertThat(value.toString())
					.doesNotContain("Asha", "Rao", "1985-08-20", accountA.getMobile(), demoAadhaar, "MV-CLM10001");
			}
		}

		mockMvc.perform(get("/api/profiles/claimable")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(unclaimed.getId().toString()))
			.andExpect(jsonPath("$[0].role").value("OWNER"));

		String logs = output.getAll();
		assertThat(logs).doesNotContain(demoAadhaar);
		assertThat(logs.lines().filter(line -> line.contains("MV-CLM10001") && line.contains(accountA.getMobile()))).isEmpty();
	}

	@Test
	void claimWithoutRecordedAadhaarWorksWithDobOnlyAndIgnoresSentAadhaar() throws Exception {
		Account accountA = createAccount("9876543210");
		String jwtA = issueAccessToken(accountA);

		Profile noAadhaarProfile = insertProfile(
			"MV-CLM10002",
			"Kiran Das",
			LocalDate.of(1992, 4, 15),
			Gender.MALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM10002",
					  "dob": "1992-04-15"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(noAadhaarProfile.getId().toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()));

		assertThat(auditLogRepository.findByProfileIdOrderByCreatedAtAsc(noAadhaarProfile.getId()))
			.extracting(AuditLog::getAction)
			.containsExactly(AuditService.PROFILE_CLAIMED);

		// Any Aadhaar sent for a profile without recorded Aadhaar is ignored.
		Profile secondNoAadhaar = insertProfile(
			"MV-CLM10003",
			"Neha Sen",
			LocalDate.of(1993, 6, 18),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM10003",
					  "dob": "1993-06-18",
					  "aadhaar": "099988887777"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(secondNoAadhaar.getId().toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()));
	}

	@Test
	void wrongDobOrWrongAadhaarIncreasesAttemptsAndLocksAfterFiveTries(CapturedOutput output) throws Exception {
		Account accountA = createAccount("9876543210");
		String jwtA = issueAccessToken(accountA);
		String recordedAadhaar = "022233334444";
		String wrongAadhaar = "099988887777";

		Profile unclaimed = insertProfile(
			"MV-CLM20001",
			"Priya Sharma",
			LocalDate.of(1990, 5, 10),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED,
			recordedAadhaar
		);

		// 1: wrong DOB with right Aadhaar increments attempts to 1.
		MvcResult wrongDob = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM20001",
					  "dob": "1990-05-11",
					  "aadhaar": "%s"
					}
					""".formatted(recordedAadhaar)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"))
			.andReturn();
		assertThat(wrongDob.getResponse().getContentAsString()).isEqualTo("{\"error\":\"Profile not found\"}");
		assertThat(profileRepository.findById(unclaimed.getId()).orElseThrow().getClaimAttempts()).isEqualTo(1);

		// 2: right DOB with wrong Aadhaar increments attempts to 2.
		MvcResult wrongAadhaarResult = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM20001",
					  "dob": "1990-05-10",
					  "aadhaar": "%s"
					}
					""".formatted(wrongAadhaar)))
			.andExpect(status().isNotFound())
			.andReturn();
		assertThat(wrongAadhaarResult.getResponse().getContentAsString())
			.isEqualTo(wrongDob.getResponse().getContentAsString());
		assertThat(profileRepository.findById(unclaimed.getId()).orElseThrow().getClaimAttempts()).isEqualTo(2);

		// 3: right DOB with omitted Aadhaar when profile has aadhaar_hash increments attempts to 3.
		MvcResult missingAadhaarResult = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM20001",
					  "dob": "1990-05-10"
					}
					"""))
			.andExpect(status().isNotFound())
			.andReturn();
		assertThat(missingAadhaarResult.getResponse().getContentAsString())
			.isEqualTo(wrongDob.getResponse().getContentAsString());
		assertThat(profileRepository.findById(unclaimed.getId()).orElseThrow().getClaimAttempts()).isEqualTo(3);

		// 4 & 5: two more wrong attempts lock the profile at 5.
		for (int i = 0; i < 2; i++) {
			mockMvc.perform(post("/api/profiles/claim")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "mvId": "MV-CLM20001",
						  "dob": "1990-05-10",
						  "aadhaar": "123456789012"
						}
						"""))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("Profile not found"));
		}

		Profile locked = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(locked.getClaimAttempts()).isEqualTo(5);
		assertThat(locked.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);

		// 6th attempt with the right details still fails with identical 404.
		MvcResult lockedResult = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM20001",
					  "dob": "1990-05-10",
					  "aadhaar": "%s"
					}
					""".formatted(recordedAadhaar)))
			.andExpect(status().isNotFound())
			.andReturn();
		assertThat(lockedResult.getResponse().getContentAsString())
			.isEqualTo(wrongDob.getResponse().getContentAsString());

		Profile stillLocked = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(stillLocked.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);
		assertThat(stillLocked.getClaimAttempts()).isEqualTo(5);
		assertThat(profileAccessRepository.findByProfile_IdAndStatus(unclaimed.getId(), AccessStatus.ACTIVE)).isEmpty();
		assertThat(auditLogRepository.findByProfileIdOrderByCreatedAtAsc(unclaimed.getId())).isEmpty();
		assertThat(output.getAll())
			.doesNotContain(recordedAadhaar)
			.doesNotContain(wrongAadhaar);
	}

	@Test
	void wrongMobileUnknownMvIdAndActiveProfileReturnIdentical404WithoutCountingAttempts() throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);
		String jwtB = issueAccessToken(accountB);
		String demoAadhaar = "044455556666";

		Profile unclaimed = insertProfile(
			"MV-CLM30001",
			"Suresh Verma",
			LocalDate.of(1988, 2, 14),
			Gender.MALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED,
			demoAadhaar
		);

		// Unknown MV-ID returns 404.
		MvcResult unknownMvIdResult = mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-UNKNOWN1",
					  "dob": "1988-02-14",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"))
			.andReturn();
		String expectedFailureBody = unknownMvIdResult.getResponse().getContentAsString();
		assertThat(expectedFailureBody).isEqualTo("{\"error\":\"Profile not found\"}");

		// Different mobile tries 10 times with exact MV-ID, DOB, and Aadhaar: all return identical 404 and 0 attempts counted.
		for (int i = 0; i < 10; i++) {
			MvcResult wrongMobileResult = mockMvc.perform(post("/api/profiles/claim")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "mvId": "MV-CLM30001",
						  "dob": "1988-02-14",
						  "aadhaar": "%s"
						}
						""".formatted(demoAadhaar)))
				.andExpect(status().isNotFound())
				.andReturn();
			assertThat(wrongMobileResult.getResponse().getContentAsString()).isEqualTo(expectedFailureBody);
		}

		assertThat(profileRepository.findById(unclaimed.getId()).orElseThrow().getClaimAttempts()).isZero();

		// Legitimate owner can still claim it cleanly.
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLM30001",
					  "dob": "1988-02-14",
					  "aadhaar": "%s"
					}
					""".formatted(demoAadhaar)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"));

		// Already ACTIVE profile cannot be claimed again by another account OR the owner.
		for (String jwt : new String[]{jwtB, jwtA}) {
			MvcResult activeResult = mockMvc.perform(post("/api/profiles/claim")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "mvId": "MV-CLM30001",
						  "dob": "1988-02-14",
						  "aadhaar": "%s"
						}
						""".formatted(demoAadhaar)))
				.andExpect(status().isNotFound())
				.andReturn();
			assertThat(activeResult.getResponse().getContentAsString()).isEqualTo(expectedFailureBody);
		}

		List<ProfileAccess> grants = profileAccessRepository.findByProfile_IdAndStatus(unclaimed.getId(), AccessStatus.ACTIVE);
		assertThat(grants).hasSize(1);
		assertThat(grants.get(0).getAccount().getId()).isEqualTo(accountA.getId());
		assertThat(auditLogRepository.findByProfileIdOrderByCreatedAtAsc(unclaimed.getId())).hasSize(1);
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

	private Profile insertProfile(
		String mvId,
		String fullName,
		LocalDate dob,
		Gender gender,
		String contactMobile,
		ProfileStatus status
	) {
		return insertProfile(mvId, fullName, dob, gender, contactMobile, status, null);
	}

	private Profile insertProfile(
		String mvId,
		String fullName,
		LocalDate dob,
		Gender gender,
		String contactMobile,
		ProfileStatus status,
		String demoAadhaar
	) {
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName(fullName);
		profile.setDob(dob);
		profile.setGender(gender);
		profile.setContactMobile(contactMobile);
		profile.setStatus(status);
		if (demoAadhaar != null) {
			profile.setAadhaarLast4(demoAadhaar.substring(8));
			profile.setAadhaarHash(aadhaarHmacService.hash(demoAadhaar));
		}
		profile.setClaimAttempts(0);
		return profileRepository.saveAndFlush(profile);
	}

}
