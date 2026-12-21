package com.medivault.backend.profile;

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
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * REST controller exposing authenticated endpoints for creating, listing, reading, and claiming profiles.
 */
@RestController
@RequestMapping("/api/profiles")
public class ProfileController {

	private final ProfileService profileService;

	public ProfileController(ProfileService profileService) {
		this.profileService = profileService;
	}

	/**
	 * Creates an active patient profile owned by the authenticated caller.
	 */
	@PostMapping
	public ResponseEntity<ProfileResponse> createProfile(
		@AuthenticationPrincipal Jwt jwt,
		@Valid @RequestBody CreateProfileRequest request
	) {
		ProfileResponse response = profileService.createProfile(parseAccountId(jwt), request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * Lists all profiles where the authenticated caller holds an active access grant.
	 */
	@GetMapping
	public List<ProfileResponse> listProfiles(@AuthenticationPrincipal Jwt jwt) {
		return profileService.listProfiles(parseAccountId(jwt));
	}

	/**
	 * Lists unclaimed profiles matching the caller's mobile number with masked names only.
	 */
	@GetMapping("/claimable")
	public List<ClaimableProfileResponse> listClaimableProfiles(@AuthenticationPrincipal Jwt jwt) {
		return profileService.listClaimableProfiles(parseAccountId(jwt));
	}

	/**
	 * Returns a single profile when the caller has active access, or 404 otherwise.
	 */
	@GetMapping("/{id}")
	public ProfileResponse getProfile(@AuthenticationPrincipal Jwt jwt, @PathVariable UUID id) {
		return profileService.getProfile(parseAccountId(jwt), id);
	}

	/**
	 * Claims an unclaimed profile for the caller after verifying the date of birth.
	 */
	@PostMapping("/{id}/claim")
	public ProfileResponse claimProfile(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID id,
		@Valid @RequestBody ClaimProfileRequest request
	) {
		return profileService.claimProfile(parseAccountId(jwt), id, request);
	}

	private static UUID parseAccountId(Jwt jwt) {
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
