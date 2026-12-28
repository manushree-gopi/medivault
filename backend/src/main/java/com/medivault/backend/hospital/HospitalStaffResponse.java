package com.medivault.backend.hospital;

import java.time.Instant;
import java.util.UUID;

/**
 * Response DTO representing an active hospital staff member with a masked mobile number.
 * Exposes staff membership identifiers, role, status, and lifecycle timestamps without raw mobile PII.
 */
public record HospitalStaffResponse(
	UUID id,
	UUID hospitalId,
	UUID accountId,
	String fullName,
	HospitalRole role,
	HospitalStaffStatus status,
	String mobileMasked,
	Instant createdAt,
	Instant removedAt
) {
}
