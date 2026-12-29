package com.medivault.backend.visit;

import java.util.List;

/**
 * Paginated response DTO wrapping visit records and pagination metadata.
 */
public record VisitPageResponse(
	List<VisitResponse> content,
	int page,
	int size,
	long totalElements,
	int totalPages
) {

	@Override
	public String toString() {
		return "VisitPageResponse[page=" + page + ", size=" + size + ", totalElements=" + totalElements + "]";
	}

}
