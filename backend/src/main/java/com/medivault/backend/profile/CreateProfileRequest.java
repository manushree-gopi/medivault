package com.medivault.backend.profile;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;

/**
 * Validated request DTO for creating a patient profile under the authenticated account.
 */
public record CreateProfileRequest(
	@NotBlank(message = "Full name is required")
	@Size(max = 255, message = "Full name must be at most 255 characters")
	String fullName,

	@NotNull(message = "Date of birth is required")
	@PastOrPresent(message = "Date of birth cannot be in the future")
	LocalDate dob,

	@NotNull(message = "Gender is required")
	Gender gender,

	@Size(max = 50, message = "Relation must be at most 50 characters")
	String relation,

	@Pattern(regexp = "^[0-9]{10}$", message = "Contact mobile must be exactly 10 digits")
	String contactMobile,

	@Pattern(regexp = "^[0-9]{12}$", message = "Aadhaar must be exactly 12 digits")
	String aadhaar
) {

	@Override
	public String toString() {
		return "CreateProfileRequest[redacted]";
	}

}
