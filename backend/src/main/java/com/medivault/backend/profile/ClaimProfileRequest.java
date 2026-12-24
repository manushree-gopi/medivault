package com.medivault.backend.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Validated request DTO carrying MV-ID, date of birth, and optional Aadhaar to claim an unclaimed profile.
 */
public record ClaimProfileRequest(
	@NotBlank(message = "MediVault ID is required")
	@Size(max = 64, message = "MediVault ID must be at most 64 characters")
	String mvId,

	@NotNull(message = "Date of birth is required")
	LocalDate dob,

	@Size(max = 64, message = "Aadhaar must be at most 64 characters")
	String aadhaar
) {

	@Override
	public String toString() {
		return "ClaimProfileRequest[redacted]";
	}

}
