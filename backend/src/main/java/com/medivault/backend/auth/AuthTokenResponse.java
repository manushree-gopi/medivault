package com.medivault.backend.auth;

/**
 * Response DTO returning a rotated JWT access token, refresh token, and access token lifetime in seconds.
 */
public record AuthTokenResponse(String accessToken, String refreshToken, long expiresInSeconds) {
}
