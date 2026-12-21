package com.medivault.backend.profile;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence and lookup operations on patient profiles.
 */
public interface ProfileRepository extends JpaRepository<Profile, UUID> {

	Optional<Profile> findByMvId(String mvId);

	List<Profile> findByContactMobile(String contactMobile);

	Optional<Profile> findByAadhaarHash(String aadhaarHash);

}
