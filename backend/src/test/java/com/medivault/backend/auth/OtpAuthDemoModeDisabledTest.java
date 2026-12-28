package com.medivault.backend.auth;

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

import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * Integration test verifying demoOtp is completely omitted when DEMO_MODE is false.
 */
@Testcontainers
@SpringBootTest
@AutoConfigureMockMvc
class OtpAuthDemoModeDisabledTest {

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
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private OtpRequestRepository otpRequestRepository;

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
		registry.add("DEMO_MODE", () -> "false");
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
	void demoOtpIsAbsentWhenDemoModeIsFalse() throws Exception {
		MvcResult result = mockMvc.perform(post("/api/auth/otp/request")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"mobile\":\"9876543210\"}"))
			.andExpect(status().isOk())
			.andExpect(jsonPath("$.demoOtp").doesNotExist())
			.andReturn();

		assertThat(result.getResponse().getContentAsString()).doesNotContain("demoOtp");
		assertThat(otpRequestRepository.findTopByMobileOrderByCreatedAtDesc("9876543210")).isPresent();
	}

}
