package com.medivault.backend.auth;

/**
 * Response DTO confirming OTP verification and returning issued access and refresh tokens.
 */
public record OtpVerifyResponse(
	boolean verified,
	boolean newAccount,
	String accessToken,
	String refreshToken,
	long expiresInSeconds
) {
}
