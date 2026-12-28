package com.medivault.backend.auth;

import org.springframework.stereotype.Component;

/**
 * No-op OTP sender used in demo and local mode without sending an actual SMS.
 */
@Component
public class DemoOtpSender implements OtpSender {

	@Override
	public void sendOtp(String mobile, String otp) {
		// Intentionally does not send anything or log sensitive data.
	}

}
