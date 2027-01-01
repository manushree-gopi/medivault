package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.profile.AadhaarHmacService;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileService;
import com.medivault.backend.profile.ProfileStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

/**
 * Service handling hospital-side creation of UNCLAIMED patient profiles and paginated patient listing.
 * Enforces active FRONT_DESK/HOSPITAL_ADMIN access for creation, FRONT_DESK/HOSPITAL_ADMIN/DOCTOR/NURSE
 * access for listing on ACTIVE hospitals, duplicate detection, and audit logging.
 */
@Service
public class HospitalPatientService {

	static final int MAX_PAGE_SIZE = 50;
	static final String UNCONFIRMED_LINK_STATUS_TEXT = "Not linked yet";
	private static final String HOSPITAL_NOT_FOUND_MESSAGE = "Hospital not found";
	private static final String DUPLICATE_PROFILE_MESSAGE = "A matching profile already exists";
	private static final Set<HospitalRole> CREATE_ALLOWED_ROLES = EnumSet.of(
		HospitalRole.FRONT_DESK,
		HospitalRole.HOSPITAL_ADMIN
	);
	private static final Set<HospitalRole> LIST_ALLOWED_ROLES = EnumSet.of(
		HospitalRole.FRONT_DESK,
		HospitalRole.HOSPITAL_ADMIN,
		HospitalRole.DOCTOR,
		HospitalRole.NURSE
	);
	private static final Set<HospitalRole> CLINICAL_LIST_ROLES = EnumSet.of(
		HospitalRole.DOCTOR,
		HospitalRole.NURSE
	);

	private final AccountRepository accountRepository;
	private final HospitalStaffRepository hospitalStaffRepository;
	private final ProfileRepository profileRepository;
	private final HospitalPatientLinkRepository hospitalPatientLinkRepository;
	private final ProfileService profileService;
	private final AadhaarHmacService aadhaarHmacService;
	private final AuditService auditService;

	public HospitalPatientService(
		AccountRepository accountRepository,
		HospitalStaffRepository hospitalStaffRepository,
		ProfileRepository profileRepository,
		HospitalPatientLinkRepository hospitalPatientLinkRepository,
		ProfileService profileService,
		AadhaarHmacService aadhaarHmacService,
		AuditService auditService
	) {
		this.accountRepository = accountRepository;
		this.hospitalStaffRepository = hospitalStaffRepository;
		this.profileRepository = profileRepository;
		this.hospitalPatientLinkRepository = hospitalPatientLinkRepository;
		this.profileService = profileService;
		this.aadhaarHmacService = aadhaarHmacService;
		this.auditService = auditService;
	}

	/**
	 * Creates an UNCLAIMED patient profile, an ACTIVE hospital_patient_links row, and an audit log entry.
	 */
	public HospitalPatientResponse createPatient(
		UUID accountId,
		UUID hospitalId,
		CreateHospitalPatientRequest request
	) {
		return profileService.executeCreateWithMvIdRetry(
			() -> createPatientInTransaction(accountId, hospitalId, request),
			DUPLICATE_PROFILE_MESSAGE
		);
	}

	/**
	 * Lists patients with an ACTIVE link to the hospital using bounded page and size parameters.
	 */
	@Transactional(readOnly = true)
	public HospitalPatientPageResponse listPatients(UUID accountId, UUID hospitalId, int page, int size) {
		AuthorizedCaller caller = requireAuthorizedStaff(accountId, hospitalId, LIST_ALLOWED_ROLES);
		if (page < 0) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Page must be 0 or greater");
		}
		if (size < 1 || size > MAX_PAGE_SIZE) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Size must be between 1 and 50");
		}

		boolean includeUnconfirmedProfileId = CLINICAL_LIST_ROLES.contains(caller.staff().getRole());
		Page<HospitalPatientLink> linkPage = hospitalPatientLinkRepository.findByHospitalIdAndStatusWithProfile(
			hospitalId,
			HospitalPatientLinkStatus.ACTIVE,
			PageRequest.of(page, size)
		);
		List<HospitalPatientListItemResponse> items = linkPage.getContent()
			.stream()
			.map(link -> toListItem(link, includeUnconfirmedProfileId))
			.toList();

		return new HospitalPatientPageResponse(
			items,
			linkPage.getNumber(),
			linkPage.getSize(),
			linkPage.getTotalElements(),
			linkPage.getTotalPages()
		);
	}

	private HospitalPatientResponse createPatientInTransaction(
		UUID accountId,
		UUID hospitalId,
		CreateHospitalPatientRequest request
	) {
		AuthorizedCaller caller = requireAuthorizedStaff(accountId, hospitalId, CREATE_ALLOWED_ROLES);
		if (request.aadhaar() == null || request.aadhaar().isBlank()) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Demo Aadhaar is required");
		}
		aadhaarHmacService.validateDemoAadhaar(request.aadhaar());

		String trimmedName = request.fullName().trim();
		String aadhaarHash = aadhaarHmacService.hash(request.aadhaar());
		String aadhaarLast4 = request.aadhaar().substring(8);
		if (profileRepository.findByAadhaarHash(aadhaarHash).isPresent()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_PROFILE_MESSAGE);
		}

		if (profileRepository.existsDuplicateByContactMobileAndDobAndFullNameIgnoreCase(
			request.contactMobile(),
			request.dob(),
			trimmedName
		)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_PROFILE_MESSAGE);
		}

		Hospital hospital = caller.staff().getHospital();
		Profile profile = new Profile();
		profile.setMvId(profileService.generateUniqueMvId());
		profile.setFullName(trimmedName);
		profile.setDob(request.dob());
		profile.setGender(request.gender());
		profile.setContactMobile(request.contactMobile());
		profile.setStatus(ProfileStatus.UNCLAIMED);
		profile.setAadhaarLast4(aadhaarLast4);
		profile.setAadhaarHash(aadhaarHash);
		profile.setCreatedByHospitalId(hospital.getId());
		profile.setClaimAttempts(0);

		Profile savedProfile = profileRepository.saveAndFlush(profile);

		Instant now = Instant.now();
		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(savedProfile);
		link.setStatus(HospitalPatientLinkStatus.ACTIVE);
		link.setLinkedByStaff(caller.staff());
		link.setLinkedAt(now);
		link.setConfirmedAt(now);
		hospitalPatientLinkRepository.saveAndFlush(link);

		auditService.log(
			caller.account(),
			hospital.getId(),
			savedProfile.getId(),
			AuditService.HOSPITAL_PROFILE_CREATED
		);

		return new HospitalPatientResponse(
			savedProfile.getId(),
			savedProfile.getMvId(),
			savedProfile.getFullName(),
			savedProfile.getDob(),
			savedProfile.getGender(),
			savedProfile.getStatus(),
			aadhaarHmacService.maskLast4(savedProfile.getAadhaarLast4())
		);
	}

	private AuthorizedCaller requireAuthorizedStaff(
		UUID accountId,
		UUID hospitalId,
		Set<HospitalRole> allowedRoles
	) {
		Account account = accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));

		HospitalStaff staff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalId, accountId, HospitalStaffStatus.ACTIVE)
			.orElseThrow(HospitalPatientService::hospitalNotFound);

		if (!allowedRoles.contains(staff.getRole())) {
			throw hospitalNotFound();
		}
		if (staff.getHospital().getStatus() != HospitalStatus.ACTIVE) {
			throw hospitalNotFound();
		}
		return new AuthorizedCaller(account, staff);
	}

	private static HospitalPatientListItemResponse toListItem(
		HospitalPatientLink link,
		boolean includeUnconfirmedProfileId
	) {
		Profile profile = link.getProfile();
		if (link.getConfirmedAt() == null) {
			return new HospitalPatientListItemResponse(
				includeUnconfirmedProfileId ? profile.getId() : null,
				null,
				null,
				UNCONFIRMED_LINK_STATUS_TEXT,
				link.getLinkedAt(),
				link.getDeskName(),
				link.getHospitalPatientId()
			);
		}
		return new HospitalPatientListItemResponse(
			profile.getId(),
			profile.getMvId(),
			profile.getFullName(),
			profile.getStatus().name(),
			link.getLinkedAt(),
			link.getDeskName(),
			link.getHospitalPatientId()
		);
	}

	private static ResponseStatusException hospitalNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, HOSPITAL_NOT_FOUND_MESSAGE);
	}

	private record AuthorizedCaller(Account account, HospitalStaff staff) {
	}

}
