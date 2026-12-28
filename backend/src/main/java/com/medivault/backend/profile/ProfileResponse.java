package com.medivault.backend.profile;

import com.medivault.backend.access.AccessRole;

import java.time.LocalDate;
import java.util.UUID;

/**
 * Response DTO representing a patient profile along with the caller's role and masked Aadhaar.
 */
public record ProfileResponse(
	UUID id,
	String mvId,
	String fullName,
	LocalDate dob,
	Gender gender,
	String relation,
	ProfileStatus status,
	AccessRole role,
	String aadhaarMasked
) {

	@Override
	public String toString() {
		return "ProfileResponse[id=" + id + ", mvId=" + mvId + "]";
	}

}
