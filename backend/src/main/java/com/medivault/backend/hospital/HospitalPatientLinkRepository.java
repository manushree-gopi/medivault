package com.medivault.backend.hospital;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * Spring Data repository for hospital-patient links and paginated active patient listings.
 */
public interface HospitalPatientLinkRepository extends JpaRepository<HospitalPatientLink, UUID> {

	@Query("""
		select l from HospitalPatientLink l
		join fetch l.profile p
		where l.hospital.id = :hospitalId
		  and l.profile.id = :profileId
		  and l.status = :status
		""")
	Optional<HospitalPatientLink> findByHospitalIdAndProfileIdAndStatusWithProfile(
		@Param("hospitalId") UUID hospitalId,
		@Param("profileId") UUID profileId,
		@Param("status") HospitalPatientLinkStatus status
	);

	@Query(
		value = """
			select l from HospitalPatientLink l
			join fetch l.profile p
			where l.hospital.id = :hospitalId
			  and l.status = :status
			order by l.linkedAt desc, l.id desc
			""",
		countQuery = """
			select count(l) from HospitalPatientLink l
			where l.hospital.id = :hospitalId
			  and l.status = :status
			"""
	)
	Page<HospitalPatientLink> findByHospitalIdAndStatusWithProfile(
		@Param("hospitalId") UUID hospitalId,
		@Param("status") HospitalPatientLinkStatus status,
		Pageable pageable
	);

	List<HospitalPatientLink> findByHospital_IdAndStatus(UUID hospitalId, HospitalPatientLinkStatus status);

	List<HospitalPatientLink> findByProfile_Id(UUID profileId);

	boolean existsByHospitalPatientId(String hospitalPatientId);

}
