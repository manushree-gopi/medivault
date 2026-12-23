package com.medivault.backend.hospital;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/**
 * Validated request DTO for registering a new hospital and its initial admin staff record.
 * Captures the hospital name, unverified registration number, city, and admin display name.
 */
public record RegisterHospitalRequest(
	@NotBlank(message = "Hospital name is required")
	@Size(max = 255, message = "Hospital name must be at most 255 characters")
	String name,

	@NotBlank(message = "Registration number is required")
	@Size(max = 255, message = "Registration number must be at most 255 characters")
	String registrationNumber,

	@NotBlank(message = "City is required")
	@Size(max = 255, message = "City must be at most 255 characters")
	String city,

	@NotBlank(message = "Admin name is required")
	@Size(max = 255, message = "Admin name must be at most 255 characters")
	String adminName
) {
}
