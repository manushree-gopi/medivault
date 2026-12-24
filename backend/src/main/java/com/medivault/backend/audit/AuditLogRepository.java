package com.medivault.backend.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

/**
 * Spring Data repository for inserting and querying append-only audit log records.
 */
public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

	List<AuditLog> findByProfileIdOrderByCreatedAtAsc(UUID profileId);

	List<AuditLog> findByHospitalIdOrderByCreatedAtAsc(UUID hospitalId);

}
