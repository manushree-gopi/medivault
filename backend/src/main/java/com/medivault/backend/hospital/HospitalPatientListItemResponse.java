package com.medivault.backend.hospital;

import com.medivault.backend.profile.ProfileStatus;

import java.time.Instant;

/**
 * Summary DTO representing a patient profile actively linked to a hospital.
 */
public record HospitalPatientListItemResponse(
	String mvId,
	String fullName,
	ProfileStatus status,
	Instant linkedAt
) {

	@Override
	public String toString() {
		return "HospitalPatientListItemResponse[mvId=" + mvId + ", status=" + status + "]";
	}

}
