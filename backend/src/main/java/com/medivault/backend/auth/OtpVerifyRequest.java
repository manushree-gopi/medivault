package com.medivault.backend.auth;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Request DTO carrying the 10-digit mobile number and 6-digit OTP to verify.
 */
public record OtpVerifyRequest(
	@NotBlank(message = "Mobile number is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Mobile number must be exactly 10 digits")
	String mobile,
	@NotBlank(message = "OTP is required")
	@Pattern(regexp = "^[0-9]{6}$", message = "OTP must be exactly 6 digits")
	String otp
) {
}
