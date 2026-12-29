package com.medivault.backend.visit;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Response DTO exposing a single prescribed medicine item of a visit.
 */
public record PrescriptionItemResponse(
	UUID id,
	String medicineName,
	String strength,
	BigDecimal morning,
	BigDecimal afternoon,
	BigDecimal night,
	FoodRelation foodRelation,
	int durationDays,
	String notes
) {

	@Override
	public String toString() {
		return "PrescriptionItemResponse[id=" + id + "]";
	}

}
