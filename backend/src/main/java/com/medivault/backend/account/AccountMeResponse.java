package com.medivault.backend.account;

import java.util.UUID;

/**
 * Response DTO returning the authenticated account identifier and masked mobile number.
 */
public record AccountMeResponse(UUID accountId, String mobileMasked) {
}
