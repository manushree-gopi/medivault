package com.medivault.backend.profile;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.HexFormat;

/**
 * Validates AADHAAR_HMAC_SECRET at startup, hashes 12-digit Aadhaar numbers with HMAC-SHA256,
 * and formats stored last-four digits for display.
 */
@Service
public class AadhaarHmacService {

	private static final String HMAC_ALGORITHM = "HmacSHA256";

	private final byte[] secretBytes;

	public AadhaarHmacService(@Value("${app.aadhaar.hmac-secret}") String hmacSecret) {
		if (hmacSecret == null || hmacSecret.isBlank()) {
			throw new IllegalStateException("AADHAAR_HMAC_SECRET environment variable must be configured");
		}
		this.secretBytes = hmacSecret.getBytes(StandardCharsets.UTF_8);
	}

	/**
	 * Computes the lowercase hex HMAC-SHA256 digest of a 12-digit Aadhaar number.
	 */
	public String hash(String aadhaar) {
		if (aadhaar == null || !aadhaar.matches("^[0-9]{12}$")) {
			throw new IllegalArgumentException("Aadhaar must be exactly 12 digits");
		}
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
			byte[] digest = mac.doFinal(aadhaar.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to compute Aadhaar HMAC", ex);
		}
	}

	/**
	 * Formats stored last-4 digits as "XXXX XXXX 1234", or returns null when absent.
	 */
	public String maskLast4(String aadhaarLast4) {
		if (aadhaarLast4 == null || aadhaarLast4.isBlank()) {
			return null;
		}
		return "XXXX XXXX " + aadhaarLast4;
	}

}
