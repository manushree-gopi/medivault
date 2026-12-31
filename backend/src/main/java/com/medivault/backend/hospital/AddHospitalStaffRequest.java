package com.medivault.backend.hospital;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Validated request DTO for adding an active staff member to an active hospital.
 * Requires a 10-digit mobile number, staff full name, hospital role, and optional doctor specialization.
 */
public record AddHospitalStaffRequest(
	@NotBlank(message = "Mobile number is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Mobile number must be exactly 10 digits")
	String mobile,

	@NotBlank(message = "Full name is required")
	@Size(max = 255, message = "Full name must be at most 255 characters")
	String fullName,

	@NotNull(message = "Role is required")
	HospitalRole role,

	@Size(max = 100, message = "Specialization must be at most 100 characters")
	String specialization
) {

	@Override
	public String toString() {
		return "AddHospitalStaffRequest[redacted]";
	}

}
