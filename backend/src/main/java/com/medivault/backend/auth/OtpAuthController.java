package com.medivault.backend.auth;

import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing mobile OTP request and verification endpoints.
 */
@RestController
@RequestMapping("/api/auth/otp")
public class OtpAuthController {

	private final OtpAuthService otpAuthService;

	public OtpAuthController(OtpAuthService otpAuthService) {
		this.otpAuthService = otpAuthService;
	}

	/**
	 * Issues an OTP for a valid 10-digit mobile number.
	 */
	@PostMapping("/request")
	public OtpSendResponse requestOtp(@Valid @RequestBody OtpSendRequest request) {
		return otpAuthService.requestOtp(request.mobile());
	}

	/**
	 * Verifies an OTP for a mobile number and records account login.
	 */
	@PostMapping("/verify")
	public OtpVerifyResponse verifyOtp(@Valid @RequestBody OtpVerifyRequest request) {
		return otpAuthService.verifyOtp(request.mobile(), request.otp());
	}

}
