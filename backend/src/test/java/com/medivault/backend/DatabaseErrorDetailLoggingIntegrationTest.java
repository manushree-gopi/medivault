package com.medivault.backend;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.zaxxer.hikari.HikariDataSource;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.utility.DockerImageName;

import javax.sql.DataSource;
import java.sql.SQLException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.TimeZone;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;

/**
 * Integration test verifying PostgreSQL constraint violation logs and exception chains
 * preserve constraint names without exposing sensitive column values such as mobile numbers.
 */
@Testcontainers
@SpringBootTest
@ExtendWith(OutputCaptureExtension.class)
class DatabaseErrorDetailLoggingIntegrationTest {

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
	private DataSource dataSource;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private AccountRepository accountRepository;

	@AfterAll
	static void restoreTimeZone() {
		TimeZone.setDefault(ORIGINAL_TIME_ZONE);
	}

	@DynamicPropertySource
	static void configureDatasource(DynamicPropertyRegistry registry) {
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
	void duplicateMobileIsRejectedAndConstraintIsLoggedWithoutExposingMobile(CapturedOutput output) {
		assertThat(dataSource).isInstanceOf(HikariDataSource.class);

		String fictionalMobile = "9000123456";
		Account first = new Account();
		first.setMobile(fictionalMobile);
		accountRepository.saveAndFlush(first);

		int logsBeforeDuplicate = output.getAll().length();

		Account duplicate = new Account();
		duplicate.setMobile(fictionalMobile);

		Throwable thrown = catchThrowable(() -> accountRepository.saveAndFlush(duplicate));

		assertThat(thrown).isInstanceOf(DataIntegrityViolationException.class);
		assertThat(accountRepository.count()).isEqualTo(1L);

		String duplicateLogs = output.getAll().substring(logsBeforeDuplicate);
		assertThat(duplicateLogs).contains("uk_accounts_mobile");
		assertThat(output.getAll()).doesNotContain(fictionalMobile);
		assertThat(collectExceptionMessages(thrown))
			.isNotEmpty()
			.anySatisfy(message -> assertThat(message).contains("uk_accounts_mobile"))
			.allSatisfy(message -> assertThat(message).doesNotContain(fictionalMobile));
	}

	private static List<String> collectExceptionMessages(Throwable root) {
		List<String> messages = new ArrayList<>();
		Set<Throwable> visited = Collections.newSetFromMap(new IdentityHashMap<>());
		Deque<Throwable> queue = new ArrayDeque<>();
		queue.add(root);

		while (!queue.isEmpty()) {
			Throwable current = queue.removeFirst();
			if (!visited.add(current)) {
				continue;
			}
			if (current.getMessage() != null) {
				messages.add(current.getMessage());
			}
			if (current.getLocalizedMessage() != null) {
				messages.add(current.getLocalizedMessage());
			}
			if (current.getCause() != null) {
				queue.add(current.getCause());
			}
			if (current instanceof SQLException sqlException && sqlException.getNextException() != null) {
				queue.add(sqlException.getNextException());
			}
			Collections.addAll(queue, current.getSuppressed());
		}
		return messages;
	}

}
