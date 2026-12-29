package com.medivault.backend.visit;

import jakarta.validation.ConstraintViolationException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.server.ResponseStatusException;

import java.util.Map;

/**
 * REST exception handler returning generic error responses without PHI for visit endpoints.
 */
@RestControllerAdvice(assignableTypes = {
	HospitalVisitController.class,
	ProfileVisitController.class
})
public class VisitExceptionHandler {

	@ExceptionHandler(ResponseStatusException.class)
	ResponseEntity<Map<String, String>> handleStatusException(ResponseStatusException ex) {
		String reason = ex.getReason() != null ? ex.getReason() : "Request failed";
		return ResponseEntity.status(ex.getStatusCode()).body(Map.of("error", reason));
	}

	@ExceptionHandler({
		MethodArgumentNotValidException.class,
		ConstraintViolationException.class,
		HandlerMethodValidationException.class
	})
	ResponseEntity<Map<String, String>> handleValidationException() {
		return ResponseEntity.badRequest().body(Map.of("error", "Invalid request"));
	}

	@ExceptionHandler(HttpMessageNotReadableException.class)
	ResponseEntity<Map<String, String>> handleUnreadableBody() {
		return ResponseEntity.badRequest().body(Map.of("error", "Invalid request body"));
	}

	@ExceptionHandler(MethodArgumentTypeMismatchException.class)
	ResponseEntity<Map<String, String>> handleTypeMismatch() {
		return ResponseEntity.badRequest().body(Map.of("error", "Invalid request parameter"));
	}

}
