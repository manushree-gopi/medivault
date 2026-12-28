package com.medivault.backend;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import java.util.List;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Integration test verifying that the Spring context starts against pgvector Postgres and runs Flyway migrations.
 */
@Testcontainers
@SpringBootTest
class BackendApplicationTests {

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
	private JdbcTemplate jdbcTemplate;

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
		registry.add("spring.datasource.url", postgres::getJdbcUrl);
		registry.add("spring.datasource.username", postgres::getUsername);
		registry.add("spring.datasource.password", postgres::getPassword);
		registry.add("AADHAAR_HMAC_SECRET", () -> "test-aadhaar-hmac-secret-do-not-use-in-prod");
		registry.add("JWT_SECRET", () -> "test-jwt-secret-at-least-32-bytes-long");
	}

	@Test
	void contextLoads() {
		Integer appliedMigrations = jdbcTemplate.queryForObject(
			"SELECT COUNT(*) FROM flyway_schema_history WHERE version = '1' AND success = true",
			Integer.class
		);
		assertThat(appliedMigrations).isEqualTo(1);

		List<String> extensions = jdbcTemplate.queryForList(
			"SELECT extname FROM pg_extension WHERE extname IN ('vector', 'pg_trgm')",
			String.class
		);
		assertThat(extensions).containsExactlyInAnyOrder("vector", "pg_trgm");
	}

}
