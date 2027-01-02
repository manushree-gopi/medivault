package com.medivault.backend.hospital;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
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
import com.medivault.backend.security.AttemptLockout;
import com.medivault.backend.security.AttemptLockoutRepository;
import com.medivault.backend.security.AttemptLockoutService;
import com.medivault.backend.security.MutableClockTestConfig;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.annotation.Import;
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
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.hasSize;
import static org.hamcrest.Matchers.matchesPattern;
import static org.hamcrest.Matchers.nullValue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers tests for linking existing profiles without Aadhaar
 * by MV-ID, DOB, and gender, including AttemptLockoutService timing, isolation, and privacy.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@Import(MutableClockTestConfig.class)
@ExtendWith(OutputCaptureExtension.class)
class HospitalPatientLinkByMvIdIntegrationTest {

	private static final String SUPER_ADMIN_MOBILE = "9999999991";
	private static final Instant BASE_TIME = Instant.parse("2027-01-01T10:00:00Z");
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
	private HospitalPatientLinkRepository hospitalPatientLinkRepository;

	@Autowired
	private AuditLogRepository auditLogRepository;

	@Autowired
	private AttemptLockoutRepository attemptLockoutRepository;

	@Autowired
	private AttemptLockoutService attemptLockoutService;

	@Autowired
	private AadhaarHmacService aadhaarHmacService;

	@Autowired
	private MutableClockTestConfig.MutableClock mutableClock;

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
		registry.add("SUPER_ADMIN_MOBILES", () -> SUPER_ADMIN_MOBILE);
	}

	@BeforeEach
	void resetState() {
		mutableClock.setInstant(BASE_TIME);
		jdbcTemplate.execute(
			"TRUNCATE TABLE attempt_lockouts, prescription_items, visits, refresh_tokens, otp_requests, profile_access, hospital_patient_links, audit_logs, profiles, hospital_staff, hospitals, accounts"
		);
	}

	@Test
	void linksNoAadhaarProfilesForUnclaimedAndActiveAndNormalizesMvIdWithoutLeaking(CapturedOutput output) throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account frontDeskB = createAccount("9876543212");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String frontDeskBJwt = issueAccessToken(frontDeskB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-MV-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-MV-B");
		HospitalStaff frontDeskBStaff = addStaff(adminBJwt, hospitalBId, frontDeskB.getMobile(), "Desk B", HospitalRole.FRONT_DESK);

		Profile unclaimedProfile = insertNoAadhaarProfile(
			"MV-NOAAD01",
			"Meena Stored",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"9111111111",
			ProfileStatus.UNCLAIMED,
			hospitalAId
		);
		Profile activeProfile = insertNoAadhaarProfile(
			"MV-NOAAD02",
			"Suresh Stored",
			LocalDate.of(1984, 11, 20),
			Gender.MALE,
			"9222222222",
			ProfileStatus.ACTIVE,
			null
		);

		// FRONT_DESK links UNCLAIMED no-Aadhaar profile using lowercase MV-ID with spaces (scenario a, m, j).
		String deskNameOne = "Meena Desk B";
		MvcResult resultOne = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "  mv-noaad01  ",
					  "dob": "1990-04-15",
					  "gender": "FEMALE",
					  "deskName": "  %s  "
					}
					""".formatted(deskNameOne)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.dob").value(nullValue()))
			.andExpect(jsonPath("$.gender").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.deskName").value(deskNameOne))
			.andExpect(jsonPath("$.hospitalPatientId").value(matchesPattern("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(false))
			.andExpect(jsonPath("$.message").value(nullValue()))
			.andReturn();

		String bodyOne = resultOne.getResponse().getContentAsString();
		String hpIdOne = objectMapper.readTree(bodyOne).get("hospitalPatientId").asText();
		assertThat(bodyOne).doesNotContain(
			unclaimedProfile.getId().toString(), "MV-NOAAD01", "mv-noaad01", "Meena Stored", "9111111111", "1990-04-15", "FEMALE", "UNCLAIMED"
		);

		Profile unclaimedAfter = profileRepository.findById(unclaimedProfile.getId()).orElseThrow();
		assertThat(unclaimedAfter.getFullName()).isEqualTo("Meena Stored");
		assertThat(unclaimedAfter.getContactMobile()).isEqualTo("9111111111");
		assertThat(unclaimedAfter.getStatus()).isEqualTo(ProfileStatus.UNCLAIMED);

		HospitalPatientLink linkOne = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalBId, unclaimedProfile.getId(), HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow();
		assertThat(linkOne.getConfirmedAt()).isNull();
		assertThat(linkOne.getDeskName()).isEqualTo(deskNameOne);
		assertThat(linkOne.getHospitalPatientId()).isEqualTo(hpIdOne);
		assertThat(linkOne.getLinkedByStaff().getId()).isEqualTo(frontDeskBStaff.getId());

		// HOSPITAL_ADMIN links ACTIVE no-Aadhaar profile.
		String deskNameTwo = "Suresh Desk B";
		MvcResult resultTwo = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-NOAAD02",
					  "dob": "1984-11-20",
					  "gender": "MALE",
					  "deskName": "%s"
					}
					""".formatted(deskNameTwo)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.deskName").value(deskNameTwo))
			.andExpect(jsonPath("$.hospitalPatientId").value(matchesPattern("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$")))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(false))
			.andReturn();
		String hpIdTwo = objectMapper.readTree(resultTwo.getResponse().getContentAsString()).get("hospitalPatientId").asText();

		Profile activeAfter = profileRepository.findById(activeProfile.getId()).orElseThrow();
		assertThat(activeAfter.getFullName()).isEqualTo("Suresh Stored");
		assertThat(activeAfter.getContactMobile()).isEqualTo("9222222222");
		assertThat(activeAfter.getStatus()).isEqualTo(ProfileStatus.ACTIVE);

		// Audit rows record HOSPITAL_PATIENT_LINKED with IDs only.
		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(unclaimedProfile.getId());
		assertThat(audits).hasSize(1);
		AuditLog audit = audits.get(0);
		assertThat(audit.getAction()).isEqualTo(AuditService.HOSPITAL_PATIENT_LINKED);
		assertThat(audit.getActorAccount().getId()).isEqualTo(frontDeskB.getId());
		assertThat(audit.getHospitalId()).isEqualTo(hospitalBId);
		assertThat(audit.getProfileId()).isEqualTo(unclaimedProfile.getId());

		Map<String, Object> auditRow = jdbcTemplate.queryForMap("SELECT * FROM audit_logs WHERE id = ?", audit.getId());
		for (Object value : auditRow.values()) {
			if (value != null) {
				assertThat(value.toString()).doesNotContain(
					"MV-NOAAD01", "Meena Stored", deskNameOne, "9111111111", "1990-04-15", hpIdOne
				);
			}
		}

		assertThat(attemptLockoutRepository.count()).isZero();
		assertThat(output.getAll()).doesNotContain(
			"MV-NOAAD01", "mv-noaad01", "MV-NOAAD02",
			"Meena Stored", "Suresh Stored", deskNameOne, deskNameTwo,
			"9111111111", "9222222222", "1990-04-15", "1984-11-20",
			hpIdOne, hpIdTwo
		);
	}

	@Test
	void failureCasesReturnByteIdentical409AndCountWhileBlankOrFutureDobReturn400Uncounted(CapturedOutput output) throws Exception {
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-FAIL-B");

		Profile noAadhaar = insertNoAadhaarProfile(
			"MV-NOAAD10",
			"Anita Rao",
			LocalDate.of(1992, 6, 10),
			Gender.FEMALE,
			"9111222333",
			ProfileStatus.UNCLAIMED,
			null
		);
		String demoAadhaar = "012345678999";
		Profile withAadhaar = insertProfileWithAadhaar(
			"MV-WITHAAD1",
			"Vikram Rao",
			LocalDate.of(1989, 1, 15),
			Gender.MALE,
			"9444555666",
			demoAadhaar
		);

		// 1. Wrong DOB
		String wrongDobBody = postLinkExpectingConflict(adminBJwt, hospitalBId, noAadhaar.getMvId(), "1992-06-11", "FEMALE", "Anita Desk");
		// 2. Wrong gender
		String wrongGenderBody = postLinkExpectingConflict(adminBJwt, hospitalBId, noAadhaar.getMvId(), "1992-06-10", "MALE", "Anita Desk");
		// 3. Unknown MV-ID
		String unknownMvId = "MV-UNKNOWN9";
		String unknownMvIdBody = postLinkExpectingConflict(adminBJwt, hospitalBId, unknownMvId, "1992-06-10", "FEMALE", "Unknown Desk");
		// 4. Profile WITH Aadhaar (even with exact MV-ID, DOB, gender)
		String hasAadhaarBody = postLinkExpectingConflict(adminBJwt, hospitalBId, withAadhaar.getMvId(), "1989-01-15", "MALE", "Vikram Desk");
		// 5. Malformed MV-ID format (scenario m)
		String malformedMvId = "BAD-ID";
		String malformedMvIdBody = postLinkExpectingConflict(adminBJwt, hospitalBId, malformedMvId, "1992-06-10", "FEMALE", "Bad Format Desk");

		String expectedBody = "{\"error\":\"Details don't match, please check\"}";
		assertThat(wrongDobBody).isEqualTo(expectedBody);
		assertThat(wrongGenderBody).isEqualTo(wrongDobBody);
		assertThat(unknownMvIdBody).isEqualTo(wrongDobBody);
		assertThat(hasAadhaarBody).isEqualTo(wrongDobBody);
		assertThat(malformedMvIdBody).isEqualTo(wrongDobBody);

		// Verify all four buckets were counted in attempt_lockouts with 64-char hex keys.
		String noAadhaarKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), noAadhaar.getMvId()
		);
		String unknownKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), unknownMvId
		);
		String withAadhaarKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), withAadhaar.getMvId()
		);
		String malformedKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), malformedMvId
		);

		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, noAadhaarKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(2);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, unknownKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(1);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, withAadhaarKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(1);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, malformedKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(1);

		for (AttemptLockout row : attemptLockoutRepository.findAll()) {
			assertThat(row.getSubjectKey())
				.hasSize(64)
				.matches("^[0-9a-f]{64}$")
				.doesNotContain(noAadhaar.getMvId(), unknownMvId, withAadhaar.getMvId(), malformedMvId, hospitalBId.toString());
		}

		// Blank/missing fields and future DOB return 400 and do NOT count (scenario n).
		String tomorrow = LocalDate.now().plusDays(1).toString();
		List<String> invalidPayloads = List.of(
			"""
				{ "mvId": "   ", "dob": "1992-06-10", "gender": "FEMALE", "deskName": "Anita Desk" }
				""",
			"""
				{ "dob": "1992-06-10", "gender": "FEMALE", "deskName": "Anita Desk" }
				""",
			"""
				{ "mvId": "MV-NOAAD10", "gender": "FEMALE", "deskName": "Anita Desk" }
				""",
			"""
				{ "mvId": "MV-NOAAD10", "dob": "%s", "gender": "FEMALE", "deskName": "Anita Desk" }
				""".formatted(tomorrow),
			"""
				{ "mvId": "MV-NOAAD10", "dob": "1992-06-10", "deskName": "Anita Desk" }
				""",
			"""
				{ "mvId": "MV-NOAAD10", "dob": "1992-06-10", "gender": "FEMALE", "deskName": "  " }
				"""
		);
		for (String badBody : invalidPayloads) {
			mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(badBody))
				.andExpect(status().isBadRequest());
		}

		// Counts in attempt_lockouts remain unchanged after all 400 responses.
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, noAadhaarKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(2);
		assertThat(hospitalPatientLinkRepository.count()).isZero();
		assertThat(auditLogRepository.count()).isZero();

		assertThat(output.getAll()).doesNotContain(
			noAadhaar.getMvId(), withAadhaar.getMvId(), unknownMvId, malformedMvId,
			"Anita Rao", "Vikram Rao", "Anita Desk", "Vikram Desk", "Unknown Desk", "Bad Format Desk",
			"9111222333", "9444555666", "1992-06-10", "1989-01-15", demoAadhaar
		);
	}

	@Test
	void fiveFailuresLockAndSixthCorrectAttemptReturnsByteIdentical409AndChangesNothing() throws Exception {
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-LOCK-B");

		Profile profile = insertNoAadhaarProfile(
			"MV-LOCK001",
			"Kiran Nair",
			LocalDate.of(1991, 3, 12),
			Gender.FEMALE,
			"9111111111",
			ProfileStatus.UNCLAIMED,
			null
		);

		// Mix normalized forms ("mv-lock001", " MV-LOCK001 ") across 5 failures -> same lockout bucket.
		String wrongDobBody = postLinkExpectingConflict(adminBJwt, hospitalBId, "MV-LOCK001", "1991-03-13", "FEMALE", "Kiran Desk");
		postLinkExpectingConflict(adminBJwt, hospitalBId, " mv-lock001 ", "1991-03-12", "MALE", "Kiran Desk");
		postLinkExpectingConflict(adminBJwt, hospitalBId, "MV-LOCK001", "1991-03-14", "FEMALE", "Kiran Desk");
		postLinkExpectingConflict(adminBJwt, hospitalBId, "MV-LOCK001", "1991-03-15", "FEMALE", "Kiran Desk");
		postLinkExpectingConflict(adminBJwt, hospitalBId, "MV-LOCK001", "1991-03-16", "FEMALE", "Kiran Desk");

		String subjectKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), profile.getMvId()
		);
		AttemptLockout lockedRow = attemptLockoutRepository
			.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)
			.orElseThrow();
		assertThat(lockedRow.getFailedCount()).isEqualTo(5);
		assertThat(lockedRow.getLockedUntil()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));

		// 6th attempt with CORRECT details while locked returns byte-identical 409 (scenario c, o).
		mutableClock.advance(Duration.ofMinutes(5));
		String lockedCorrectBody = postLinkExpectingConflict(adminBJwt, hospitalBId, "MV-LOCK001", "1991-03-12", "FEMALE", "Kiran Desk");
		assertThat(lockedCorrectBody).isEqualTo(wrongDobBody);

		AttemptLockout rowAfterSixth = attemptLockoutRepository
			.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)
			.orElseThrow();
		assertThat(rowAfterSixth.getFailedCount()).isEqualTo(5);
		assertThat(rowAfterSixth.getLockedUntil()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));
		assertThat(hospitalPatientLinkRepository.count()).isZero();
		assertThat(auditLogRepository.count()).isZero();
	}

	@Test
	void unlocksAfterFifteenMinutesAndSuccessResetsCounter() throws Exception {
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-EXP-B");

		Profile profile = insertNoAadhaarProfile(
			"MV-EXP0001",
			"Rhea Sen",
			LocalDate.of(1993, 8, 22),
			Gender.FEMALE,
			"9111111111",
			ProfileStatus.UNCLAIMED,
			null
		);

		for (int i = 0; i < 5; i++) {
			postLinkExpectingConflict(adminBJwt, hospitalBId, profile.getMvId(), "1993-08-23", "FEMALE", "Rhea Desk");
		}

		// 14m 59s -> still locked.
		mutableClock.advance(Duration.ofMinutes(15).minusSeconds(1));
		postLinkExpectingConflict(adminBJwt, hospitalBId, profile.getMvId(), "1993-08-22", "FEMALE", "Rhea Desk");
		assertThat(hospitalPatientLinkRepository.count()).isZero();

		// At 15m -> unlocked; 3 failures, then 1 success, then 4 more failures do NOT lock (scenario d).
		mutableClock.advance(Duration.ofSeconds(1));
		for (int i = 0; i < 3; i++) {
			postLinkExpectingConflict(adminBJwt, hospitalBId, profile.getMvId(), "1993-08-23", "FEMALE", "Rhea Desk");
		}

		String subjectKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalBId.toString(), profile.getMvId()
		);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(3);

		// Success clears the lockout row.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-EXP0001",
					  "dob": "1993-08-22",
					  "gender": "FEMALE",
					  "deskName": "Rhea Desk"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("Not linked yet"));

		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey))
			.isEmpty();

		// 4 more failures after success do NOT lock.
		for (int i = 0; i < 4; i++) {
			postLinkExpectingConflict(adminBJwt, hospitalBId, profile.getMvId(), "1993-08-23", "FEMALE", "Rhea Desk");
		}

		AttemptLockout afterFour = attemptLockoutRepository
			.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)
			.orElseThrow();
		assertThat(afterFour.getFailedCount()).isEqualTo(4);
		assertThat(afterFour.getLockedUntil()).isNull();
		assertThat(attemptLockoutService.isLocked(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)).isFalse();

		// Next valid attempt still succeeds (200 Already registered) and resets the row again.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-EXP0001",
					  "dob": "1993-08-22",
					  "gender": "FEMALE",
					  "deskName": "Rhea Desk"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.alreadyRegistered").value(true))
			.andExpect(jsonPath("$.message").value("Already registered"));

		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey))
			.isEmpty();
	}

	@Test
	void alreadyLinkedReturns200AndFirstHospitalReturnsNullHpId() throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-ALR-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-ALR-B");

		Hospital hospitalA = hospitalRepository.findById(hospitalAId).orElseThrow();
		HospitalStaff adminAStaff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalAId, adminA.getId(), HospitalStaffStatus.ACTIVE)
			.orElseThrow();

		Profile profile = insertNoAadhaarProfile(
			"MV-ALR0001",
			"Priya Stored",
			LocalDate.of(1990, 2, 2),
			Gender.FEMALE,
			"9111111111",
			ProfileStatus.UNCLAIMED,
			hospitalAId
		);
		HospitalPatientLink firstHospitalLink = new HospitalPatientLink();
		firstHospitalLink.setHospital(hospitalA);
		firstHospitalLink.setProfile(profile);
		firstHospitalLink.setStatus(HospitalPatientLinkStatus.ACTIVE);
		firstHospitalLink.setLinkedByStaff(adminAStaff);
		firstHospitalLink.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(firstHospitalLink);

		// First hospital already linked -> 200 Already registered with null hospitalPatientId & null deskName, "Linked".
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-ALR0001",
					  "dob": "1990-02-02",
					  "gender": "FEMALE",
					  "deskName": "Attempted New Name"
					}
					"""))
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

		// Hospital B links once -> 201 Created.
		MvcResult createdB = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-ALR0001",
					  "dob": "1990-02-02",
					  "gender": "FEMALE",
					  "deskName": "Priya Desk B"
					}
					"""))
			.andExpect(status().isCreated())
			.andReturn();
		String hpIdB = objectMapper.readTree(createdB.getResponse().getContentAsString()).get("hospitalPatientId").asText();

		long linksBefore = hospitalPatientLinkRepository.count();
		long auditsBefore = auditLogRepository.count();

		// Hospital B links again with different deskName -> 200 Already registered with stored deskName & HP-ID.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-ALR0001",
					  "dob": "1990-02-02",
					  "gender": "FEMALE",
					  "deskName": "Different Desk Name"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(nullValue()))
			.andExpect(jsonPath("$.mvId").value(nullValue()))
			.andExpect(jsonPath("$.fullName").value(nullValue()))
			.andExpect(jsonPath("$.dob").value(nullValue()))
			.andExpect(jsonPath("$.gender").value(nullValue()))
			.andExpect(jsonPath("$.status").value("Not linked yet"))
			.andExpect(jsonPath("$.aadhaarMasked").value(nullValue()))
			.andExpect(jsonPath("$.deskName").value("Priya Desk B"))
			.andExpect(jsonPath("$.hospitalPatientId").value(hpIdB))
			.andExpect(jsonPath("$.linkStatus").value("ACTIVE"))
			.andExpect(jsonPath("$.alreadyRegistered").value(true))
			.andExpect(jsonPath("$.message").value("Already registered"));

		assertThat(hospitalPatientLinkRepository.count()).isEqualTo(linksBefore);
		assertThat(auditLogRepository.count()).isEqualTo(auditsBefore);
	}

	@Test
	void lockoutIsPerHospitalSoFiveFailuresAtHospitalADoNotLockHospitalB() throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-ISO-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-ISO-B");

		Profile profile = insertNoAadhaarProfile(
			"MV-ISO0001",
			"Deepa Rao",
			LocalDate.of(1988, 9, 9),
			Gender.FEMALE,
			"9111111111",
			ProfileStatus.ACTIVE,
			null
		);

		for (int i = 0; i < 5; i++) {
			postLinkExpectingConflict(adminAJwt, hospitalAId, profile.getMvId(), "1988-09-10", "FEMALE", "Deepa Desk A");
		}
		// Hospital A is locked even with correct details.
		postLinkExpectingConflict(adminAJwt, hospitalAId, profile.getMvId(), "1988-09-09", "FEMALE", "Deepa Desk A");

		// Hospital B links the same MV-ID with 201 Created.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-ISO0001",
					  "dob": "1988-09-09",
					  "gender": "FEMALE",
					  "deskName": "Deepa Desk B"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.deskName").value("Deepa Desk B"))
			.andExpect(jsonPath("$.status").value("Not linked yet"));

		// Hospital A remains locked.
		postLinkExpectingConflict(adminAJwt, hospitalAId, profile.getMvId(), "1988-09-09", "FEMALE", "Deepa Desk A");
	}

	@Test
	void unauthorizedRolesAndHospitalsAreRejectedAndNeverCreateOrChangeAttemptLockouts() throws Exception {
		Account adminA = createAccount("9876543210");
		Account doctorA = createAccount("9876543211");
		Account nurseA = createAccount("9876543212");
		Account labTechA = createAccount("9876543213");
		Account removedDeskA = createAccount("9876543214");
		Account nonStaff = createAccount("9876543215");
		Account adminB = createAccount("9876543216");
		Account pendingAdmin = createAccount("9876543217");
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

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-AUTH-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-AUTH-B");
		UUID pendingHospitalId = registerHospital(pendingAdminJwt, "Pending Hospital", "REG-AUTH-P");

		addStaff(adminAJwt, hospitalAId, doctorA.getMobile(), "Dr. A", HospitalRole.DOCTOR);
		addStaff(adminAJwt, hospitalAId, nurseA.getMobile(), "Nurse A", HospitalRole.NURSE);
		addStaff(adminAJwt, hospitalAId, labTechA.getMobile(), "Lab Tech A", HospitalRole.LAB_TECH);
		HospitalStaff removedDesk = addStaff(adminAJwt, hospitalAId, removedDeskA.getMobile(), "Removed Desk", HospitalRole.FRONT_DESK);
		mockMvc.perform(delete("/api/hospitals/" + hospitalAId + "/staff/" + removedDesk.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminAJwt))
			.andExpect(status().isNoContent());

		insertNoAadhaarProfile(
			"MV-AUTH001",
			"Protected Patient",
			LocalDate.of(1990, 1, 1),
			Gender.OTHER,
			"9111111111",
			ProfileStatus.UNCLAIMED,
			null
		);

		String payload = """
			{
			  "mvId": "MV-AUTH001",
			  "dob": "1990-01-02",
			  "gender": "OTHER",
			  "deskName": "Unauthorized Desk"
			}
			""";

		// Unauthenticated -> 401.
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/link")
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isUnauthorized());

		// DOCTOR, NURSE, LAB_TECH, REMOVED FRONT_DESK, non-staff, and Hospital B staff -> 404.
		for (String badJwt : new String[]{doctorAJwt, nurseAJwt, labTechAJwt, removedDeskAJwt, nonStaffJwt, adminBJwt}) {
			mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/link")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + badJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content(payload))
				.andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("Hospital not found"));
		}

		// PENDING hospital -> 404.
		mockMvc.perform(post("/api/hospitals/" + pendingHospitalId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + pendingAdminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isNotFound())
			.andExpect(jsonPath("$.error").value("Hospital not found"));

		// Scenario l: zero rows in attempt_lockouts.
		assertThat(attemptLockoutRepository.count()).isZero();

		// Even when a lockout row already exists at count 4, an unauthorized caller does not increment it.
		for (int i = 0; i < 4; i++) {
			postLinkExpectingConflict(adminAJwt, hospitalAId, "MV-AUTH001", "1990-01-02", "OTHER", "Admin Desk");
		}
		mockMvc.perform(post("/api/hospitals/" + hospitalAId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorAJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(payload))
			.andExpect(status().isNotFound());

		String key = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, hospitalAId.toString(), "MV-AUTH001"
		);
		assertThat(attemptLockoutRepository.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, key))
			.get().extracting(AttemptLockout::getFailedCount).isEqualTo(4);
	}

	@Test
	void endToEndPatientVisitTimelineHidesUnconfirmedHospitalAndDeskListShowsNotLinkedYet() throws Exception {
		Account adminA = createAccount("9876543210");
		Account adminB = createAccount("9876543211");
		Account frontDeskB = createAccount("9876543212");
		Account doctorB = createAccount("9876543213");
		Account owner = createAccount("9555555551");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminAJwt = issueAccessToken(adminA);
		String adminBJwt = issueAccessToken(adminB);
		String frontDeskBJwt = issueAccessToken(frontDeskB);
		String doctorBJwt = issueAccessToken(doctorB);
		String ownerJwt = issueAccessToken(owner);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalAId = registerAndApproveHospital(adminAJwt, superAdminJwt, "Hospital A", "REG-E2E-A");
		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-E2E-B");
		addStaff(adminBJwt, hospitalBId, frontDeskB.getMobile(), "Desk B", HospitalRole.FRONT_DESK);
		addStaff(adminBJwt, hospitalBId, doctorB.getMobile(), "Dr. B", HospitalRole.DOCTOR);

		Hospital hospitalA = hospitalRepository.findById(hospitalAId).orElseThrow();
		HospitalStaff adminAStaff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalAId, adminA.getId(), HospitalStaffStatus.ACTIVE)
			.orElseThrow();

		String storedName = "Meena Stored E2E";
		Profile profile = insertNoAadhaarProfile(
			"MV-E2E0001",
			storedName,
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			owner.getMobile(),
			ProfileStatus.UNCLAIMED,
			hospitalAId
		);
		HospitalPatientLink linkA = new HospitalPatientLink();
		linkA.setHospital(hospitalA);
		linkA.setProfile(profile);
		linkA.setStatus(HospitalPatientLinkStatus.ACTIVE);
		linkA.setLinkedByStaff(adminAStaff);
		linkA.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(linkA);

		// Patient claims the no-Aadhaar profile first via MV-ID.
		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-E2E0001",
					  "dob": "1990-04-15"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("OWNER"));

		// Hospital B links the profile at the desk using MV-ID + DOB + gender.
		String deskTypedName = "Meena Desk B";
		MvcResult linkBResult = mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-E2E0001",
					  "dob": "1990-04-15",
					  "gender": "FEMALE",
					  "deskName": "%s"
					}
					""".formatted(deskTypedName)))
			.andExpect(status().isCreated())
			.andReturn();
		String hpIdB = objectMapper.readTree(linkBResult.getResponse().getContentAsString()).get("hospitalPatientId").asText();

		// Desk list at Hospital B shows "Not linked yet" without MV-ID or stored name (scenario h).
		MvcResult deskListResult = mockMvc.perform(get("/api/hospitals/" + hospitalBId + "/patients")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + frontDeskBJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)))
			.andExpect(jsonPath("$.content[0].profileId").value(nullValue()))
			.andExpect(jsonPath("$.content[0].mvId").value(nullValue()))
			.andExpect(jsonPath("$.content[0].fullName").value(nullValue()))
			.andExpect(jsonPath("$.content[0].status").value("Not linked yet"))
			.andExpect(jsonPath("$.content[0].deskName").value(deskTypedName))
			.andExpect(jsonPath("$.content[0].hospitalPatientId").value(hpIdB))
			.andReturn();
		assertThat(deskListResult.getResponse().getContentAsString())
			.doesNotContain("MV-E2E0001", storedName, profile.getId().toString());

		// Hospital B doctor adds a visit on the unconfirmed link.
		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/" + profile.getId() + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Headache",
					  "diagnosis": "Tension headache"
					}
					""".formatted(LocalDate.now())))
			.andExpect(status().isCreated());

		// Patient visit timeline shows nothing from Hospital B.
		mockMvc.perform(get("/api/profiles/" + profile.getId() + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(0)))
			.andExpect(jsonPath("$.totalElements").value(0));
	}

	@Test
	void twoSimultaneousValidRequestsLeaveExactlyOneActiveLink() throws Exception {
		Account adminB = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminBJwt = issueAccessToken(adminB);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-CONC-MV");

		Profile profile = insertNoAadhaarProfile(
			"MV-CONC001",
			"Rohan Concurrent",
			LocalDate.of(1993, 7, 21),
			Gender.MALE,
			"9123456789",
			ProfileStatus.ACTIVE,
			null
		);

		String payload = """
			{
			  "mvId": "MV-CONC001",
			  "dob": "1993-07-21",
			  "gender": "MALE",
			  "deskName": "Rohan Desk B"
			}
			""";

		CountDownLatch readyLatch = new CountDownLatch(2);
		CountDownLatch startLatch = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(2);
		try {
			Callable<MvcResult> task = () -> {
				readyLatch.countDown();
				startLatch.await(5, TimeUnit.SECONDS);
				return mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content(payload))
					.andReturn();
			};
			Future<MvcResult> f1 = executor.submit(task);
			Future<MvcResult> f2 = executor.submit(task);
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();

			MvcResult r1 = f1.get(15, TimeUnit.SECONDS);
			MvcResult r2 = f2.get(15, TimeUnit.SECONDS);
			assertThat(r1.getResponse().getStatus()).isIn(200, 201);
			assertThat(r2.getResponse().getStatus()).isIn(200, 201);
		} finally {
			executor.shutdownNow();
		}

		// Assert final state (scenario i).
		List<HospitalPatientLink> activeLinks = hospitalPatientLinkRepository
			.findByHospital_IdAndStatus(hospitalBId, HospitalPatientLinkStatus.ACTIVE);
		assertThat(activeLinks).hasSize(1);
		HospitalPatientLink finalLink = activeLinks.get(0);
		assertThat(finalLink.getProfile().getId()).isEqualTo(profile.getId());
		assertThat(finalLink.getConfirmedAt()).isNull();
		assertThat(finalLink.getDeskName()).isEqualTo("Rohan Desk B");
		assertThat(finalLink.getHospitalPatientId()).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");
		assertThat(attemptLockoutRepository.count()).isZero();
	}

	@Test
	void deskLinkLockoutAndPatientClaimAttemptsAreCompletelyIndependent() throws Exception {
		Account adminB = createAccount("9876543211");
		Account ownerOne = createAccount("9555555501");
		Account ownerTwo = createAccount("9555555502");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminBJwt = issueAccessToken(adminB);
		String ownerOneJwt = issueAccessToken(ownerOne);
		String ownerTwoJwt = issueAccessToken(ownerTwo);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID hospitalBId = registerAndApproveHospital(adminBJwt, superAdminJwt, "Hospital B", "REG-CLM-B");

		Profile profileOne = insertNoAadhaarProfile(
			"MV-CLMIND1",
			"Patient One",
			LocalDate.of(1990, 5, 5),
			Gender.FEMALE,
			ownerOne.getMobile(),
			ProfileStatus.UNCLAIMED,
			null
		);
		Profile profileTwo = insertNoAadhaarProfile(
			"MV-CLMIND2",
			"Patient Two",
			LocalDate.of(1991, 6, 6),
			Gender.MALE,
			ownerTwo.getMobile(),
			ProfileStatus.UNCLAIMED,
			null
		);

		// 1. 5 desk link failures lock MV-CLMIND1 at Hospital B, leaving profiles.claim_attempts at 0 and claim working.
		for (int i = 0; i < 5; i++) {
			postLinkExpectingConflict(adminBJwt, hospitalBId, profileOne.getMvId(), "1990-05-06", "FEMALE", "One Desk");
		}
		assertThat(profileRepository.findById(profileOne.getId()).orElseThrow().getClaimAttempts()).isZero();

		mockMvc.perform(post("/api/profiles/claim")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerOneJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLMIND1",
					  "dob": "1990-05-05"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.role").value("OWNER"));

		// 2. 5 wrong claim attempts lock MV-CLMIND2 on claim, while desk link at Hospital B still succeeds.
		for (int i = 0; i < 5; i++) {
			mockMvc.perform(post("/api/profiles/claim")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerTwoJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("""
						{
						  "mvId": "MV-CLMIND2",
						  "dob": "1991-06-07"
						}
						"""))
				.andExpect(status().isNotFound());
		}
		assertThat(profileRepository.findById(profileTwo.getId()).orElseThrow().getClaimAttempts()).isEqualTo(5);

		mockMvc.perform(post("/api/hospitals/" + hospitalBId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminBJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "MV-CLMIND2",
					  "dob": "1991-06-06",
					  "gender": "MALE",
					  "deskName": "Two Desk"
					}
					"""))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("Not linked yet"));
	}

	private String postLinkExpectingConflict(
		String jwt,
		UUID hospitalId,
		String mvId,
		String dob,
		String gender,
		String deskName
	) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/link")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + jwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mvId": "%s",
					  "dob": "%s",
					  "gender": "%s",
					  "deskName": "%s"
					}
					""".formatted(mvId, dob, gender, deskName)))
			.andExpect(status().isConflict())
			.andExpect(jsonPath("$.error").value("Details don't match, please check"))
			.andReturn();
		return result.getResponse().getContentAsString();
	}

	private Profile insertNoAadhaarProfile(
		String mvId,
		String fullName,
		LocalDate dob,
		Gender gender,
		String contactMobile,
		ProfileStatus status,
		UUID createdByHospitalId
	) {
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName(fullName);
		profile.setDob(dob);
		profile.setGender(gender);
		profile.setContactMobile(contactMobile);
		profile.setStatus(status);
		profile.setCreatedByHospitalId(createdByHospitalId);
		profile.setClaimAttempts(0);
		return profileRepository.saveAndFlush(profile);
	}

	private Profile insertProfileWithAadhaar(
		String mvId,
		String fullName,
		LocalDate dob,
		Gender gender,
		String contactMobile,
		String demoAadhaar
	) {
		Profile profile = new Profile();
		profile.setMvId(mvId);
		profile.setFullName(fullName);
		profile.setDob(dob);
		profile.setGender(gender);
		profile.setContactMobile(contactMobile);
		profile.setStatus(ProfileStatus.ACTIVE);
		profile.setAadhaarLast4(demoAadhaar.substring(8));
		profile.setAadhaarHash(aadhaarHmacService.hash(demoAadhaar));
		profile.setClaimAttempts(0);
		return profileRepository.saveAndFlush(profile);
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
