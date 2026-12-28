package com.medivault.backend.hospital;

import java.util.List;

/**
 * Paginated response DTO wrapping hospital-linked patient summary items and page metadata.
 */
public record HospitalPatientPageResponse(
	List<HospitalPatientListItemResponse> content,
	int page,
	int size,
	long totalElements,
	int totalPages
) {
}
