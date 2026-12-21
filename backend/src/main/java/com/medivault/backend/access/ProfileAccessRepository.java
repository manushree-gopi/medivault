package com.medivault.backend.access;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for internal persistence and lookup operations on profile access grants.
 */
public interface ProfileAccessRepository extends JpaRepository<ProfileAccess, UUID> {

	List<ProfileAccess> findByAccount_IdAndStatus(UUID accountId, AccessStatus status);

	@Query("""
		select pa from ProfileAccess pa
		join fetch pa.profile p
		where pa.account.id = :accountId
		  and pa.status = :status
		order by pa.grantedAt asc, p.createdAt asc
		""")
	List<ProfileAccess> findByAccountIdAndStatusWithProfile(
		@Param("accountId") UUID accountId,
		@Param("status") AccessStatus status
	);

	List<ProfileAccess> findByProfile_IdAndStatus(UUID profileId, AccessStatus status);

	Optional<ProfileAccess> findByProfile_IdAndAccount_IdAndStatus(UUID profileId, UUID accountId, AccessStatus status);

	@Query("""
		select pa from ProfileAccess pa
		join fetch pa.profile
		where pa.profile.id = :profileId
		  and pa.account.id = :accountId
		  and pa.status = :status
		""")
	Optional<ProfileAccess> findByProfileIdAndAccountIdAndStatusWithProfile(
		@Param("profileId") UUID profileId,
		@Param("accountId") UUID accountId,
		@Param("status") AccessStatus status
	);

}
