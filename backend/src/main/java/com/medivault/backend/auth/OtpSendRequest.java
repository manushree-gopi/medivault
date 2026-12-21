package com.medivault.backend.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Request DTO containing the 10-digit mobile number for requesting an OTP.
 */
public record OtpSendRequest(
	@NotBlank(message = "Mobile number is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Mobile number must be exactly 10 digits")
	String mobile
) {
}
