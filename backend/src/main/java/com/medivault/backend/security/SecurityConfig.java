package com.medivault.backend.security;

import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtClaimValidator;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.security.web.SecurityFilterChain;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Objects;
import java.util.UUID;

/**
 * Spring Security configuration enforcing stateless JWT bearer authentication and HS256 token key validation.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	private static final int MIN_JWT_SECRET_BYTES = 32;
	private static final String HMAC_SHA256_ALGORITHM = "HmacSHA256";

	/**
	 * Configures a stateless filter chain with JWT resource server authentication and explicit public endpoints.
	 */
	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		return http
			// Stateless REST API authenticating via Bearer JWTs without session cookies, so CSRF protection is disabled.
			.csrf(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(
					"/api/hello",
					"/actuator/health",
					"/api/auth/otp/request",
					"/api/auth/otp/verify",
					"/api/auth/refresh",
					"/api/auth/logout"
				).permitAll()
				.anyRequest().authenticated()
			)
			.oauth2ResourceServer(oauth2 -> oauth2.jwt(Customizer.withDefaults()))
			.build();
	}

	/**
	 * Builds the HS256 JWT decoder after verifying the configured secret is at least 32 bytes.
	 */
	@Bean
	public JwtDecoder jwtDecoder(@Value("${app.jwt.secret}") String jwtSecret) {
		SecretKey secretKey = parseJwtSecretKey(jwtSecret);
		NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(secretKey)
			.macAlgorithm(MacAlgorithm.HS256)
			.build();
		OAuth2TokenValidator<Jwt> validator = new DelegatingOAuth2TokenValidator<>(
			new JwtTimestampValidator(Duration.ZERO),
			new JwtClaimValidator<>("exp", Objects::nonNull),
			new JwtClaimValidator<String>("sub", SecurityConfig::isValidUuid)
		);
		decoder.setJwtValidator(validator);
		return decoder;
	}

	/**
	 * Builds the HS256 JWT encoder using the validated HMAC secret key.
	 */
	@Bean
	public JwtEncoder jwtEncoder(@Value("${app.jwt.secret}") String jwtSecret) {
		SecretKey secretKey = parseJwtSecretKey(jwtSecret);
		return new NimbusJwtEncoder(new ImmutableSecret<>(secretKey));
	}

	private static SecretKey parseJwtSecretKey(String jwtSecret) {
		if (jwtSecret == null || jwtSecret.isBlank()) {
			throw new IllegalStateException("JWT_SECRET environment variable must be configured");
		}
		byte[] secretBytes = jwtSecret.getBytes(StandardCharsets.UTF_8);
		if (secretBytes.length < MIN_JWT_SECRET_BYTES) {
			throw new IllegalStateException("JWT_SECRET must be at least 32 bytes");
		}
		return new SecretKeySpec(secretBytes, HMAC_SHA256_ALGORITHM);
	}

	private static boolean isValidUuid(String subject) {
		if (subject == null || subject.isBlank()) {
			return false;
		}
		try {
			UUID.fromString(subject);
			return true;
		} catch (IllegalArgumentException ex) {
			return false;
		}
	}

}
