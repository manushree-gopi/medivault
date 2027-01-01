package com.medivault.backend.hospital;

import java.time.Instant;
import java.util.UUID;

/**
 * Summary DTO representing a patient profile actively linked to a hospital.
 */
public record HospitalPatientListItemResponse(
	UUID profileId,
	String mvId,
	String fullName,
	String status,
	Instant linkedAt,
	String deskName,
	String hospitalPatientId
) {

	@Override
	public String toString() {
		return "HospitalPatientListItemResponse[profileId=" + profileId + ", status=" + status + "]";
	}

}
