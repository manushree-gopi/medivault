package com.medivault.backend.hospital;

import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST controller exposing super-admin endpoints to list, approve, and reject hospitals.
 * Non-super-admin callers receive 404 across all endpoints.
 */
@RestController
@RequestMapping("/api/admin/hospitals")
public class AdminHospitalController {

	private final HospitalService hospitalService;

	public AdminHospitalController(HospitalService hospitalService) {
		this.hospitalService = hospitalService;
	}

	/**
	 * Lists hospitals optionally filtered by status for super-admin callers.
	 */
	@GetMapping
	public List<HospitalResponse> listHospitals(
		@AuthenticationPrincipal Jwt jwt,
		@RequestParam(required = false) HospitalStatus status
	) {
		return hospitalService.listHospitalsForAdmin(HospitalController.parseAccountId(jwt), status);
	}

	/**
	 * Approves a PENDING hospital and sets its status to ACTIVE for super-admin callers.
	 */
	@PostMapping("/{id}/approve")
	public HospitalResponse approveHospital(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return hospitalService.approveHospital(HospitalController.parseAccountId(jwt), id);
	}

	/**
	 * Rejects a PENDING hospital and sets its status to REJECTED for super-admin callers.
	 */
	@PostMapping("/{id}/reject")
	public HospitalResponse rejectHospital(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return hospitalService.rejectHospital(HospitalController.parseAccountId(jwt), id);
	}

}
