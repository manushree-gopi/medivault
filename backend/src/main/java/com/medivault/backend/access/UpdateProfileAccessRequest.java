package com.medivault.backend.access;

import com.fasterxml.jackson.annotation.JsonIgnore;
import jakarta.validation.constraints.AssertTrue;

/**
 * Validated request DTO for updating view, download, and emergency QR permissions on an access grant.
 */
public record UpdateProfileAccessRequest(
	Boolean canView,

	Boolean canDownload,

	Boolean canGenerateQr
) {

	@JsonIgnore
	@AssertTrue(message = "At least one permission must be provided")
	public boolean isAnyPermissionProvided() {
		return canView != null || canDownload != null || canGenerateQr != null;
	}

	@Override
	public String toString() {
		return "UpdateProfileAccessRequest[canView=" + canView
			+ ", canDownload=" + canDownload
			+ ", canGenerateQr=" + canGenerateQr + "]";
	}

}
