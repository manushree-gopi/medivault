package com.medivault.backend.auth;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Response DTO returned after generating an OTP, omitting demoOtp when demo mode is off.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record OtpSendResponse(String message, long expiresInSeconds, String demoOtp) {
}
