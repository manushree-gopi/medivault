package com.medivault.backend.security;

import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.AutoConfigurations;
import org.springframework.boot.autoconfigure.context.PropertyPlaceholderAutoConfiguration;
import org.springframework.boot.autoconfigure.http.HttpMessageConvertersAutoConfiguration;
import org.springframework.boot.autoconfigure.security.servlet.SecurityAutoConfiguration;
import org.springframework.boot.autoconfigure.web.servlet.WebMvcAutoConfiguration;
import org.springframework.boot.test.context.runner.WebApplicationContextRunner;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Startup validation tests ensuring missing, blank, or short JWT_SECRET fails application startup.
 */
class JwtSecretStartupTest {

	private final WebApplicationContextRunner contextRunner = new WebApplicationContextRunner()
		.withConfiguration(AutoConfigurations.of(
			PropertyPlaceholderAutoConfiguration.class,
			HttpMessageConvertersAutoConfiguration.class,
			WebMvcAutoConfiguration.class,
			SecurityAutoConfiguration.class
		))
		.withUserConfiguration(SecurityConfig.class);

	@Test
	void failsStartupWhenJwtSecretIsMissing() {
		contextRunner
			.withPropertyValues("app.jwt.secret=${JWT_SECRET}")
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void failsStartupWhenJwtSecretIsBlank() {
		contextRunner
			.withPropertyValues(
				"app.jwt.secret=${JWT_SECRET}",
				"JWT_SECRET=                                "
			)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void failsStartupWhenJwtSecretIsShorterThan32Bytes() {
		contextRunner
			.withPropertyValues(
				"app.jwt.secret=${JWT_SECRET}",
				"JWT_SECRET=1234567890123456789012345678901"
			)
			.run(context -> assertThat(context).hasFailed());
	}

	@Test
	void startsWhenJwtSecretIsAtLeast32Bytes() {
		contextRunner
			.withPropertyValues(
				"app.jwt.secret=${JWT_SECRET}",
				"JWT_SECRET=12345678901234567890123456789012"
			)
			.run(context -> {
				assertThat(context).hasNotFailed();
				assertThat(context).hasSingleBean(JwtDecoder.class);
				assertThat(context).hasSingleBean(JwtEncoder.class);
			});
	}

}
