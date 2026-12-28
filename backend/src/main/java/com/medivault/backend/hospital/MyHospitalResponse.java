package com.medivault.backend.hospital;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO summarizing a hospital where the authenticated caller holds active staff access.
 * Includes the hospital status alongside the caller's role in that hospital.
 */
public record MyHospitalResponse(
	UUID id,
	String name,
	String registrationNumber,
	String city,
	HospitalStatus status,
	HospitalRole role,
	Instant createdAt
) {
}
