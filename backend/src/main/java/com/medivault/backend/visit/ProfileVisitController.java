package com.medivault.backend.visit;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/**
 * REST controller exposing patient-side paged clinical visits across all hospitals.
 */
@RestController
@RequestMapping("/api/profiles/{profileId}/visits")
public class ProfileVisitController {

	private final VisitService visitService;

	public ProfileVisitController(VisitService visitService) {
		this.visitService = visitService;
	}

	/**
	 * Lists visits across all hospitals for a profile on which the caller holds active access.
	 */
	@GetMapping
	public VisitPageResponse listVisits(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID profileId,
		@RequestParam(defaultValue = "0") int page,
		@RequestParam(defaultValue = "20") int size
	) {
		return visitService.listPatientVisits(
			HospitalVisitController.parseAccountId(jwt),
			profileId,
			page,
			size
		);
	}

}
