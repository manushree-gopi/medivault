package com.medivault.backend.profile;

import jakarta.validation.constraints.NotNull;

import java.time.LocalDate;

/**
 * Validated request DTO carrying the date of birth required to claim an unclaimed profile.
 */
public record ClaimProfileRequest(
	@NotNull(message = "Date of birth is required")
	LocalDate dob
) {

	@Override
	public String toString() {
		return "ClaimProfileRequest[redacted]";
	}

}
