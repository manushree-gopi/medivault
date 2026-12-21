package com.medivault.backend.auth;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * End-to-end MockMvc and Testcontainers tests for OTP request, rate limiting, and verification.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class OtpAuthControllerIntegrationTest {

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
	private OtpRequestRepository otpRequestRepository;

	@Autowired
	private AccountRepository accountRepository;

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
	void requestOtpWorksAndStoresHmacHashWithFiveMinuteExpiry() throws Exception {
		String otp = requestOtpAndExtractDemoOtp("9876543210");

		OtpRequest stored = otpRequestRepository.findTopByMobileOrderByCreatedAtDesc("9876543210")
			.orElseThrow();
		assertThat(stored.getOtpHash())
			.hasSize(64)
			.matches("^[0-9a-f]{64}$")
			.isNotEqualTo(otp);
		assertThat(stored.getAttempts()).isZero();
		assertThat(stored.getConsumedAt()).isNull();
		long expirySeconds = Duration.between(stored.getCreatedAt(), stored.getExpiresAt()).getSeconds();
		assertThat(expirySeconds).isBetween(295L, 305L);
	}

	@Test
	void invalidMobileIsRejected() throws Exception {
		for (String badMobile : new String[]{"12345", "98765432101", "98765abcde", "", " 987654321"}) {
			mockMvc.perform(post("/api/auth/otp/request")
					.contentType(MediaType.APPLICATION_JSON)
					.content(objectMapper.writeValueAsString(new OtpSendRequest(badMobile))))
				.andExpect(status().isBadRequest());
		}

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"12345\",\"otp\":\"123456\"}"))
			.andExpect(status().isBadRequest());

		assertThat(otpRequestRepository.count()).isZero();
	}

	@Test
	void fourthRequestWithinTenMinutesReturns429() throws Exception {
		for (int i = 0; i < 3; i++) {
			mockMvc.perform(post("/api/auth/otp/request")
					.contentType(MediaType.APPLICATION_JSON)
					.content("{\"mobile\":\"9876543210\"}"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.demoOtp").value(matchesPattern("^[0-9]{6}$")));
		}

		mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"9876543210\"}"))
			.andExpect(status().isTooManyRequests());

		// Rate limiting is isolated per mobile number.
		mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"9876543211\"}"))
			.andExpect(status().isOk());

		// Requests older than 10 minutes no longer count against the limit.
		Timestamp elevenMinutesAgo = Timestamp.from(Instant.now().minus(Duration.ofMinutes(11)));
		jdbcTemplate.update(
			"UPDATE otp_requests SET created_at = ? WHERE mobile = ?",
			elevenMinutesAgo,
			"9876543210"
		);

		mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"9876543210\"}"))
			.andExpect(status().isOk());
	}

	@Test
	void wrongOtpFailsAndSixthTryWithRightOtpAfterFiveWrongTriesFails() throws Exception {
		String rightOtp = requestOtpAndExtractDemoOtp("9876543210");
		String wrongOtp = "000000".equals(rightOtp) ? "111111" : "000000";

		for (int i = 0; i < 5; i++) {
			mockMvc.perform(post("/api/auth/otp/verify")
					.contentType(MediaType.APPLICATION_JSON)
					.content(verifyPayload("9876543210", wrongOtp)))
				.andExpect(status().isUnauthorized());
		}

		OtpRequest lockedRequest = otpRequestRepository.findTopByMobileOrderByCreatedAtDesc("9876543210")
			.orElseThrow();
		assertThat(lockedRequest.getAttempts()).isEqualTo(5);

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", rightOtp)))
			.andExpect(status().isTooManyRequests());

		assertThat(accountRepository.findByMobile("9876543210")).isEmpty();
	}

	@Test
	void expiredOtpFails() throws Exception {
		String rightOtp = requestOtpAndExtractDemoOtp("9876543210");

		jdbcTemplate.update(
			"UPDATE otp_requests SET expires_at = ? WHERE mobile = ?",
			Timestamp.from(Instant.now().minusSeconds(5)),
			"9876543210"
		);

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", rightOtp)))
			.andExpect(status().isUnauthorized());

		assertThat(accountRepository.findByMobile("9876543210")).isEmpty();
	}

	@Test
	void consumedOtpCannotBeReusedAndExistingAccountUpdatesLastLogin() throws Exception {
		String firstOtp = requestOtpAndExtractDemoOtp("9876543210");

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", firstOtp)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.verified").value(true))
			.andExpect(jsonPath("$.newAccount").value(true));

		Account created = accountRepository.findByMobile("9876543210").orElseThrow();
		Instant firstLoginAt = created.getLastLoginAt();
		assertThat(firstLoginAt).isNotNull();

		// Consumed OTP cannot be verified a second time.
		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", firstOtp)))
			.andExpect(status().isUnauthorized());

		// A fresh OTP for the same mobile logs in the existing account.
		String secondOtp = requestOtpAndExtractDemoOtp("9876543210");

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", secondOtp)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.verified").value(true))
			.andExpect(jsonPath("$.newAccount").value(false));

		Account updated = accountRepository.findByMobile("9876543210").orElseThrow();
		assertThat(accountRepository.count()).isEqualTo(1L);
		assertThat(updated.getLastLoginAt()).isAfterOrEqualTo(firstLoginAt);
	}

	@Test
	void usesLatestActiveOtpAndRejectsWhenNoActiveOtpExists() throws Exception {
		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", "123456")))
			.andExpect(status().isUnauthorized());

		requestOtpAndExtractDemoOtp("9876543210");
		String latestOtp = requestOtpAndExtractDemoOtp("9876543210");

		mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(verifyPayload("9876543210", latestOtp)))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.verified").value(true))
			.andExpect(jsonPath("$.newAccount").value(true));
	}

	@Test
	void otherEndpointsRequireAuthentication() throws Exception {
		mockMvc.perform(get("/api/private/anything"))
			.andExpect(status().isUnauthorized());

		mockMvc.perform(post("/private/anything"))
			.andExpect(status().isUnauthorized());
	}

	private String requestOtpAndExtractDemoOtp(String mobile) throws Exception {
		MvcResult result = mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + mobile + "\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.demoOtp").value(matchesPattern("^[0-9]{6}$")))
			.andReturn();

		JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
		return json.get("demoOtp").asText();
	}

	private String verifyPayload(String mobile, String otp) throws Exception {
		return objectMapper.writeValueAsString(new OtpVerifyRequest(mobile, otp));
	}

}
