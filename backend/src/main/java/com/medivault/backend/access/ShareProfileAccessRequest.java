package com.medivault.backend.access;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/**
 * Validated request DTO for sharing a profile with a 10-digit mobile number and initial permissions.
 */
public record ShareProfileAccessRequest(
	@NotBlank(message = "Mobile number is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Mobile number must be exactly 10 digits")
	String mobile,

	Boolean canView,

	Boolean canDownload,

	Boolean canGenerateQr
) {

	@Override
	public String toString() {
		return "ShareProfileAccessRequest[redacted]";
	}

}
