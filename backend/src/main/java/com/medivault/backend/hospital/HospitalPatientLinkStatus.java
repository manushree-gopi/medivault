package com.medivault.backend.hospital;

/**
 * Lifecycle state of a hospital-to-patient link record.
 * Active links allow hospital listing and are superseded only when unlinked.
 */
public enum HospitalPatientLinkStatus {
	ACTIVE,
	UNLINKED
}
