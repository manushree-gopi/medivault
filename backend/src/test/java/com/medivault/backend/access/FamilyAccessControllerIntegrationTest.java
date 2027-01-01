package com.medivault.backend.access;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditLog;
import com.medivault.backend.audit.AuditLogRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.hospital.AddHospitalStaffRequest;
import com.medivault.backend.hospital.Hospital;
import com.medivault.backend.hospital.HospitalPatientLink;
import com.medivault.backend.hospital.HospitalPatientLinkRepository;
import com.medivault.backend.hospital.HospitalRepository;
import com.medivault.backend.hospital.HospitalRole;
import com.medivault.backend.hospital.HospitalStaff;
import com.medivault.backend.hospital.HospitalStaffRepository;
import com.medivault.backend.hospital.HospitalStatus;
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
import java.util.HashSet;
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
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers integration tests for family access sharing, invites, permissions, and auditing.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class FamilyAccessControllerIntegrationTest {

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
	private ProfileRepository profileRepository;

	@Autowired
	private ProfileAccessRepository profileAccessRepository;

	@Autowired
	private HospitalRepository hospitalRepository;

	@Autowired
	private HospitalStaffRepository hospitalStaffRepository;

	@Autowired
	private HospitalPatientLinkRepository hospitalPatientLinkRepository;

	@Autowired
	private AuditLogRepository auditLogRepository;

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
		registry.add("DEMO_MODE", () -> "true");
		registry.add("SUPER_ADMIN_MOBILES", () -> SUPER_ADMIN_MOBILE);
	}

	@BeforeEach
	void cleanTables() {
		jdbcTemplate.execute(
			"TRUNCATE TABLE prescription_items, visits, refresh_tokens, otp_requests, profile_access, hospital_patient_links, audit_logs, profiles, hospital_staff, hospitals, accounts"
		);
	}

	@Test
	void noJwtGives401AcrossAllEndpoints() throws Exception {
		UUID profileId = UUID.randomUUID();
		UUID accessId = UUID.randomUUID();

		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"9876543211\"}"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/profiles/" + profileId + "/access"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"canView\":false}"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + accessId))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(get("/api/access/invites"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline"))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void shareCreatesAccountIfMissingAndReturnsIdenticalResponseForNewAndExistingMobile(CapturedOutput output) throws Exception {
		Account owner = createAccount("9876543210");
		Account existingUser = createAccount("9876543211");
		String newMobile = "9876543212";
		assertThat(accountRepository.findByMobile(newMobile)).isEmpty();

		String ownerJwt = issueAccessToken(owner);
		UUID profileId = createProfile(ownerJwt, "Ananya Verma");

		// Share with brand-new mobile using default permissions.
		MvcResult newMobileResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + newMobile + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.profileId").value(profileId.toString()))
			.andExpect(jsonPath("$.mobileMasked").value("XXXXXX3212"))
			.andExpect(jsonPath("$.role").value("FAMILY"))
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(false))
			.andExpect(jsonPath("$.canGenerateQr").value(false))
			.andExpect(jsonPath("$.grantedAt").isNotEmpty())
			.andReturn();

		// Share with existing mobile using default permissions.
		MvcResult existingMobileResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + existingUser.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.id").isNotEmpty())
			.andExpect(jsonPath("$.profileId").value(profileId.toString()))
			.andExpect(jsonPath("$.mobileMasked").value("XXXXXX3211"))
			.andExpect(jsonPath("$.role").value("FAMILY"))
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(false))
			.andExpect(jsonPath("$.canGenerateQr").value(false))
			.andExpect(jsonPath("$.grantedAt").isNotEmpty())
			.andReturn();

		JsonNode newJson = objectMapper.readTree(newMobileResult.getResponse().getContentAsString());
		JsonNode existingJson = objectMapper.readTree(existingMobileResult.getResponse().getContentAsString());
		Set<String> newFields = new HashSet<>();
		newJson.fieldNames().forEachRemaining(newFields::add);
		Set<String> existingFields = new HashSet<>();
		existingJson.fieldNames().forEachRemaining(existingFields::add);
		assertThat(newFields).isEqualTo(existingFields);
		assertThat(newMobileResult.getResponse().getContentAsString()).doesNotContain(newMobile);
		assertThat(existingMobileResult.getResponse().getContentAsString()).doesNotContain(existingUser.getMobile());

		Account newlyCreatedAccount = accountRepository.findByMobile(newMobile).orElseThrow();
		assertThat(newlyCreatedAccount.getLastLoginAt()).isNull();

		// Pre-created account can log in via OTP and immediately see the pending invite.
		String otpJson = mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + newMobile + "\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		String demoOtp = objectMapper.readTree(otpJson).get("demoOtp").asText();

		String verifyJson = mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + newMobile + "\",\"otp\":\"" + demoOtp + "\"}"))
			.andExpect(status().isOk())
			.andReturn()
			.getResponse()
			.getContentAsString();
		String newAccountJwt = objectMapper.readTree(verifyJson).get("accessToken").asText();

		mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + newAccountJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(newJson.get("id").asText()))
			.andExpect(jsonPath("$[0].profileFullName").value("Ananya Verma"));

		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId);
		assertThat(audits)
			.extracting(AuditLog::getAction)
			.containsExactly(AuditService.PROFILE_ACCESS_SHARED, AuditService.PROFILE_ACCESS_SHARED);

		assertThat(output.getAll())
			.doesNotContain(owner.getMobile(), existingUser.getMobile(), newMobile, "Ananya Verma");
	}

	@Test
	void pendingGivesNoAccessUntilAcceptedAndOnlyInvitedAccountCanAccept() throws Exception {
		Account owner = createAccount("9876543210");
		Account invited = createAccount("9876543211");
		Account stranger = createAccount("9876543212");

		String ownerJwt = issueAccessToken(owner);
		String invitedJwt = issueAccessToken(invited);
		String strangerJwt = issueAccessToken(stranger);

		UUID profileId = createProfile(ownerJwt, "Meera Krishnan");

		// Explicit custom permissions on share.
		MvcResult shareResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "canView": true,
					  "canDownload": true,
					  "canGenerateQr": false
					}
					""".formatted(invited.getMobile())))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.canGenerateQr").value(false))
			.andReturn();
		String accessId = objectMapper.readTree(shareResult.getResponse().getContentAsString()).get("id").asText();

		// While PENDING, invited account has zero access to profile or visits.
		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		// Invites endpoint exposes ONLY id, profileFullName, three permissions, and date.
		MvcResult inviteListResult = mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(accessId))
			.andExpect(jsonPath("$[0].profileFullName").value("Meera Krishnan"))
			.andExpect(jsonPath("$[0].canView").value(true))
			.andExpect(jsonPath("$[0].canDownload").value(true))
			.andExpect(jsonPath("$[0].canGenerateQr").value(false))
			.andExpect(jsonPath("$[0].grantedAt").isNotEmpty())
			.andReturn();

		JsonNode inviteNode = objectMapper.readTree(inviteListResult.getResponse().getContentAsString()).get(0);
		assertThat(inviteNode.size()).isEqualTo(6);
		assertThat(inviteListResult.getResponse().getContentAsString())
			.doesNotContain(profileId.toString(), owner.getMobile(), invited.getMobile());

		// Stranger sees no invites.
		mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		// Neither owner nor stranger can accept on behalf of the invited account.
		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerJwt))
			.andExpect(status().isNotFound());

		assertThat(profileAccessRepository.findById(UUID.fromString(accessId)).orElseThrow().getStatus())
			.isEqualTo(AccessStatus.PENDING);

		// Invited account accepts -> ACTIVE.
		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(accessId))
			.andExpect(jsonPath("$.profileId").value(profileId.toString()))
			.andExpect(jsonPath("$.role").value("FAMILY"))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.canGenerateQr").value(false));

		// Invite disappears from pending list and cannot be accepted or declined again.
		mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		// Active family member now sees profile and visits.
		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(profileId.toString()))
			.andExpect(jsonPath("$[0].role").value("FAMILY"));

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.role").value("FAMILY"));

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(0)));

		List<AuditLog> audits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId);
		assertThat(audits)
			.filteredOn(a -> AuditService.PROFILE_ACCESS_ACCEPTED.equals(a.getAction()))
			.singleElement()
			.satisfies(a -> assertThat(a.getActorAccount().getId()).isEqualTo(invited.getId()));
	}

	@Test
	void declineInviteSetsRevokedAndRevokedAtAuditsAndAllowsReshare() throws Exception {
		Account owner = createAccount("9876543210");
		Account invited = createAccount("9876543211");
		Account stranger = createAccount("9876543212");

		String ownerJwt = issueAccessToken(owner);
		String invitedJwt = issueAccessToken(invited);
		String strangerJwt = issueAccessToken(stranger);

		UUID profileId = createProfile(ownerJwt, "Raghav Menon");

		MvcResult shareResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + invited.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		UUID accessId = UUID.fromString(
			objectMapper.readTree(shareResult.getResponse().getContentAsString()).get("id").asText()
		);

		// Owner, stranger, and unknown invite ID all get 404 on decline.
		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/access/invites/" + UUID.randomUUID() + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		// Invited account declines -> 204, REVOKED with revokedAt, audit PROFILE_ACCESS_DECLINED.
		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNoContent());

		ProfileAccess declinedRow = profileAccessRepository.findById(accessId).orElseThrow();
		assertThat(declinedRow.getStatus()).isEqualTo(AccessStatus.REVOKED);
		assertThat(declinedRow.getRevokedAt()).isNotNull();

		// Invite disappears, cannot be declined or accepted again, and grants no access.
		mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(post("/api/access/invites/" + accessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(post("/api/access/invites/" + accessId + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + invitedJwt))
			.andExpect(status().isNotFound());

		List<AuditLog> declineAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId).stream()
			.filter(a -> AuditService.PROFILE_ACCESS_DECLINED.equals(a.getAction()))
			.toList();
		assertThat(declineAudits).hasSize(1);
		assertThat(declineAudits.get(0).getActorAccount().getId()).isEqualTo(invited.getId());
		assertThat(declineAudits.get(0).getHospitalId()).isNull();

		// Re-sharing after decline is allowed.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + invited.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("PENDING"));
	}

	@Test
	void nonOwnerAndNonGuardianGet404WhileGuardianCanManageAndOwnerRowIsImmutable() throws Exception {
		Account owner = createAccount("9876543210");
		Account guardian = createAccount("9876543211");
		Account activeFamily = createAccount("9876543212");
		Account activeViewer = createAccount("9876543213");
		Account pendingFamily = createAccount("9876543214");
		Account revokedGuardian = createAccount("9876543215");
		Account stranger = createAccount("9876543216");
		Account targetMember = createAccount("9876543217");

		String ownerJwt = issueAccessToken(owner);
		String guardianJwt = issueAccessToken(guardian);
		String activeFamilyJwt = issueAccessToken(activeFamily);
		String activeViewerJwt = issueAccessToken(activeViewer);
		String pendingFamilyJwt = issueAccessToken(pendingFamily);
		String revokedGuardianJwt = issueAccessToken(revokedGuardian);
		String strangerJwt = issueAccessToken(stranger);

		UUID profileId = createProfile(ownerJwt, "Suresh Iyer");
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		UUID otherProfileId = createProfile(ownerJwt, "Other Profile");

		ProfileAccess guardianGrant = saveAccess(profile, guardian, AccessRole.GUARDIAN, AccessStatus.ACTIVE, owner);
		ProfileAccess activeFamilyGrant = saveAccess(profile, activeFamily, AccessRole.FAMILY, AccessStatus.ACTIVE, owner);
		saveAccess(profile, activeViewer, AccessRole.VIEWER, AccessStatus.ACTIVE, owner);
		saveAccess(profile, pendingFamily, AccessRole.FAMILY, AccessStatus.PENDING, owner);
		ProfileAccess revokedGrant = saveAccess(profile, revokedGuardian, AccessRole.GUARDIAN, AccessStatus.REVOKED, owner);
		revokedGrant.setRevokedAt(Instant.now());
		profileAccessRepository.saveAndFlush(revokedGrant);

		ProfileAccess ownerRow = profileAccessRepository.findByProfile_IdAndAccount_IdAndStatus(
			profileId,
			owner.getId(),
			AccessStatus.ACTIVE
		).orElseThrow();
		ProfileAccess otherProfileGrant = saveAccess(
			profileRepository.findById(otherProfileId).orElseThrow(),
			stranger,
			AccessRole.FAMILY,
			AccessStatus.ACTIVE,
			owner
		);

		// Non-owner and non-guardian accounts (including ACTIVE FAMILY/VIEWER, PENDING, REVOKED, stranger) get 404.
		for (String nonManagerJwt : List.of(activeFamilyJwt, activeViewerJwt, pendingFamilyJwt, revokedGuardianJwt, strangerJwt)) {
			mockMvc.perform(post("/api/profiles/" + profileId + "/access")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonManagerJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"mobile\":\"9876543299\"}"))
				.andExpect(status().isNotFound());

			mockMvc.perform(get("/api/profiles/" + profileId + "/access")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonManagerJwt))
				.andExpect(status().isNotFound());

			mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + activeFamilyGrant.getId())
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonManagerJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"canView\":false}"))
				.andExpect(status().isNotFound());

			mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + activeFamilyGrant.getId())
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + nonManagerJwt))
				.andExpect(status().isNotFound());
		}

		// Stranger passing their own mobile still gets 404 (not 400).
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + strangerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + stranger.getMobile() + "\"}"))
			.andExpect(status().isNotFound());

		// ACTIVE GUARDIAN can use endpoints 1-4.
		MvcResult guardianShare = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + targetMember.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.role").value("FAMILY"))
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andReturn();
		UUID targetAccessId = UUID.fromString(
			objectMapper.readTree(guardianShare.getResponse().getContentAsString()).get("id").asText()
		);

		mockMvc.perform(get("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(6)));

		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + targetAccessId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"canDownload\":true,\"canGenerateQr\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.canGenerateQr").value(true));

		// GUARDIAN cannot share with own mobile (400) or OWNER mobile (409).
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + guardian.getMobile() + "\"}"))
			.andExpect(status().isBadRequest());

		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + owner.getMobile() + "\"}"))
			.andExpect(status().isConflict());

		// OWNER row can NEVER be changed or removed (neither by OWNER nor by GUARDIAN).
		for (String managerJwt : List.of(ownerJwt, guardianJwt)) {
			mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + ownerRow.getId())
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt)
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"canView\":false,\"canDownload\":false,\"canGenerateQr\":false}"))
				.andExpect(status().isConflict());

			mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + ownerRow.getId())
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
				.andExpect(status().isConflict());
		}

		ProfileAccess ownerAfterAttempts = profileAccessRepository.findById(ownerRow.getId()).orElseThrow();
		assertThat(ownerAfterAttempts.getStatus()).isEqualTo(AccessStatus.ACTIVE);
		assertThat(ownerAfterAttempts.isCanView()).isTrue();
		assertThat(ownerAfterAttempts.isCanDownload()).isTrue();
		assertThat(ownerAfterAttempts.isCanGenerateQr()).isTrue();
		assertThat(ownerAfterAttempts.getRevokedAt()).isNull();

		// Cross-profile accessId returns 404.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + otherProfileGrant.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"canView\":false}"))
			.andExpect(status().isNotFound());

		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + otherProfileGrant.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNotFound());

		// GUARDIAN can cancel pending share and OWNER can revoke GUARDIAN on the very next request.
		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + targetAccessId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt))
			.andExpect(status().isNoContent());

		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + guardianGrant.getId())
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNoContent());

		// Revoked guardian loses access on the very next request.
		mockMvc.perform(get("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt))
			.andExpect(status().isNotFound());
	}

	@Test
	void selfShare400Duplicate409PatchPermissionsCancelRevokeImmediate404AndReshareAndAuditNoPii(CapturedOutput output)
		throws Exception {
		Account admin = createAccount("9876543201");
		Account doctor = createAccount("9876543202");
		Account owner = createAccount("9876543210");
		Account family = createAccount("9876543211");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);

		String adminJwt = issueAccessToken(admin);
		String doctorJwt = issueAccessToken(doctor);
		String ownerJwt = issueAccessToken(owner);
		String familyJwt = issueAccessToken(family);
		String superAdminJwt = issueAccessToken(superAdmin);

		UUID profileId = createProfile(ownerJwt, "Kavya Sharma");
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		linkHospitalAndCreateVisit(adminJwt, doctorJwt, superAdminJwt, doctor.getMobile(), profile);

		// Sharing with own mobile -> 400.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + owner.getMobile() + "\"}"))
			.andExpect(status().isBadRequest());

		// Invalid mobile / empty PATCH payload -> 400.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"12345\"}"))
			.andExpect(status().isBadRequest());

		// First share creates PENDING invite.
		MvcResult share1Result = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		UUID accessId1 = UUID.fromString(
			objectMapper.readTree(share1Result.getResponse().getContentAsString()).get("id").asText()
		);

		// Second PENDING share to same account -> 409.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isConflict());

		// Empty PATCH payload -> 400.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
			.andExpect(status().isBadRequest());

		// Cancel PENDING invite -> 204, audit PROFILE_ACCESS_CANCELLED, removed from invites and access list.
		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		mockMvc.perform(post("/api/access/invites/" + accessId1 + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isNotFound());

		// Deleting already cancelled/revoked grant -> 404.
		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNotFound());

		// Re-share after cancel is allowed -> new PENDING grant, accepted to ACTIVE.
		MvcResult share2Result = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andReturn();
		UUID accessId2 = UUID.fromString(
			objectMapper.readTree(share2Result.getResponse().getContentAsString()).get("id").asText()
		);

		mockMvc.perform(post("/api/access/invites/" + accessId2 + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		// Second ACTIVE share to same account -> 409.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isConflict());

		// GET /api/profiles/{profileId}/access lists OWNER (ACTIVE) and FAMILY (ACTIVE), excludes cancelled row, masks mobiles.
		MvcResult listResult = mockMvc.perform(get("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(2)))
			.andExpect(jsonPath("$[0].role").value("OWNER"))
			.andExpect(jsonPath("$[1].id").value(accessId2.toString()))
			.andExpect(jsonPath("$[1].role").value("FAMILY"))
			.andExpect(jsonPath("$[1].status").value("ACTIVE"))
			.andReturn();
		assertThat(listResult.getResponse().getContentAsString())
			.doesNotContain(owner.getMobile(), family.getMobile());

		// Family member initially sees the visit.
		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// PATCH turns canView=false, canDownload=true, canGenerateQr=true -> visit read immediately returns 404.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId2)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"canView\":false,\"canDownload\":true,\"canGenerateQr\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.canView").value(false))
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.canGenerateQr").value(true));

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isNotFound());

		// Partial PATCH turns canView back on while keeping canDownload=true and canGenerateQr=true.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId2)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"canView\":true}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.canView").value(true))
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.canGenerateQr").value(true));

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.content", hasSize(1)));

		// Revoke ACTIVE access -> on the VERY NEXT request family gets 404 and empty /api/profiles.
		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + accessId2)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNoContent());

		mockMvc.perform(get("/api/profiles/" + profileId)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles/" + profileId + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isNotFound());

		mockMvc.perform(get("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(0)));

		// Sharing again after revoke is allowed.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + family.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("PENDING"));

		// Verify exact audit rows written for share, cancel, share, accept, update, revoke, share.
		List<AuditLog> accessAudits = auditLogRepository.findByProfileIdOrderByCreatedAtAsc(profileId).stream()
			.filter(a -> a.getAction().startsWith("PROFILE_ACCESS_"))
			.toList();
		assertThat(accessAudits)
			.extracting(AuditLog::getAction)
			.containsExactly(
				AuditService.PROFILE_ACCESS_SHARED,
				AuditService.PROFILE_ACCESS_CANCELLED,
				AuditService.PROFILE_ACCESS_SHARED,
				AuditService.PROFILE_ACCESS_ACCEPTED,
				AuditService.PROFILE_ACCESS_UPDATED,
				AuditService.PROFILE_ACCESS_UPDATED,
				AuditService.PROFILE_ACCESS_REVOKED,
				AuditService.PROFILE_ACCESS_SHARED
			);
		assertThat(accessAudits.get(3).getActorAccount().getId()).isEqualTo(family.getId());
		assertThat(accessAudits).allSatisfy(a -> {
			assertThat(a.getHospitalId()).isNull();
			assertThat(a.getProfileId()).isEqualTo(profileId);
		});

		// Audit rows and application logs never contain mobile numbers or patient names.
		List<Map<String, Object>> auditRows = jdbcTemplate.queryForList("SELECT * FROM audit_logs");
		for (Map<String, Object> row : auditRows) {
			for (Object value : row.values()) {
				if (value != null) {
					assertThat(value.toString())
						.doesNotContain(owner.getMobile(), family.getMobile(), "Kavya", "Sharma");
				}
			}
		}

		assertThat(output.getAll())
			.doesNotContain(owner.getMobile(), family.getMobile(), "Kavya Sharma");
	}

	@Test
	void shareLabelsAreReturnedToManagersPreservedOnPatchHiddenFromInvitesAndFamilyAndNeverLogged(
		CapturedOutput output
	) throws Exception {
		Account owner = createAccount("9876543310");
		Account guardian = createAccount("9876543311");
		Account familyWithLabels = createAccount("9876543312");
		Account familyWithoutLabels = createAccount("9876543313");
		Account declineTarget = createAccount("9876543314");

		String ownerJwt = issueAccessToken(owner);
		String guardianJwt = issueAccessToken(guardian);
		String familyWithLabelsJwt = issueAccessToken(familyWithLabels);
		String declineTargetJwt = issueAccessToken(declineTarget);

		UUID profileId = createProfile(ownerJwt, "Nandini Nair");
		Profile profile = profileRepository.findById(profileId).orElseThrow();
		saveAccess(profile, guardian, AccessRole.GUARDIAN, AccessStatus.ACTIVE, owner);

		String initialLabel = "Ramesh Sharma";
		String declinedLabel = "Suresh Cousin";
		String updatedLabel = "Papa Ji";

		// Both labels set on POST -> returned to OWNER.
		MvcResult shareWithLabels = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s",
					  "sharedRelation": "FATHER"
					}
					""".formatted(familyWithLabels.getMobile(), initialLabel)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(initialLabel))
			.andExpect(jsonPath("$.sharedRelation").value("FATHER"))
			.andReturn();
		UUID accessId1 = UUID.fromString(
			objectMapper.readTree(shareWithLabels.getResponse().getContentAsString()).get("id").asText()
		);

		// Neither label set on POST -> nulls returned.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + familyWithoutLabels.getMobile() + "\"}"))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(nullValue()))
			.andExpect(jsonPath("$.sharedRelation").value(nullValue()));

		// OWNER and GUARDIAN both see labels (and nulls for unlabelled grants) in GET access list.
		for (String managerJwt : List.of(ownerJwt, guardianJwt)) {
			mockMvc.perform(get("/api/profiles/" + profileId + "/access")
					.header(HttpHeaders.AUTHORIZATION, "Bearer " + managerJwt))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$", hasSize(4)))
				.andExpect(jsonPath("$[0].role").value("OWNER"))
				.andExpect(jsonPath("$[0].sharedName").value(nullValue()))
				.andExpect(jsonPath("$[0].sharedRelation").value(nullValue()))
				.andExpect(jsonPath("$[1].role").value("GUARDIAN"))
				.andExpect(jsonPath("$[1].sharedName").value(nullValue()))
				.andExpect(jsonPath("$[1].sharedRelation").value(nullValue()))
				.andExpect(jsonPath("$[2].id").value(accessId1.toString()))
				.andExpect(jsonPath("$[2].sharedName").value(initialLabel))
				.andExpect(jsonPath("$[2].sharedRelation").value("FATHER"))
				.andExpect(jsonPath("$[3].sharedName").value(nullValue()))
				.andExpect(jsonPath("$[3].sharedRelation").value(nullValue()));
		}

		// Invite list hides labels.
		MvcResult inviteListResult = mockMvc.perform(get("/api/access/invites")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyWithLabelsJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(1)))
			.andExpect(jsonPath("$[0].id").value(accessId1.toString()))
			.andExpect(jsonPath("$[0].sharedName").doesNotExist())
			.andExpect(jsonPath("$[0].sharedRelation").doesNotExist())
			.andReturn();
		assertThat(inviteListResult.getResponse().getContentAsString())
			.doesNotContain(initialLabel, "FATHER", "sharedName", "sharedRelation");

		// Accept response hides labels.
		MvcResult acceptResult = mockMvc.perform(post("/api/access/invites/" + accessId1 + "/accept")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyWithLabelsJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.id").value(accessId1.toString()))
			.andExpect(jsonPath("$.status").value("ACTIVE"))
			.andExpect(jsonPath("$.sharedName").doesNotExist())
			.andExpect(jsonPath("$.sharedRelation").doesNotExist())
			.andReturn();
		assertThat(acceptResult.getResponse().getContentAsString())
			.doesNotContain(initialLabel, "FATHER", "sharedName", "sharedRelation");

		// Decline response returns 204 with empty body and hides labels.
		MvcResult declineShare = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s",
					  "sharedRelation": "BROTHER"
					}
					""".formatted(declineTarget.getMobile(), declinedLabel)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID declineAccessId = UUID.fromString(
			objectMapper.readTree(declineShare.getResponse().getContentAsString()).get("id").asText()
		);
		MvcResult declineResult = mockMvc.perform(post("/api/access/invites/" + declineAccessId + "/decline")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + declineTargetJwt))
			.andExpect(status().isNoContent())
			.andReturn();
		assertThat(declineResult.getResponse().getContentAsString()).isEmpty();

		// Active FAMILY member listing access grants gets 404.
		mockMvc.perform(get("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + familyWithLabelsJwt))
			.andExpect(status().isNotFound());

		// PATCH permissions keeps existing labels and ignores any label fields in the payload.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "canDownload": true,
					  "sharedName": "Tampered Label",
					  "sharedRelation": "OTHER"
					}
					"""))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.canDownload").value(true))
			.andExpect(jsonPath("$.sharedName").value(initialLabel))
			.andExpect(jsonPath("$.sharedRelation").value("FATHER"));

		// Label-only PATCH fails validation with 400 and preserves existing labels.
		mockMvc.perform(patch("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + guardianJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"sharedName\":\"Tampered Label\"}"))
			.andExpect(status().isBadRequest());

		// Revoke then share again accepts new labels.
		mockMvc.perform(delete("/api/profiles/" + profileId + "/access/" + accessId1)
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isNoContent());

		MvcResult reshareResult = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s",
					  "sharedRelation": "OTHER"
					}
					""".formatted(familyWithLabels.getMobile(), updatedLabel)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.status").value("PENDING"))
			.andExpect(jsonPath("$.sharedName").value(updatedLabel))
			.andExpect(jsonPath("$.sharedRelation").value("OTHER"))
			.andReturn();
		UUID accessId2 = UUID.fromString(
			objectMapper.readTree(reshareResult.getResponse().getContentAsString()).get("id").asText()
		);

		mockMvc.perform(get("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$", hasSize(4)))
			.andExpect(jsonPath("$[3].id").value(accessId2.toString()))
			.andExpect(jsonPath("$[3].sharedName").value(updatedLabel))
			.andExpect(jsonPath("$[3].sharedRelation").value("OTHER"));

		// Verify toString() methods never expose labels.
		ProfileAccess storedGrant = profileAccessRepository.findById(accessId2).orElseThrow();
		ShareProfileAccessRequest req = new ShareProfileAccessRequest(
			familyWithLabels.getMobile(),
			true,
			false,
			false,
			updatedLabel,
			ShareRelation.OTHER
		);
		ProfileAccessResponse accessResponse = new ProfileAccessResponse(
			accessId2,
			profileId,
			"XXXXXX3312",
			AccessRole.FAMILY,
			AccessStatus.PENDING,
			true,
			false,
			false,
			updatedLabel,
			ShareRelation.OTHER,
			storedGrant.getGrantedAt()
		);
		AcceptInviteResponse acceptResponse = new AcceptInviteResponse(
			accessId2,
			profileId,
			"XXXXXX3312",
			AccessRole.FAMILY,
			AccessStatus.ACTIVE,
			true,
			false,
			false,
			storedGrant.getGrantedAt()
		);
		assertThat(storedGrant.toString()).doesNotContain(updatedLabel, "OTHER");
		assertThat(req.toString()).doesNotContain(updatedLabel, "OTHER");
		assertThat(accessResponse.toString()).doesNotContain(updatedLabel, "OTHER");
		assertThat(acceptResponse.toString()).doesNotContain(updatedLabel, "OTHER");

		// Verify audit_logs and captured application logs never contain share labels.
		List<Map<String, Object>> auditRows = jdbcTemplate.queryForList("SELECT * FROM audit_logs");
		for (Map<String, Object> row : auditRows) {
			for (Object value : row.values()) {
				if (value != null) {
					assertThat(value.toString())
						.doesNotContain(initialLabel, declinedLabel, updatedLabel, "FATHER", "BROTHER", "OTHER");
				}
			}
		}

		assertThat(output.getAll())
			.doesNotContain(initialLabel, declinedLabel, updatedLabel, "Tampered Label");
	}

	@Test
	void shareLabelsTrimBlankToNullAccept100CharsAndReject101OrUnknownRelationWithNoAccountOrGrant(
		CapturedOutput output
	) throws Exception {
		Account owner = createAccount("9876543410");
		Account trimTarget = createAccount("9876543411");
		Account blankTarget = createAccount("9876543412");
		Account maxLenTarget = createAccount("9876543413");
		Account paddedMaxLenTarget = createAccount("9876543414");
		Account longBlankTarget = createAccount("9876543415");

		String ownerJwt = issueAccessToken(owner);
		UUID profileId = createProfile(ownerJwt, "Vikram Menon");

		String trimmedName = "Meenakshi Devi";
		String exactly100 = "M".repeat(100);
		String padded100 = "P".repeat(100);
		String recognizableOver100 = "FakeShareNameAarav-" + "Z".repeat(82);
		assertThat(recognizableOver100).hasSize(101);

		// Leading/trailing whitespace is trimmed.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "   %s   ",
					  "sharedRelation": "MOTHER"
					}
					""".formatted(trimTarget.getMobile(), trimmedName)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(trimmedName))
			.andExpect(jsonPath("$.sharedRelation").value("MOTHER"));

		// Blank name becomes null (both short blank and >100 blank spaces).
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "   ",
					  "sharedRelation": "SPOUSE"
					}
					""".formatted(blankTarget.getMobile())))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(nullValue()))
			.andExpect(jsonPath("$.sharedRelation").value("SPOUSE"));

		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s"
					}
					""".formatted(longBlankTarget.getMobile(), " ".repeat(101))))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(nullValue()));

		// 100-character name is accepted.
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s",
					  "sharedRelation": "DAUGHTER"
					}
					""".formatted(maxLenTarget.getMobile(), exactly100)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(exactly100))
			.andExpect(jsonPath("$.sharedRelation").value("DAUGHTER"));

		// 100-character name with leading and trailing spaces is accepted and stored trimmed.
		MvcResult padded100Result = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "   %s   ",
					  "sharedRelation": "SON"
					}
					""".formatted(paddedMaxLenTarget.getMobile(), padded100)))
			.andExpect(status().isCreated())
			.andExpect(jsonPath("$.sharedName").value(padded100))
			.andExpect(jsonPath("$.sharedRelation").value("SON"))
			.andReturn();
		UUID paddedAccessId = UUID.fromString(
			objectMapper.readTree(padded100Result.getResponse().getContentAsString()).get("id").asText()
		);
		assertThat(profileAccessRepository.findById(paddedAccessId).orElseThrow().getSharedName())
			.isEqualTo(padded100);

		long grantsBeforeInvalid = profileAccessRepository.count();

		// 101-character recognisable fake name returns 400, creates no account/grant, and never appears in response or logs.
		String mobileOver100 = "9876543451";
		MvcResult over100Result = mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "%s"
					}
					""".formatted(mobileOver100, recognizableOver100)))
			.andExpect(status().isBadRequest())
			.andReturn();
		assertThat(over100Result.getResponse().getContentAsString())
			.doesNotContain("FakeShareNameAarav", recognizableOver100);
		assertThat(accountRepository.findByMobile(mobileOver100)).isEmpty();

		// Unknown relation returns 400 and creates no account or grant.
		String mobileUnknownRelation = "9876543453";
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedName": "Valid Name",
					  "sharedRelation": "COUSIN"
					}
					""".formatted(mobileUnknownRelation)))
			.andExpect(status().isBadRequest());
		assertThat(accountRepository.findByMobile(mobileUnknownRelation)).isEmpty();

		String mobileWrongCaseRelation = "9876543454";
		mockMvc.perform(post("/api/profiles/" + profileId + "/access")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "mobile": "%s",
					  "sharedRelation": "Father"
					}
					""".formatted(mobileWrongCaseRelation)))
			.andExpect(status().isBadRequest());
		assertThat(accountRepository.findByMobile(mobileWrongCaseRelation)).isEmpty();

		assertThat(profileAccessRepository.count()).isEqualTo(grantsBeforeInvalid);
		assertThat(output.getAll())
			.doesNotContain(
				trimmedName,
				exactly100,
				padded100,
				"FakeShareNameAarav",
				recognizableOver100,
				"Valid Name",
				"Vikram Menon"
			);
	}

	private UUID createProfile(String ownerJwt, String fullName) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/profiles")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + ownerJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "fullName": "%s",
					  "dob": "1992-05-14",
					  "gender": "FEMALE"
					}
					""".formatted(fullName)))
			.andExpect(status().isCreated())
			.andReturn();
		return UUID.fromString(objectMapper.readTree(result.getResponse().getContentAsString()).get("id").asText());
	}

	private ProfileAccess saveAccess(
		Profile profile,
		Account account,
		AccessRole role,
		AccessStatus status,
		Account grantedBy
	) {
		ProfileAccess access = new ProfileAccess();
		access.setProfile(profile);
		access.setAccount(account);
		access.setRole(role);
		access.setStatus(status);
		access.setCanView(true);
		access.setGrantedByAccount(grantedBy);
		return profileAccessRepository.saveAndFlush(access);
	}

	private void linkHospitalAndCreateVisit(
		String adminJwt,
		String doctorJwt,
		String superAdminJwt,
		String doctorMobile,
		Profile profile
	) throws Exception {
		MvcResult regResult = mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new RegisterHospitalRequest("Family Care Hospital", "REG-FC1", "Bengaluru", "Admin FC")
				)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID hospitalId = UUID.fromString(
			objectMapper.readTree(regResult.getResponse().getContentAsString()).get("id").asText()
		);

		mockMvc.perform(post("/api/admin/hospitals/" + hospitalId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		MvcResult staffResult = mockMvc.perform(post("/api/hospitals/" + hospitalId + "/staff")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new AddHospitalStaffRequest(doctorMobile, "Dr. Rao", HospitalRole.DOCTOR, "General Medicine")
				)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID doctorStaffId = UUID.fromString(
			objectMapper.readTree(staffResult.getResponse().getContentAsString()).get("id").asText()
		);

		Hospital hospital = hospitalRepository.findById(hospitalId).orElseThrow();
		HospitalStaff doctorStaff = hospitalStaffRepository.findById(doctorStaffId).orElseThrow();
		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(profile);
		link.setLinkedByStaff(doctorStaff);
		link.setConfirmedAt(Instant.now());
		hospitalPatientLinkRepository.saveAndFlush(link);

		mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/" + profile.getId() + "/visits")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + doctorJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content("""
					{
					  "visitDate": "%s",
					  "chiefComplaint": "Routine check",
					  "diagnosis": "Healthy",
					  "prescriptions": []
					}
					""".formatted(LocalDate.now())))
			.andExpect(status().isCreated());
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
