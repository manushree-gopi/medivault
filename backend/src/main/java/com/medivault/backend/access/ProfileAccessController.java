package com.medivault.backend.access;

import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.List;
import java.util.UUID;

/**
 * REST controller exposing OWNER/GUARDIAN endpoints to share profiles and manage family access grants.
 */
@RestController
@RequestMapping("/api/profiles/{profileId}/access")
public class ProfileAccessController {

	private final ProfileAccessService profileAccessService;

	public ProfileAccessController(ProfileAccessService profileAccessService) {
		this.profileAccessService = profileAccessService;
	}

	/**
	 * Shares a profile with a mobile number as a PENDING FAMILY grant.
	 */
	@PostMapping
	public ResponseEntity<ProfileAccessResponse> shareAccess(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID profileId,
		@Valid @RequestBody ShareProfileAccessRequest request
	) {
		ProfileAccessResponse response = profileAccessService.shareAccess(parseAccountId(jwt), profileId, request);
		return ResponseEntity.status(HttpStatus.CREATED).body(response);
	}

	/**
	 * Lists PENDING and ACTIVE access grants for a profile.
	 */
	@GetMapping
	public List<ProfileAccessResponse> listAccessGrants(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID profileId
	) {
		return profileAccessService.listAccessGrants(parseAccountId(jwt), profileId);
	}

	/**
	 * Updates permissions on a non-OWNER PENDING or ACTIVE access grant.
	 */
	@PatchMapping("/{accessId}")
	public ProfileAccessResponse updatePermissions(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID profileId,
		@PathVariable UUID accessId,
		@Valid @RequestBody UpdateProfileAccessRequest request
	) {
		return profileAccessService.updatePermissions(parseAccountId(jwt), profileId, accessId, request);
	}

	/**
	 * Cancels a PENDING invite or revokes an ACTIVE non-OWNER access grant.
	 */
	@DeleteMapping("/{accessId}")
	public ResponseEntity<Void> revokeOrCancelAccess(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID profileId,
		@PathVariable UUID accessId
	) {
		profileAccessService.revokeOrCancelAccess(parseAccountId(jwt), profileId, accessId);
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
