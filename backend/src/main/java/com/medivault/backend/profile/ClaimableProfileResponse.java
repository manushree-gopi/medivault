package com.medivault.backend.profile;

import java.util.UUID;

/**
 * Minimal response DTO returning only the ID and masked name of a claimable profile.
 */
public record ClaimableProfileResponse(
	UUID id,
	String maskedName
) {
}
