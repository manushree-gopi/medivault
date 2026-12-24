package com.medivault.backend.profile;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup validation tests ensuring missing or blank AADHAAR_HMAC_SECRET fails application startup.
 */
class AadhaarHmacSecretStartupTest {

	private final ApplicationContextRunner contextRunner = new ApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(PropertyPlaceholderAutoConfiguration.class))
		.withUserConfiguration(AadhaarHmacService.class);

	@Test
	void failsStartupWhenAadhaarHmacSecretIsMissing() {
		contextRunner
			.withPropertyValues("app.aadhaar.hmac-secret=${AADHAAR_HMAC_SECRET}")
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void failsStartupWhenAadhaarHmacSecretIsBlank() {
		contextRunner
			.withPropertyValues(
				"app.aadhaar.hmac-secret=${AADHAAR_HMAC_SECRET}",
				"AADHAAR_HMAC_SECRET=   "
			)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void startsWhenAadhaarHmacSecretIsConfigured() {
		contextRunner
			.withPropertyValues(
				"app.aadhaar.hmac-secret=${AADHAAR_HMAC_SECRET}",
				"AADHAAR_HMAC_SECRET=test-aadhaar-hmac-secret"
			)
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(AadhaarHmacService.class);
				AadhaarHmacService service = context.getBean(AadhaarHmacService.class);
				String hash = service.hash("123456789012");
				assertThat(hash)
					.hasSize(64)
					.matches("^[0-9a-f]{64}$");
				assertThat(service.matchesHash("123456789012", hash)).isTrue();
				assertThat(service.matchesHash("123456789013", hash)).isFalse();
				assertThat(service.matchesHash(null, hash)).isFalse();
				assertThat(service.matchesHash("12345", hash)).isFalse();
				assertThat(service.maskLast4("9012")).isEqualTo("XXXX XXXX 9012");
			});
	}

}
