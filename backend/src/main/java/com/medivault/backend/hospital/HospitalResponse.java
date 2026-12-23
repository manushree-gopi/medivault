package com.medivault.backend.hospital;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO representing a hospital's public metadata, approval status, and timestamps.
 * Used when registering hospitals and reviewing hospitals via super-admin endpoints.
 */
public record HospitalResponse(
	UUID id,
	String name,
	String registrationNumber,
	String city,
	HospitalStatus status,
	Instant createdAt,
	Instant decidedAt
) {
}
