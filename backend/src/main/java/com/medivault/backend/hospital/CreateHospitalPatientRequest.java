package com.medivault.backend.hospital;

import com.medivault.backend.profile.Gender;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Validated request DTO for hospital staff creating an unclaimed patient profile.
 */
public record CreateHospitalPatientRequest(
	@NotBlank(message = "Full name is required")
	@Size(max = 255, message = "Full name must be at most 255 characters")
	String fullName,

	@NotNull(message = "Date of birth is required")
	@PastOrPresent(message = "Date of birth cannot be in the future")
	LocalDate dob,

	@NotNull(message = "Gender is required")
	Gender gender,

	@NotBlank(message = "Contact mobile is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Contact mobile must be exactly 10 digits")
	String contactMobile,

	@NotBlank(message = "Demo Aadhaar is required")
	@Pattern(regexp = "^(\\s*|[0-9]{12})$", message = "Aadhaar must be exactly 12 digits")
	String aadhaar
) {

	@Override
	public String toString() {
		return "CreateHospitalPatientRequest[redacted]";
	}

}
