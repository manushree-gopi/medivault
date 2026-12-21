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

import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration tests covering JWT access tokens, refresh token rotation, reuse revocation, logout, and /api/me.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class JwtAuthControllerIntegrationTest {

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
	private RefreshTokenRepository refreshTokenRepository;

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
	void otpVerifyReturnsBothTokensWithoutMobileInJwtAndMeWorks() throws Exception {
		String mobile = "9876543210";
		OtpVerifyResponse login = loginWithOtp(mobile);

		assertThat(login.verified()).isTrue();
		assertThat(login.newAccount()).isTrue();
		assertThat(login.accessToken()).isNotBlank();
		assertThat(login.refreshToken()).isNotBlank();
		assertThat(login.expiresInSeconds()).isEqualTo(900L);

		Account account = accountRepository.findByMobile(mobile).orElseThrow();

		String[] jwtParts = login.accessToken().split("\\.");
		assertThat(jwtParts).hasSize(3);

		String headerJson = new String(Base64.getUrlDecoder().decode(jwtParts[0]), StandardCharsets.UTF_8);
		String payloadJson = new String(Base64.getUrlDecoder().decode(jwtParts[1]), StandardCharsets.UTF_8);
		JsonNode headerNode = objectMapper.readTree(headerJson);
		JsonNode payloadNode = objectMapper.readTree(payloadJson);

		assertThat(headerNode.get("alg").asText()).isEqualTo("HS256");
		assertThat(payloadNode.get("sub").asText()).isEqualTo(account.getId().toString());
		assertThat(payloadNode.has("iat")).isTrue();
		assertThat(payloadNode.has("exp")).isTrue();
		assertThat(payloadNode.get("exp").asLong() - payloadNode.get("iat").asLong()).isEqualTo(900L);
		assertThat(payloadNode.size()).isEqualTo(3);
		assertThat(payloadJson).doesNotContain(mobile).doesNotContain("mobile");

		mockMvc.perform(get("/api/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + login.accessToken()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accountId").value(account.getId().toString()))
			.andExpect(jsonPath("$.mobileMasked").value("XXXXXX3210"));
	}

	@Test
	void meReturns401ForMissingExpiredAndTamperedTokens() throws Exception {
		OtpVerifyResponse login = loginWithOtp("9876543210");
		Account account = accountRepository.findByMobile("9876543210").orElseThrow();

		// No token
		mockMvc.perform(get("/api/me"))
			.andExpect(status().isUnauthorized());

		// Expired token (past exp)
		Instant now = Instant.now();
		String expiredJwt = jwtEncoder.encode(JwtEncoderParameters.from(
			JwsHeader.with(MacAlgorithm.HS256).build(),
			JwtClaimsSet.builder()
				.subject(account.getId().toString())
				.issuedAt(now.minus(Duration.ofMinutes(20)))
				.expiresAt(now.minus(Duration.ofSeconds(5)))
				.build()
		)).getTokenValue();

		mockMvc.perform(get("/api/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + expiredJwt))
			.andExpect(status().isUnauthorized());

		// Tampered payload
		String[] parts = login.accessToken().split("\\.");
		String fakePayload = Base64.getUrlEncoder().withoutPadding().encodeToString(
			("{\"sub\":\"00000000-0000-0000-0000-000000000001\",\"iat\":1,\"exp\":9999999999}")
				.getBytes(StandardCharsets.UTF_8)
		);
		String tamperedPayloadJwt = parts[0] + "." + fakePayload + "." + parts[2];

		mockMvc.perform(get("/api/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedPayloadJwt))
			.andExpect(status().isUnauthorized());

		// Tampered signature
		String tamperedSig = parts[2].charAt(0) == 'a' ? "b" + parts[2].substring(1) : "a" + parts[2].substring(1);
		String tamperedSigJwt = parts[0] + "." + parts[1] + "." + tamperedSig;

		mockMvc.perform(get("/api/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + tamperedSigJwt))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void refreshRotatesTokensAndOldRefreshTokenThenFails() throws Exception {
		OtpVerifyResponse login = loginWithOtp("9876543210");
		Account account = accountRepository.findByMobile("9876543210").orElseThrow();

		MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accessToken").isNotEmpty())
			.andExpect(jsonPath("$.refreshToken").isNotEmpty())
			.andExpect(jsonPath("$.expiresInSeconds").value(900))
			.andReturn();

		AuthTokenResponse rotated = objectMapper.readValue(
			refreshResult.getResponse().getContentAsString(),
			AuthTokenResponse.class
		);
		assertThat(rotated.refreshToken()).isNotEqualTo(login.refreshToken());

		// New access token works on /api/me
		mockMvc.perform(get("/api/me")
				.header(HttpHeaders.AUTHORIZATION, "Bearer " + rotated.accessToken()))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.accountId").value(account.getId().toString()))
			.andExpect(jsonPath("$.mobileMasked").value("XXXXXX3210"));

		// Old refresh token is revoked and rejected
		RefreshToken oldStored = refreshTokenRepository.findByTokenHash(AuthTokenService.sha256Hex(login.refreshToken()))
			.orElseThrow();
		assertThat(oldStored.getRevokedAt()).isNotNull();

		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void reusingOldRefreshTokenRevokesNewRefreshTokenToo() throws Exception {
		OtpVerifyResponse accountALogin = loginWithOtp("9876543210");
		OtpVerifyResponse accountBLogin = loginWithOtp("9876543211");
		Account accountA = accountRepository.findByMobile("9876543210").orElseThrow();
		Account accountB = accountRepository.findByMobile("9876543211").orElseThrow();

		MvcResult firstRefreshResult = mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(accountALogin.refreshToken())))
			.andExpect(status().isOk())
			.andReturn();
		AuthTokenResponse rotated = objectMapper.readValue(
			firstRefreshResult.getResponse().getContentAsString(),
			AuthTokenResponse.class
		);

		// Reusing the old refresh token returns 401 and revokes ALL active tokens for account A
		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(accountALogin.refreshToken())))
			.andExpect(status().isUnauthorized());

		assertThat(refreshTokenRepository.findByAccount_IdAndRevokedAtIsNull(accountA.getId())).isEmpty();
		RefreshToken newStored = refreshTokenRepository.findByTokenHash(AuthTokenService.sha256Hex(rotated.refreshToken()))
			.orElseThrow();
		assertThat(newStored.getRevokedAt()).isNotNull();

		// The newly issued refresh token is now unusable as well
		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(rotated.refreshToken())))
			.andExpect(status().isUnauthorized());

		// Another account's active refresh token remains unaffected
		assertThat(refreshTokenRepository.findByAccount_IdAndRevokedAtIsNull(accountB.getId())).hasSize(1);
		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(accountBLogin.refreshToken())))
			.andExpect(status().isOk());
	}

	@Test
	void logoutRevokesRefreshTokenAndAlwaysReturns204() throws Exception {
		OtpVerifyResponse login = loginWithOtp("9876543210");

		mockMvc.perform(post("/api/auth/logout")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isNoContent());

		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isUnauthorized());

		// Idempotent for already-revoked and unknown tokens
		mockMvc.perform(post("/api/auth/logout")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isNoContent());

		mockMvc.perform(post("/api/auth/logout")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload("unknown-refresh-token-value")))
			.andExpect(status().isNoContent());
	}

	@Test
	void refreshRejectsUnknownAndExpiredRefreshTokens() throws Exception {
		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload("unknown-refresh-token")))
			.andExpect(status().isUnauthorized());

		OtpVerifyResponse login = loginWithOtp("9876543210");
		String hash = AuthTokenService.sha256Hex(login.refreshToken());
		jdbcTemplate.update(
			"UPDATE refresh_tokens SET expires_at = ? WHERE token_hash = ?",
			Timestamp.from(Instant.now().minusSeconds(5)),
			hash
		);

		mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isUnauthorized());
	}

	@Test
	void databaseStoresOnlySha256HashesAndSevenDayExpiry() throws Exception {
		OtpVerifyResponse login = loginWithOtp("9876543210");

		MvcResult refreshResult = mockMvc.perform(post("/api/auth/refresh")
				.contentType(MediaType.APPLICATION_JSON)
				.content(refreshPayload(login.refreshToken())))
			.andExpect(status().isOk())
			.andReturn();
		AuthTokenResponse rotated = objectMapper.readValue(
			refreshResult.getResponse().getContentAsString(),
			AuthTokenResponse.class
		);

		List<String> storedHashes = jdbcTemplate.queryForList(
			"SELECT token_hash FROM refresh_tokens",
			String.class
		);
		assertThat(storedHashes)
			.hasSize(2)
			.doesNotContain(login.refreshToken(), rotated.refreshToken())
			.containsExactlyInAnyOrder(
				AuthTokenService.sha256Hex(login.refreshToken()),
				AuthTokenService.sha256Hex(rotated.refreshToken())
			);

		RefreshToken activeToken = refreshTokenRepository
			.findByTokenHash(AuthTokenService.sha256Hex(rotated.refreshToken()))
			.orElseThrow();
		long lifetimeSeconds = Duration.between(activeToken.getCreatedAt(), activeToken.getExpiresAt()).getSeconds();
		assertThat(lifetimeSeconds).isBetween(Duration.ofDays(7).toSeconds() - 5, Duration.ofDays(7).toSeconds() + 5);
	}

	@Test
	void publicHealthAndHelloArePermittedWithoutToken() throws Exception {
		mockMvc.perform(get("/api/hello"))
			.andExpect(status().isOk());

		mockMvc.perform(get("/actuator/health"))
			.andExpect(status().isOk());
	}

	private OtpVerifyResponse loginWithOtp(String mobile) throws Exception {
		MvcResult otpResult = mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"" + mobile + "\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.demoOtp").value(matchesPattern("^[0-9]{6}$")))
			.andReturn();

		String otp = objectMapper.readTree(otpResult.getResponse().getContentAsString())
			.get("demoOtp")
			.asText();

		MvcResult verifyResult = mockMvc.perform(post("/api/auth/otp/verify")
				.contentType(MediaType.APPLICATION_JSON)
				.content(objectMapper.writeValueAsString(new OtpVerifyRequest(mobile, otp))))
			.andExpect(status().isOk())
			.andReturn();

		return objectMapper.readValue(verifyResult.getResponse().getContentAsString(), OtpVerifyResponse.class);
	}

	private String refreshPayload(String refreshToken) throws Exception {
		return objectMapper.writeValueAsString(new RefreshTokenRequest(refreshToken));
	}

}
