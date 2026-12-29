package com.medivault.backend.visit;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/**
 * Validated request DTO representing a single prescribed medicine item within a visit.
 */
public record PrescriptionItemRequest(
	@NotBlank(message = "Invalid request")
	@Size(max = 120, message = "Invalid request")
	String medicineName,

	@Size(max = 40, message = "Invalid request")
	String strength,

	@DecimalMin(value = "0", message = "Invalid request")
	@DecimalMax(value = "4", message = "Invalid request")
	BigDecimal morning,

	@DecimalMin(value = "0", message = "Invalid request")
	@DecimalMax(value = "4", message = "Invalid request")
	BigDecimal afternoon,

	@DecimalMin(value = "0", message = "Invalid request")
	@DecimalMax(value = "4", message = "Invalid request")
	BigDecimal night,

	FoodRelation foodRelation,

	@NotNull(message = "Invalid request")
	@Min(value = 1, message = "Invalid request")
	@Max(value = 365, message = "Invalid request")
	Integer durationDays,

	@Size(max = 200, message = "Invalid request")
	String notes
) {

	@Override
	public String toString() {
		return "PrescriptionItemRequest[redacted]";
	}

}
