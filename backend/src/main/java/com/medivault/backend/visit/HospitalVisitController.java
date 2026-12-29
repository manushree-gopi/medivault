package com.medivault.backend.visit;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * REST controller exposing immutable hospital visit creation and hospital-scoped clinical listing.
 */
@RestController
@RequestMapping("/api/hospitals/{hospitalId}/patients/{profileId}/visits")
public class HospitalVisitController {

	private final VisitService visitService;

	public HospitalVisitController(VisitService visitService) {
		this.visitService = visitService;
	}

	/**
	 * Creates a clinical visit and optional prescriptions on behalf of an ACTIVE DOCTOR.
	 */
	@PostMapping
	public ResponseEntity<VisitResponse> createVisit(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID hospitalId,
		@PathVariable UUID profileId,
		@Valid @RequestBody CreateVisitRequest request
	) {
		VisitResponse response = visitService.createVisit(
			parseAccountId(jwt),
			hospitalId,
			profileId,
			request
		);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * Lists visits recorded by this hospital for the linked patient on behalf of ACTIVE DOCTOR or NURSE staff.
	 */
	@GetMapping
	public VisitPageResponse listVisits(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID hospitalId,
		@PathVariable UUID profileId,
		@RequestParam(defaultValue = "0") int page,
		@RequestParam(defaultValue = "20") int size
	) {
		return visitService.listHospitalVisits(
			parseAccountId(jwt),
			hospitalId,
			profileId,
			page,
			size
		);
	}

	static UUID parseAccountId(Jwt jwt) {
		if (jwt == null || jwt.getSubject() == null || jwt.getSubject().isBlank()) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token");
		}
		try {
			return UUID.fromString(jwt.getSubject());
		} catch (IllegalArgumentException ex) {
			throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token");
		}
	}

}
