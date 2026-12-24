package com.medivault.backend.profile;

/**
 * Minimal response DTO returning only the masked name of a claimable profile.
 */
public record ClaimableProfileResponse(
	String maskedName
) {
}
