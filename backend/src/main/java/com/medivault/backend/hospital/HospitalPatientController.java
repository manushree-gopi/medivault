package com.medivault.backend.hospital;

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

import java.util.UUID;

/**
 * REST controller exposing hospital front-desk endpoints to register and list hospital-linked patients.
 */
@RestController
@RequestMapping("/api/hospitals/{hospitalId}/patients")
public class HospitalPatientController {

	private final HospitalPatientService hospitalPatientService;

	public HospitalPatientController(HospitalPatientService hospitalPatientService) {
		this.hospitalPatientService = hospitalPatientService;
	}

	/**
	 * Registers a patient profile or links an existing profile on behalf of active FRONT_DESK or HOSPITAL_ADMIN staff.
	 */
	@PostMapping
	public ResponseEntity<HospitalPatientResponse> createPatient(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID hospitalId,
		@Valid @RequestBody CreateHospitalPatientRequest request
	) {
		HospitalPatientResponse response = hospitalPatientService.createPatient(
			HospitalController.parseAccountId(jwt),
			hospitalId,
			request
		);
		HttpStatus status = response.alreadyRegistered() ? HttpStatus.OK : HttpStatus.CREATED;
		return ResponseEntity.status(status).body(response);
	}

	/**
	 * Links an existing profile without Aadhaar to the hospital by MV-ID, DOB, and gender.
	 */
	@PostMapping("/link")
	public ResponseEntity<HospitalPatientResponse> linkPatientByMvId(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID hospitalId,
		@Valid @RequestBody LinkHospitalPatientByMvIdRequest request
	) {
		HospitalPatientResponse response = hospitalPatientService.linkPatientByMvId(
			HospitalController.parseAccountId(jwt),
			hospitalId,
			request
		);
		HttpStatus status = response.alreadyRegistered() ? HttpStatus.OK : HttpStatus.CREATED;
		return ResponseEntity.status(status).body(response);
	}

	/**
	 * Lists patients actively linked to the hospital with bounded pagination.
	 */
	@GetMapping
	public HospitalPatientPageResponse listPatients(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID hospitalId,
		@RequestParam(defaultValue = "0") int page,
		@RequestParam(defaultValue = "20") int size
	) {
		return hospitalPatientService.listPatients(
			HospitalController.parseAccountId(jwt),
			hospitalId,
			page,
			size
		);
	}

}
