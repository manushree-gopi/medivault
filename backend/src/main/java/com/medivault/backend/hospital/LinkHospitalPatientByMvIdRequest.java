package com.medivault.backend.hospital;

import com.medivault.backend.profile.Gender;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Validated request DTO for linking an existing profile without Aadhaar by MV-ID, DOB, gender, and desk name.
 */
public record LinkHospitalPatientByMvIdRequest(
	@NotBlank(message = "MediVault ID is required")
	@Size(max = 64, message = "MediVault ID must be at most 64 characters")
	String mvId,

	@NotNull(message = "Date of birth is required")
	@PastOrPresent(message = "Date of birth cannot be in the future")
	LocalDate dob,

	@NotNull(message = "Gender is required")
	Gender gender,

	@NotBlank(message = "Desk name is required")
	@Size(max = 255, message = "Desk name must be at most 255 characters")
	String deskName
) {

	@Override
	public String toString() {
		return "LinkHospitalPatientByMvIdRequest[redacted]";
	}

}
