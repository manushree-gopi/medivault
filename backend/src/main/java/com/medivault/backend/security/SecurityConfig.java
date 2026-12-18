package com.medivault.backend.security;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.web.SecurityFilterChain;

/**
 * Spring Security configuration restricting HTTP access to public health and hello endpoints.
 */
@Configuration
@EnableWebSecurity
public class SecurityConfig {

	/**
	 * Configures a stateless filter chain permitting only /api/hello and /actuator/health.
	 */
	@Bean
	public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
		return http
			// Stateless REST API without browser session cookies, so CSRF protection is not needed.
			.csrf(AbstractHttpConfigurer::disable)
			.sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
			.authorizeHttpRequests(auth -> auth
				.requestMatchers("/api/hello", "/actuator/health").permitAll()
				.anyRequest().denyAll()
			)
			.build();
	}

}
