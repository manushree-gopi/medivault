package com.medivault.backend.auth;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence and lookup operations on OTP requests.
 */
public interface OtpRequestRepository extends JpaRepository<OtpRequest, UUID> {

	Optional<OtpRequest> findTopByMobileOrderByCreatedAtDesc(String mobile);

	long countByMobileAndCreatedAtGreaterThanEqual(String mobile, Instant since);

	Optional<OtpRequest> findTopByMobileAndConsumedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(
		String mobile,
		Instant now
	);

}
