package com.medivault.backend.hospital;

/**
 * Employment access status for a hospital staff membership record.
 * Transitions from ACTIVE to REMOVED when a staff member is deactivated.
 */
public enum HospitalStaffStatus {
	ACTIVE,
	REMOVED
}
