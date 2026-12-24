package com.medivault.backend.hospital;

import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.ProfileStatus;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO returned when hospital staff create an unclaimed patient profile.
 */
public record HospitalPatientResponse(
	UUID id,
	String mvId,
	String fullName,
	LocalDate dob,
	Gender gender,
	ProfileStatus status,
	String aadhaarMasked
) {

	@Override
	public String toString() {
		return "HospitalPatientResponse[id=" + id + ", mvId=" + mvId + "]";
	}

}
