package com.medivault.backend.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Spring Security configuration restricting HTTP access to public endpoints and OTP auth routes.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	/**
	 * Configures a stateless filter chain permitting health, hello, and OTP endpoints with CSRF disabled on /api/**.
	 */
	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		return http
			// Stateless REST API under /api/** does not use session cookies, so CSRF protection is disabled there.
			.csrf(csrf -> csrf.ignoringRequestMatchers("/api/**"))
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers(
					"/api/hello",
					"/actuator/health",
					"/api/auth/otp/request",
					"/api/auth/otp/verify"
				).permitAll()
				.anyRequest().denyAll()
			)
			.build();
	}

}
