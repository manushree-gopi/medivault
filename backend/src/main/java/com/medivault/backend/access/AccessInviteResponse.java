package com.medivault.backend.access;

import java.time.Instant;
import java.util.UUID;

/**
 * Minimal response DTO for a pending profile share invite showing only the profile name, permissions, and date.
 */
public record AccessInviteResponse(
	UUID id,
	String profileFullName,
	boolean canView,
	boolean canDownload,
	boolean canGenerateQr,
	Instant grantedAt
) {

	@Override
	public String toString() {
		return "AccessInviteResponse[id=" + id + "]";
	}

}
