package com.medivault.backend.auth;

/**
 * Response DTO confirming OTP verification and whether a new account was created.
 */
public record OtpVerifyResponse(boolean verified, boolean newAccount) {
}
