package com.medivault.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.annotation.Bean;

import java.time.Clock;

/**
 * Entry point for the MediVault backend Spring Boot application.
 */
@SpringBootApplication
public class BackendApplication {

	/**
	 * Boots the MediVault Spring application context.
	 */
	public static void main(String[] args) {
		SpringApplication.run(BackendApplication.class, args);
	}

	/**
	 * Provides the default UTC system clock for time-sensitive services.
	 */
	@Bean
	public Clock clock() {
		return Clock.systemUTC();
	}

}
