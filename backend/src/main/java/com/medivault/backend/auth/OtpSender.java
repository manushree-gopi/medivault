package com.medivault.backend.auth;

/**
 * Abstraction for delivering generated OTP codes to a user's mobile number.
 */
public interface OtpSender {

	void sendOtp(String mobile, String otp);

}
