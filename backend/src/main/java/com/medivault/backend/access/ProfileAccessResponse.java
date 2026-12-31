package com.medivault.backend.access;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO representing a family or guardian access grant with a masked mobile number and optional share labels.
 */
public record ProfileAccessResponse(
	UUID id,
	UUID profileId,
	String mobileMasked,
	AccessRole role,
	AccessStatus status,
	boolean canView,
	boolean canDownload,
	boolean canGenerateQr,
	String sharedName,
	ShareRelation sharedRelation,
	Instant grantedAt
) {

	@Override
	public String toString() {
		return "ProfileAccessResponse[id=" + id
			+ ", profileId=" + profileId
			+ ", role=" + role
			+ ", status=" + status + "]";
	}

}
