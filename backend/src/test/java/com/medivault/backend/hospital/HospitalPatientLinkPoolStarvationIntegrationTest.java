package com.medivault.backend.hospital;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditLogRepository;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileStatus;
import com.medivault.backend.security.AttemptLockout;
import com.medivault.backend.security.AttemptLockoutRepository;
import com.medivault.backend.security.AttemptLockoutService;
import com.medivault.backend.security.MutableClockTestConfig;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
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

import javax.sql.DataSource;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.TimeZone;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Verifies that concurrent failed MV-ID link attempts do not exhaust a small Hikari connection pool.
 */
@Testcontainers
@SpringBootTest(properties = {
	"spring.datasource.hikari.maximum-pool-size=3",
	"spring.datasource.hikari.connection-timeout=3000"
})
@AutoConfigureMockMvc
@Import(MutableClockTestConfig.class)
class HospitalPatientLinkPoolStarvationIntegrationTest {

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
	private DataSource dataSource;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private AccountRepository accountRepository;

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
	void eightSimultaneousWrongAttemptsOnSmallPoolReturnIdentical409WithoutStarvationAndLockAtFive() throws Exception {
		assertThat(dataSource).isInstanceOf(HikariDataSource.class);
		HikariDataSource hikari = (HikariDataSource) dataSource;
		assertThat(hikari.getMaximumPoolSize()).isEqualTo(3);
		assertThat(hikari.getConnectionTimeout()).isEqualTo(3000L);

		Account admin = createAccount("9876543210");
		Account superAdmin = createAccount(SUPER_ADMIN_MOBILE);
		String adminJwt = issueAccessToken(admin);
		String superAdminJwt = issueAccessToken(superAdmin);

		MvcResult registerResult = mockMvc.perform(post("/api/hospitals")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(
					new RegisterHospitalRequest("Pool Test Hospital", "REG-POOL-1", "Bengaluru", "Admin")
				)))
			.andExpect(status().isCreated())
			.andReturn();
		UUID hospitalId = UUID.fromString(objectMapper.readTree(registerResult.getResponse().getContentAsString()).get("id").asText());

		mockMvc.perform(post("/api/admin/hospitals/" + hospitalId + "/approve")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + superAdminJwt))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.status").value("ACTIVE"));

		Profile profile = new Profile();
		profile.setMvId("MV-POOL001");
		profile.setFullName("Pool Patient");
		profile.setDob(LocalDate.of(1990, 4, 15));
		profile.setGender(Gender.FEMALE);
		profile.setContactMobile("9111111111");
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setClaimAttempts(0);
		profileRepository.saveAndFlush(profile);

		String wrongPayload = """
			{
			  "mvId": "MV-POOL001",
			  "dob": "1990-04-16",
			  "gender": "FEMALE",
			  "deskName": "Pool Desk"
			}
			""";

		int threadCount = 8;
		CountDownLatch readyLatch = new CountDownLatch(threadCount);
		CountDownLatch startLatch = new CountDownLatch(1);
		ExecutorService executor = Executors.newFixedThreadPool(threadCount);
		List<Future<MvcResult>> futures = new ArrayList<>(threadCount);
		try {
			Callable<MvcResult> attemptTask = () -> {
				readyLatch.countDown();
				assertThat(startLatch.await(5, TimeUnit.SECONDS)).isTrue();
				return mockMvc.perform(post("/api/hospitals/" + hospitalId + "/patients/link")
						.header(HttpHeaders.AUTHORIZATION, "Bearer " + adminJwt)
						.contentType(MediaType.APPLICATION_JSON)
						.content(wrongPayload))
					.andReturn();
			};
			for (int i = 0; i < threadCount; i++) {
				futures.add(executor.submit(attemptTask));
			}
			assertThat(readyLatch.await(5, TimeUnit.SECONDS)).isTrue();
			startLatch.countDown();

			for (Future<MvcResult> future : futures) {
				MvcResult result = future.get(10, TimeUnit.SECONDS);
				assertThat(result.getResponse().getStatus()).isEqualTo(409);
				assertThat(result.getResponse().getContentAsString())
					.isEqualTo("{\"error\":\"Details don't match, please check\"}");
			}
		} finally {
			executor.shutdownNow();
		}

		String subjectKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			hospitalId.toString(),
			profile.getMvId()
		);
		AttemptLockout lockoutRow = attemptLockoutRepository
			.findByScopeAndSubjectKey(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)
			.orElseThrow();
		assertThat(lockoutRow.getFailedCount()).isEqualTo(5);
		assertThat(lockoutRow.getLockedUntil()).isEqualTo(BASE_TIME.plus(Duration.ofMinutes(15)));
		assertThat(attemptLockoutService.isLocked(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)).isTrue();
		assertThat(hospitalPatientLinkRepository.count()).isZero();
		assertThat(auditLogRepository.count()).isZero();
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
