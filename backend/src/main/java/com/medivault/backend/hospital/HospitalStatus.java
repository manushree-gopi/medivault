package com.medivault.backend.hospital;

/**
 * Approval lifecycle state of a registered hospital.
 * Starts as PENDING and transitions to ACTIVE or REJECTED via super-admin review.
 */
public enum HospitalStatus {
	PENDING,
	ACTIVE,
	REJECTED
}
