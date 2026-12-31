package com.medivault.backend.auth;

import com.medivault.backend.access.AccessInviteController;
import com.medivault.backend.access.ProfileAccessController;
import com.medivault.backend.account.AccountController;
import com.medivault.backend.hospital.AdminHospitalController;
import com.medivault.backend.hospital.HospitalController;
import com.medivault.backend.hospital.HospitalPatientController;
import com.medivault.backend.profile.ProfileController;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * Shared REST exception handler formatting validation and status errors for auth, account, profile, access, and hospital endpoints.
 */
@RestControllerAdvice(assignableTypes = {
	OtpAuthController.class,
	AuthController.class,
	AccountController.class,
	ProfileController.class,
	ProfileAccessController.class,
	AccessInviteController.class,
	HospitalController.class,
	HospitalPatientController.class,
	AdminHospitalController.class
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

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Map<String, String>> handleUnreadableBody(HttpMessageNotReadableException ex) {
		return ResponseEntity.badRequest().body(Map.of("error", "Invalid request body"));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<Map<String, String>> handleTypeMismatch(MethodArgumentTypeMismatchException ex) {
		return ResponseEntity.badRequest().body(Map.of("error", "Invalid request parameter"));
	}

}
