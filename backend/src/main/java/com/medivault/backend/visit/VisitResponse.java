package com.medivault.backend.visit;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Response DTO representing a hospital-verified clinical visit with vitals and prescriptions.
 */
public record VisitResponse(
	UUID id,
	UUID hospitalId,
	String hospitalName,
	UUID profileId,
	String doctorName,
	String doctorSpecialization,
	LocalDate visitDate,
	String chiefComplaint,
	String diagnosis,
	String advice,
	VisitVitalsDto vitals,
	List<PrescriptionItemResponse> prescriptions,
	String source,
	Instant createdAt
) {

	@Override
	public String toString() {
		return "VisitResponse[id=" + id + ", hospitalId=" + hospitalId + ", profileId=" + profileId + "]";
	}

}
