package com.medivault.backend.access;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO returned when an invited account accepts a pending access grant, omitting sharer-only labels.
 */
public record AcceptInviteResponse(
	UUID id,
	UUID profileId,
	String mobileMasked,
	AccessRole role,
	AccessStatus status,
	boolean canView,
	boolean canDownload,
	boolean canGenerateQr,
	Instant grantedAt
) {

	@Override
	public String toString() {
		return "AcceptInviteResponse[id=" + id
			+ ", profileId=" + profileId
			+ ", role=" + role
			+ ", status=" + status + "]";
	}

}
