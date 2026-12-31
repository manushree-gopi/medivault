package com.medivault.backend.access;

import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/**
 * REST controller exposing endpoints for a caller to view, accept, or decline pending family access invites.
 */
@RestController
@RequestMapping("/api/access/invites")
public class AccessInviteController {

	private final ProfileAccessService profileAccessService;

	public AccessInviteController(ProfileAccessService profileAccessService) {
		this.profileAccessService = profileAccessService;
	}

	/**
	 * Lists the authenticated caller's PENDING invites.
	 */
	@GetMapping
	public List<AccessInviteResponse> listMyInvites(@AuthenticationPrincipal Jwt jwt) {
		return profileAccessService.listMyInvites(ProfileAccessController.parseAccountId(jwt));
	}

	/**
	 * Accepts a PENDING invite belonging to the authenticated caller and activates access.
	 */
	@PostMapping("/{accessId}/accept")
	public ProfileAccessResponse acceptInvite(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID accessId
	) {
		return profileAccessService.acceptInvite(ProfileAccessController.parseAccountId(jwt), accessId);
	}

	/**
	 * Declines a PENDING invite belonging to the authenticated caller.
	 */
	@PostMapping("/{accessId}/decline")
	public ResponseEntity<Void> declineInvite(
		@AuthenticationPrincipal Jwt jwt,
		@PathVariable UUID accessId
	) {
		profileAccessService.declineInvite(ProfileAccessController.parseAccountId(jwt), accessId);
		return ResponseEntity.noContent().build();
	}

}
