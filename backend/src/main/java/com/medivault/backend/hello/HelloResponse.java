package com.medivault.backend.hello;

/**
 * Response DTO returned by the backend liveness greeting endpoint.
 */
public record HelloResponse(String message) {
}
