package com.medivault.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;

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

}
