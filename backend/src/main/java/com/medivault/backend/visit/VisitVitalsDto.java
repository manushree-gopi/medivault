package com.medivault.backend.visit;

import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;

import java.math.BigDecimal;

/**
 * Validated DTO carrying optional physiological vitals recorded during a visit.
 */
public record VisitVitalsDto(
	@Min(value = 50, message = "Invalid request")
	@Max(value = 260, message = "Invalid request")
	Integer bpSystolic,

	@Min(value = 30, message = "Invalid request")
	@Max(value = 160, message = "Invalid request")
	Integer bpDiastolic,

	@Min(value = 20, message = "Invalid request")
	@Max(value = 250, message = "Invalid request")
	Integer pulse,

	@DecimalMin(value = "30.0", message = "Invalid request")
	@DecimalMax(value = "45.0", message = "Invalid request")
	BigDecimal temperatureC,

	@DecimalMin(value = "1.0", message = "Invalid request")
	@DecimalMax(value = "400.0", message = "Invalid request")
	BigDecimal weightKg,

	@Min(value = 50, message = "Invalid request")
	@Max(value = 100, message = "Invalid request")
	Integer spo2
) {

	@Override
	public String toString() {
		return "VisitVitalsDto[redacted]";
	}

}
