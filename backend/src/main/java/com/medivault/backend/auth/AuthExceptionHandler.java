package com.medivault.backend.auth;

import com.medivault.backend.account.AccountController;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Shared REST exception handler formatting validation and status errors for auth and account endpoints.
 */
@RestControllerAdvice(assignableTypes = {
	OtpAuthController.class,
	AuthController.class,
	AccountController.class
})
public class AuthExceptionHandler {

	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<Map<String, String>> handleStatusException(ResponseStatusException ex) {
		String reason = ex.getReason() != null ? ex.getReason() : "Request failed";
		return ResponseEntity.status(ex.getStatusCode()).body(Map.of("error", reason));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<Map<String, String>> handleValidationException(MethodArgumentNotValidException ex) {
		String message = ex.getBindingResult().getFieldErrors().stream()
			.findFirst()
			.map(err -> err.getDefaultMessage() != null ? err.getDefaultMessage() : "Invalid request")
			.orElse("Invalid request");
		return ResponseEntity.badRequest().body(Map.of("error", message));
	}

}
