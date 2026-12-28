package com.medivault.backend.account;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

import java.util.UUID;

/**
 * REST controller exposing the authenticated user's account summary endpoint.
 */
@RestController
@RequestMapping("/api")
public class AccountController {

	private final AccountRepository accountRepository;

	public AccountController(AccountRepository accountRepository) {
		this.accountRepository = accountRepository;
	}

	/**
	 * Returns the authenticated account ID and masked 10-digit mobile number.
	 */
	@GetMapping("/me")
	public AccountMeResponse me(@AuthenticationPrincipal Jwt jwt) {
		UUID accountId = parseAccountId(jwt);
		Account account = accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
		return new AccountMeResponse(account.getId(), maskMobile(account.getMobile()));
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

	private static String maskMobile(String mobile) {
		if (mobile == null || mobile.length() < 4) {
			return "XXXXXXXXXX";
		}
		return "X".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
	}

}
