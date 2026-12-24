package com.medivault.backend.profile;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.access.AccessRole;
import com.medivault.backend.access.AccessStatus;
import com.medivault.backend.access.ProfileAccess;
import com.medivault.backend.access.ProfileAccessRepository;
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
		jdbcTemplate.execute("DELETE FROM refresh_tokens");
		jdbcTemplate.execute("DELETE FROM otp_requests");
		jdbcTemplate.execute("DELETE FROM profile_access");
		jdbcTemplate.execute("DELETE FROM profiles");
		jdbcTemplate.execute("DELETE FROM accounts");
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

		mockMvc.perform(post("/api/profiles/" + someId + "/claim")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1990-01-01\"}"))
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
			.andExpect(jsonPath("$[0].id").value(claimableForA.getId().toString()))
			.andExpect(jsonPath("$[0].maskedName").value("A*******"))
			.andReturn();

		String responseBody = result.getResponse().getContentAsString();
		JsonNode items = objectMapper.readTree(responseBody);
		assertThat(items).hasSize(1);
		assertThat(items.get(0).size()).isEqualTo(2);
		assertThat(responseBody)
			.doesNotContain("Asha", "Rao", "1985-08-20", "Vikram", "Meera", "MV-CLM00001", accountA.getMobile());
	}

	@Test
	void claimWithRightDobWorksInSingleTransaction() throws Exception {
		Account accountA = createAccount("9876543210");
		String jwtA = issueAccessToken(accountA);

		Profile unclaimed = insertProfile(
			"MV-CLM10001",
			"Asha Rao",
			LocalDate.of(1985, 8, 20),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);

		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1985-08-20\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(unclaimed.getId().toString()))
			.andExpect(jsonPath("$.mvId").value("MV-CLM10001"))
			.andExpect(jsonPath("$.fullName").value("Asha Rao"))
			.andExpect(jsonPath("$.dob").value("1985-08-20"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"));

		Profile claimed = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(claimed.getStatus()).isEqualTo(ProfileStatus.ACTIVE);

		List<ProfileAccess> grants = profileAccessRepository.findByProfile_IdAndStatus(unclaimed.getId(), AccessStatus.ACTIVE);
		assertThat(grants).hasSize(1);
		assertThat(grants.get(0).getAccount().getId()).isEqualTo(accountA.getId());
		assertThat(grants.get(0).getRole()).isEqualTo(AccessRole.OWNER);
		assertThat(grants.get(0).isCanGenerateQr()).isTrue();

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
	}

	@Test
	void wrongDobFailsAndAfterFiveWrongTriesRightDobAlsoFails() throws Exception {
		Account accountA = createAccount("9876543210");
		String jwtA = issueAccessToken(accountA);

		Profile unclaimed = insertProfile(
			"MV-CLM20001",
			"Priya Sharma",
			LocalDate.of(1990, 5, 10),
			Gender.FEMALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);

		for (int i = 0; i < 5; i++) {
			mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"dob\":\"1990-05-11\"}"))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("Profile not found"));
		}

		Profile locked = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(locked.getClaimAttempts()).isEqualTo(5);
		assertThat(locked.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);

		// Sixth attempt with the right DOB is still rejected with 404.
		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1990-05-10\"}"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"));

		Profile stillLocked = profileRepository.findById(unclaimed.getId()).orElseThrow();
		assertThat(stillLocked.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);
		assertThat(stillLocked.getClaimAttempts()).isEqualTo(5);
		assertThat(profileAccessRepository.findByProfile_IdAndStatus(unclaimed.getId(), AccessStatus.ACTIVE)).isEmpty();
	}

	@Test
	void alreadyClaimedOrWrongMobileProfileCannotBeClaimed() throws Exception {
		Account accountA = createAccount("9876543210");
		Account accountB = createAccount("9876543211");
		String jwtA = issueAccessToken(accountA);
		String jwtB = issueAccessToken(accountB);

		Profile unclaimed = insertProfile(
			"MV-CLM30001",
			"Suresh Verma",
			LocalDate.of(1988, 2, 14),
			Gender.MALE,
			accountA.getMobile(),
			ProfileStatus.UNCLAIMED
		);

		// Wrong account cannot claim and does not burn the owner's claim attempts.
		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1988-02-14\"}"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"));

		assertThat(profileRepository.findById(unclaimed.getId()).orElseThrow().getClaimAttempts()).isZero();

		// Legitimate owner claims it.
		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtA)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1988-02-14\"}"))
			.andExpect(status().isOk());

		// Another account cannot claim an already-claimed profile, even with the right DOB.
		mockMvc.perform(post("/api/profiles/" + unclaimed.getId() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1988-02-14\"}"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"));

		// Unknown profile ID returns the same generic 404.
		mockMvc.perform(post("/api/profiles/" + UUID.randomUUID() + "/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwtB)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"dob\":\"1988-02-14\"}"))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Profile not found"));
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
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName(fullName);
		profile.setDob(dob);
		profile.setGender(gender);
		profile.setContactMobile(contactMobile);
		profile.setStatus(status);
		profile.setClaimAttempts(0);
		return profileRepository.saveAndFlush(profile);
	}

}
