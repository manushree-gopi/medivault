package com.medivault.backend.access;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Validated request DTO for sharing a profile with a 10-digit mobile number, permissions, and optional labels.
 */
public record ShareProfileAccessRequest(
	@NotBlank(message = "Mobile number is required")
	@Pattern(regexp = "^[0-9]{10}$", message = "Mobile number must be exactly 10 digits")
	String mobile,

	Boolean canView,

	Boolean canDownload,

	Boolean canGenerateQr,

	@Size(max = 100, message = "Name must be at most 100 characters")
	String sharedName,

	ShareRelation sharedRelation
) {

	public ShareProfileAccessRequest {
		if (sharedName != null) {
			String trimmed = sharedName.trim();
			sharedName = trimmed.isEmpty() ? null : trimmed;
		}
	}

	@Override
	public String toString() {
		return "ShareProfileAccessRequest[redacted]";
	}

}
