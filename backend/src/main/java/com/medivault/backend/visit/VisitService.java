package com.medivault.backend.visit;

import com.medivault.backend.access.AccessRole;
import com.medivault.backend.access.AccessStatus;
import com.medivault.backend.access.ProfileAccess;
import com.medivault.backend.access.ProfileAccessRepository;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.hospital.HospitalPatientLink;
import com.medivault.backend.hospital.HospitalPatientLinkRepository;
import com.medivault.backend.hospital.HospitalPatientLinkStatus;
import com.medivault.backend.hospital.HospitalRole;
import com.medivault.backend.hospital.HospitalStaff;
import com.medivault.backend.hospital.HospitalStaffRepository;
import com.medivault.backend.hospital.HospitalStaffStatus;
import com.medivault.backend.hospital.HospitalStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Service managing doctor visit creation, hospital-scoped clinical reads, and patient multi-hospital reads.
 * Enforces 404 isolation, bounded pagination, and ID-only audit logging without PHI exposure.
 */
@Service
public class VisitService {

	static final int MAX_PAGE_SIZE = 20;
	static final String SOURCE_HOSPITAL_VERIFIED = "HOSPITAL_VERIFIED";
	private static final String NOT_FOUND_MESSAGE = "Resource not found";

	private final AccountRepository accountRepository;
	private final HospitalStaffRepository hospitalStaffRepository;
	private final HospitalPatientLinkRepository hospitalPatientLinkRepository;
	private final ProfileAccessRepository profileAccessRepository;
	private final VisitRepository visitRepository;
	private final PrescriptionItemRepository prescriptionItemRepository;
	private final AuditService auditService;

	public VisitService(
		AccountRepository accountRepository,
		HospitalStaffRepository hospitalStaffRepository,
		HospitalPatientLinkRepository hospitalPatientLinkRepository,
		ProfileAccessRepository profileAccessRepository,
		VisitRepository visitRepository,
		PrescriptionItemRepository prescriptionItemRepository,
		AuditService auditService
	) {
		this.accountRepository = accountRepository;
		this.hospitalStaffRepository = hospitalStaffRepository;
		this.hospitalPatientLinkRepository = hospitalPatientLinkRepository;
		this.profileAccessRepository = profileAccessRepository;
		this.visitRepository = visitRepository;
		this.prescriptionItemRepository = prescriptionItemRepository;
		this.auditService = auditService;
	}

	/**
	 * Creates an immutable visit and its prescription items on behalf of an ACTIVE DOCTOR at an ACTIVE hospital.
	 */
	@Transactional
	public VisitResponse createVisit(
		UUID accountId,
		UUID hospitalId,
		UUID profileId,
		CreateVisitRequest request
	) {
		Account callerAccount = requireAccount(accountId);
		HospitalStaff doctor = requireAuthorizedHospitalStaff(accountId, hospitalId, true);
		HospitalPatientLink link = requireActiveLink(hospitalId, profileId);

		Visit visit = new Visit();
		visit.setHospital(doctor.getHospital());
		visit.setProfile(link.getProfile());
		visit.setDoctorStaff(doctor);
		visit.setVisitDate(request.visitDate());
		visit.setChiefComplaint(request.chiefComplaint().trim());
		visit.setDiagnosis(request.diagnosis().trim());
		visit.setAdvice(normalizeOptional(request.advice()));
		applyVitals(visit, request.vitals());

		Visit savedVisit = visitRepository.saveAndFlush(visit);
		List<PrescriptionItem> savedItems = savePrescriptionItems(savedVisit, request.prescriptions());

		auditService.log(
			callerAccount,
			hospitalId,
			profileId,
			AuditService.VISIT_CREATED
		);

		return toVisitResponse(
			savedVisit,
			savedItems.stream().map(VisitService::toPrescriptionItemResponse).toList()
		);
	}

	/**
	 * Lists visits recorded by this hospital for a linked patient on behalf of ACTIVE DOCTOR or NURSE staff.
	 */
	@Transactional
	public VisitPageResponse listHospitalVisits(
		UUID accountId,
		UUID hospitalId,
		UUID profileId,
		int page,
		int size
	) {
		Account callerAccount = requireAccount(accountId);
		requireAuthorizedHospitalStaff(accountId, hospitalId, false);
		requireActiveLink(hospitalId, profileId);
		validatePagination(page, size);

		Page<Visit> visitPage = visitRepository.findByHospitalIdAndProfileIdWithDetails(
			hospitalId,
			profileId,
			PageRequest.of(page, size)
		);

		auditService.log(
			callerAccount,
			hospitalId,
			profileId,
			AuditService.VISIT_LIST_VIEWED_BY_HOSPITAL
		);

		return toVisitPageResponse(visitPage);
	}

	/**
	 * Lists visits from all hospitals for a profile on behalf of an account with ACTIVE access
	 * (OWNER always allowed; other roles require canView = true).
	 */
	@Transactional
	public VisitPageResponse listPatientVisits(UUID accountId, UUID profileId, int page, int size) {
		Account callerAccount = requireAccount(accountId);
		ProfileAccess access = profileAccessRepository
			.findByProfile_IdAndAccount_IdAndStatus(profileId, accountId, AccessStatus.ACTIVE)
			.orElseThrow(VisitService::notFound);
		if (access.getRole() != AccessRole.OWNER && !access.isCanView()) {
			throw notFound();
		}
		validatePagination(page, size);

		Page<Visit> visitPage = visitRepository.findConfirmedByProfileIdWithDetails(
			profileId,
			PageRequest.of(page, size)
		);

		auditService.log(
			callerAccount,
			null,
			profileId,
			AuditService.VISIT_LIST_VIEWED_BY_PATIENT
		);

		return toVisitPageResponse(visitPage);
	}

	private Account requireAccount(UUID accountId) {
		return accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
	}

	private HospitalStaff requireAuthorizedHospitalStaff(UUID accountId, UUID hospitalId, boolean doctorOnly) {
		HospitalStaff staff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalId, accountId, HospitalStaffStatus.ACTIVE)
			.orElseThrow(VisitService::notFound);

		if (staff.getHospital().getStatus() != HospitalStatus.ACTIVE) {
			throw notFound();
		}
		HospitalRole role = staff.getRole();
		if (doctorOnly) {
			if (role != HospitalRole.DOCTOR) {
				throw notFound();
			}
		} else if (role != HospitalRole.DOCTOR && role != HospitalRole.NURSE) {
			throw notFound();
		}
		return staff;
	}

	private HospitalPatientLink requireActiveLink(UUID hospitalId, UUID profileId) {
		return hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(hospitalId, profileId, HospitalPatientLinkStatus.ACTIVE)
			.orElseThrow(VisitService::notFound);
	}

	private static void validatePagination(int page, int size) {
		if (page < 0 || size < 1 || size > MAX_PAGE_SIZE) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Invalid pagination parameters");
		}
	}

	private static void applyVitals(Visit visit, VisitVitalsDto vitals) {
		if (vitals == null) {
			return;
		}
		visit.setBpSystolic(vitals.bpSystolic());
		visit.setBpDiastolic(vitals.bpDiastolic());
		visit.setPulse(vitals.pulse());
		visit.setTemperatureC(vitals.temperatureC());
		visit.setWeightKg(vitals.weightKg());
		visit.setSpo2(vitals.spo2());
	}

	private List<PrescriptionItem> savePrescriptionItems(
		Visit visit,
		List<PrescriptionItemRequest> requests
	) {
		if (requests == null || requests.isEmpty()) {
			return List.of();
		}
		List<PrescriptionItem> items = new ArrayList<>(requests.size());
		for (PrescriptionItemRequest req : requests) {
			PrescriptionItem item = new PrescriptionItem();
			item.setVisit(visit);
			item.setMedicineName(req.medicineName().trim());
			item.setStrength(normalizeOptional(req.strength()));
			item.setMorning(req.morning() != null ? req.morning() : BigDecimal.ZERO);
			item.setAfternoon(req.afternoon() != null ? req.afternoon() : BigDecimal.ZERO);
			item.setNight(req.night() != null ? req.night() : BigDecimal.ZERO);
			item.setFoodRelation(req.foodRelation() != null ? req.foodRelation() : FoodRelation.ANY);
			item.setDurationDays(req.durationDays());
			item.setNotes(normalizeOptional(req.notes()));
			items.add(item);
		}
		return prescriptionItemRepository.saveAllAndFlush(items);
	}

	private VisitPageResponse toVisitPageResponse(Page<Visit> visitPage) {
		List<Visit> visits = visitPage.getContent();
		Map<UUID, List<PrescriptionItemResponse>> itemsByVisitId;
		if (visits.isEmpty()) {
			itemsByVisitId = Map.of();
		} else {
			List<UUID> visitIds = visits.stream().map(Visit::getId).toList();
			itemsByVisitId = prescriptionItemRepository.findByVisit_IdIn(visitIds)
				.stream()
				.collect(Collectors.groupingBy(
					item -> item.getVisit().getId(),
					Collectors.mapping(VisitService::toPrescriptionItemResponse, Collectors.toList())
				));
		}

		List<VisitResponse> content = visits.stream()
			.map(visit -> toVisitResponse(
				visit,
				itemsByVisitId.getOrDefault(visit.getId(), List.of())
			))
			.toList();

		return new VisitPageResponse(
			content,
			visitPage.getNumber(),
			visitPage.getSize(),
			visitPage.getTotalElements(),
			visitPage.getTotalPages()
		);
	}

	private static VisitResponse toVisitResponse(
		Visit visit,
		List<PrescriptionItemResponse> prescriptions
	) {
		VisitVitalsDto vitals = new VisitVitalsDto(
			visit.getBpSystolic(),
			visit.getBpDiastolic(),
			visit.getPulse(),
			visit.getTemperatureC(),
			visit.getWeightKg(),
			visit.getSpo2()
		);
		return new VisitResponse(
			visit.getId(),
			visit.getHospital().getId(),
			visit.getHospital().getName(),
			visit.getProfile().getId(),
			visit.getDoctorStaff().getFullName(),
			visit.getDoctorStaff().getSpecialization(),
			visit.getVisitDate(),
			visit.getChiefComplaint(),
			visit.getDiagnosis(),
			visit.getAdvice(),
			vitals,
			prescriptions,
			SOURCE_HOSPITAL_VERIFIED,
			visit.getCreatedAt()
		);
	}

	private static PrescriptionItemResponse toPrescriptionItemResponse(PrescriptionItem item) {
		return new PrescriptionItemResponse(
			item.getId(),
			item.getMedicineName(),
			item.getStrength(),
			item.getMorning(),
			item.getAfternoon(),
			item.getNight(),
			item.getFoodRelation(),
			item.getDurationDays(),
			item.getNotes()
		);
	}

	private static String normalizeOptional(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, NOT_FOUND_MESSAGE);
	}

}
