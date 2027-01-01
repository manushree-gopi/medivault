package com.medivault.backend.visit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.UUID;

/**
 * Spring Data repository for paginated hospital-scoped and patient-scoped visit queries.
 */
public interface VisitRepository extends JpaRepository<Visit, UUID> {

	@Query(
		value = """
			select v from Visit v
			join fetch v.hospital h
			join fetch v.doctorStaff d
			where v.hospital.id = :hospitalId
			  and v.profile.id = :profileId
			order by v.visitDate desc, v.createdAt desc, v.id desc
			""",
		countQuery = """
			select count(v) from Visit v
			where v.hospital.id = :hospitalId
			  and v.profile.id = :profileId
			"""
	)
	Page<Visit> findByHospitalIdAndProfileIdWithDetails(
		@Param("hospitalId") UUID hospitalId,
		@Param("profileId") UUID profileId,
		Pageable pageable
	);

	@Query(
		value = """
			select v from Visit v
			join fetch v.hospital h
			join fetch v.doctorStaff d
			where v.profile.id = :profileId
			  and exists (
			      select 1 from HospitalPatientLink l
			      where l.hospital.id = v.hospital.id
			        and l.profile.id = v.profile.id
			        and l.confirmedAt is not null
			  )
			order by v.visitDate desc, v.createdAt desc, v.id desc
			""",
		countQuery = """
			select count(v) from Visit v
			where v.profile.id = :profileId
			  and exists (
			      select 1 from HospitalPatientLink l
			      where l.hospital.id = v.hospital.id
			        and l.profile.id = v.profile.id
			        and l.confirmedAt is not null
			  )
			"""
	)
	Page<Visit> findConfirmedByProfileIdWithDetails(
		@Param("profileId") UUID profileId,
		Pageable pageable
	);

}
