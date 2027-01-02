package com.medivault.backend.hospital;

import com.medivault.backend.profile.Gender;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO returned when hospital staff register a patient, link an existing profile,
 * or encounter an already-registered link at the same hospital.
 */
public record HospitalPatientResponse(
	UUID id,
	String mvId,
	String fullName,
	LocalDate dob,
	Gender gender,
	String status,
	String aadhaarMasked,
	String deskName,
	String hospitalPatientId,
	String linkStatus,
	boolean alreadyRegistered,
	String message
) {

	@Override
	public String toString() {
		return "HospitalPatientResponse[redacted]";
	}

}
