package com.medivault.backend.security;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data JPA repository for attempt lockout records.
 */
public interface AttemptLockoutRepository extends JpaRepository<AttemptLockout, UUID> {

	Optional<AttemptLockout> findByScopeAndSubjectKey(String scope, String subjectKey);

}
