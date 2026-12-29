package com.medivault.backend.hospital;

import com.medivault.backend.profile.ProfileStatus;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary DTO representing a patient profile actively linked to a hospital.
 */
public record HospitalPatientListItemResponse(
	UUID profileId,
	String mvId,
	String fullName,
	ProfileStatus status,
	Instant linkedAt
) {

	@Override
	public String toString() {
		return "HospitalPatientListItemResponse[profileId=" + profileId + ", status=" + status + "]";
	}

}
