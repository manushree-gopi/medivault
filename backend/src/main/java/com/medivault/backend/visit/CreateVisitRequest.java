package com.medivault.backend.visit;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PastOrPresent;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.List;

/**
 * Validated request DTO for a doctor creating an immutable clinical visit and prescriptions.
 */
public record CreateVisitRequest(
	@NotNull(message = "Invalid request")
	@PastOrPresent(message = "Invalid request")
	LocalDate visitDate,

	@NotBlank(message = "Invalid request")
	@Size(max = 500, message = "Invalid request")
	String chiefComplaint,

	@NotBlank(message = "Invalid request")
	@Size(max = 500, message = "Invalid request")
	String diagnosis,

	@Size(max = 1000, message = "Invalid request")
	String advice,

	@Valid
	VisitVitalsDto vitals,

	@Size(max = 20, message = "Invalid request")
	List<@NotNull(message = "Invalid request") @Valid PrescriptionItemRequest> prescriptions
) {

	@Override
	public String toString() {
		return "CreateVisitRequest[redacted]";
	}

}
