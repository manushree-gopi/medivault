package com.medivault.backend.access;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence and lookup operations on profile access grants.
 */
public interface ProfileAccessRepository extends JpaRepository<ProfileAccess, UUID> {

	List<ProfileAccess> findByAccount_IdAndStatus(UUID accountId, AccessStatus status);

	List<ProfileAccess> findByProfile_IdAndStatus(UUID profileId, AccessStatus status);

	Optional<ProfileAccess> findByProfile_IdAndAccount_IdAndStatus(UUID profileId, UUID accountId, AccessStatus status);

}
