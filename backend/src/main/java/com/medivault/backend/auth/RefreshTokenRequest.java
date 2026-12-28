package com.medivault.backend.auth;

import jakarta.validation.constraints.NotBlank;

/**
 * Request DTO carrying the opaque refresh token for rotation or logout.
 */
public record RefreshTokenRequest(
	@NotBlank(message = "Refresh token is required")
	String refreshToken
) {
}
