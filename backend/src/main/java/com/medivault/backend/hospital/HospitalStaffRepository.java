package com.medivault.backend.hospital;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for hospital staff memberships, active access lookups, and admin counts.
 * Fetch-joins hospital or account associations where needed by API responses.
 */
public interface HospitalStaffRepository extends JpaRepository<HospitalStaff, UUID> {

	@Query("""
		select hs from HospitalStaff hs
		join fetch hs.hospital h
		where hs.account.id = :accountId
		  and hs.status = :status
		order by h.createdAt asc, hs.createdAt asc
		""")
	List<HospitalStaff> findByAccountIdAndStatusWithHospital(
		@Param("accountId") UUID accountId,
		@Param("status") HospitalStaffStatus status
	);

	@Query("""
		select hs from HospitalStaff hs
		join fetch hs.hospital
		where hs.hospital.id = :hospitalId
		  and hs.account.id = :accountId
		  and hs.status = :status
		""")
	Optional<HospitalStaff> findByHospitalIdAndAccountIdAndStatusWithHospital(
		@Param("hospitalId") UUID hospitalId,
		@Param("accountId") UUID accountId,
		@Param("status") HospitalStaffStatus status
	);

	@Query("""
		select hs from HospitalStaff hs
		join fetch hs.account
		where hs.hospital.id = :hospitalId
		  and hs.status = :status
		order by hs.createdAt asc
		""")
	List<HospitalStaff> findByHospitalIdAndStatusWithAccount(
		@Param("hospitalId") UUID hospitalId,
		@Param("status") HospitalStaffStatus status
	);

	Optional<HospitalStaff> findByIdAndHospital_IdAndStatus(UUID id, UUID hospitalId, HospitalStaffStatus status);

	boolean existsByHospital_IdAndAccount_IdAndStatus(UUID hospitalId, UUID accountId, HospitalStaffStatus status);

	long countByHospital_IdAndRoleAndStatus(UUID hospitalId, HospitalRole role, HospitalStaffStatus status);

}
