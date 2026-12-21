package com.medivault.backend.auth;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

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

	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<Map<String, String>> handleStatusException(ResponseStatusException ex) {
		String reason = ex.getReason() != null ? ex.getReason() : "Request failed";
		return ResponseEntity.status(ex.getStatusCode()).body(Map.of("error", reason));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<Map<String, String>> handleValidationException(MethodArgumentNotValidException ex) {
		String message = ex.getBindingResult().getFieldErrors().stream()
			.findFirst()
			.map(err -> err.getDefaultMessage() != null ? err.getDefaultMessage() : "Invalid request")
			.orElse("Invalid request");
		return ResponseEntity.badRequest().body(Map.of("error", message));
	}

}
