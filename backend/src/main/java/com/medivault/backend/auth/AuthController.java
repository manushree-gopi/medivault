package com.medivault.backend.auth;

import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * REST controller exposing refresh token rotation and logout endpoints.
 */
@RestController
@RequestMapping("/api/auth")
public class AuthController {

	private final AuthTokenService authTokenService;

	public AuthController(AuthTokenService authTokenService) {
		this.authTokenService = authTokenService;
	}

	/**
	 * Rotates a valid refresh token and issues a new access and refresh token pair.
	 */
	@PostMapping("/refresh")
	public AuthTokenResponse refresh(@Valid @RequestBody RefreshTokenRequest request) {
		return authTokenService.refresh(request.refreshToken());
	}

	/**
	 * Revokes the presented refresh token and always responds with 204 No Content.
	 */
	@PostMapping("/logout")
	public ResponseEntity<Void> logout(@Valid @RequestBody RefreshTokenRequest request) {
		authTokenService.logout(request.refreshToken());
		return ResponseEntity.noContent().build();
	}

}
