package com.medivault.backend.hospital;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for hospital persistence, status queries, and pessimistic locking.
 * Supports admin review queries and serialized state changes on hospital rows.
 */
public interface HospitalRepository extends JpaRepository<Hospital, UUID> {

	List<Hospital> findByStatusOrderByCreatedAtAsc(HospitalStatus status);

	List<Hospital> findAllByOrderByCreatedAtAsc();

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select h from Hospital h where h.id = :id")
	Optional<Hospital> findByIdForUpdate(@Param("id") UUID id);

}
