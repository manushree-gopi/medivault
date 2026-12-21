package com.medivault.backend.profile;

import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence and lookup operations on patient profiles.
 */
public interface ProfileRepository extends JpaRepository<Profile, UUID> {

	Optional<Profile> findByMvId(String mvId);

	boolean existsByMvId(String mvId);

	List<Profile> findByContactMobile(String contactMobile);

	List<Profile> findByStatusAndContactMobileOrderByCreatedAtAsc(ProfileStatus status, String contactMobile);

	Optional<Profile> findByAadhaarHash(String aadhaarHash);

	@Lock(LockModeType.PESSIMISTIC_WRITE)
	@Query("select p from Profile p where p.id = :id")
	Optional<Profile> findByIdForUpdate(@Param("id") UUID id);

}
