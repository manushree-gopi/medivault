package com.medivault.backend.hospital;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * REST controller exposing authenticated endpoints for hospital registration, caller memberships,
 * and hospital admin staff management.
 */
@RestController
@RequestMapping("/api/hospitals")
public class HospitalController {

	private final HospitalService hospitalService;

	public HospitalController(HospitalService hospitalService) {
		this.hospitalService = hospitalService;
	}

	/**
	 * Registers a new hospital as PENDING and makes the authenticated caller its active HOSPITAL_ADMIN.
	 */
	@PostMapping
	public ResponseEntity<HospitalResponse> registerHospital(
		@AuthenticationPrincipal Jwt jwt,
		@Valid @RequestBody RegisterHospitalRequest request
	) {
		HospitalResponse response = hospitalService.registerHospital(parseAccountId(jwt), request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * Lists all hospitals where the authenticated caller holds an ACTIVE staff membership.
	 */
	@GetMapping("/mine")
	public List<MyHospitalResponse> listMyHospitals(@AuthenticationPrincipal Jwt jwt) {
		return hospitalService.listMyHospitals(parseAccountId(jwt));
	}

	/**
	 * Adds an active staff member to an ACTIVE hospital on behalf of an ACTIVE HOSPITAL_ADMIN.
	 */
	@PostMapping("/{id}/staff")
	public ResponseEntity<HospitalStaffResponse> addStaff(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID id,
		@Valid @RequestBody AddHospitalStaffRequest request
	) {
		HospitalStaffResponse response = hospitalService.addStaff(parseAccountId(jwt), id, request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * Lists active staff members of an ACTIVE hospital for an ACTIVE HOSPITAL_ADMIN.
	 */
	@GetMapping("/{id}/staff")
	public List<HospitalStaffResponse> listStaff(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return hospitalService.listStaff(parseAccountId(jwt), id);
	}

	/**
	 * Removes a staff member from an ACTIVE hospital while keeping at least one active admin.
	 */
	@DeleteMapping("/{id}/staff/{staffId}")
	public ResponseEntity<Void> removeStaff(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID id,
		@PathVariable UUID staffId
	) {
		hospitalService.removeStaff(parseAccountId(jwt), id, staffId);
		return ResponseEntity.noContent().build();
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
