package com.medivault.backend.visit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

/**
 * Spring Data repository for loading prescription items across one or more visits.
 */
public interface PrescriptionItemRepository extends JpaRepository<PrescriptionItem, UUID> {

	List<PrescriptionItem> findByVisit_IdIn(Collection<UUID> visitIds);

}
