package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.profile.AadhaarHmacService;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileService;
import com.medivault.backend.profile.ProfileStatus;
import com.medivault.backend.security.AttemptLockoutService;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

/**
 * Service handling hospital-side registration of new UNCLAIMED patient profiles, linking existing
 * profiles to additional hospitals with HP-IDs, duplicate handling, and paginated patient listing.
 */
@Service
public class HospitalPatientService {

	static final int MAX_PAGE_SIZE = 50;
	static final String UNCONFIRMED_LINK_STATUS_TEXT = "Not linked yet";
	static final String CONFIRMED_LINK_STATUS_TEXT = "Linked";
	static final String ALREADY_REGISTERED_MESSAGE = "Already registered";
	static final String DETAILS_MISMATCH_MESSAGE = "Details don't match, please check";
	private static final String HOSPITAL_NOT_FOUND_MESSAGE = "Hospital not found";
	private static final int MAX_ID_COLLISION_RETRIES = 5;
	private static final int MAX_RACE_RETRIES = 3;
	private static final String MV_ID_UNIQUE_CONSTRAINT = "uk_profiles_mv_id";
	private static final String AADHAAR_UNIQUE_CONSTRAINT = "uk_profiles_aadhaar_hash";
	private static final String HP_ID_UNIQUE_CONSTRAINT = "uq_hospital_patient_links_hospital_patient_id";
	private static final String ACTIVE_LINK_UNIQUE_INDEX = "uq_hospital_patient_links_active_hospital_profile";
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
	private final HospitalPatientIdGenerator hospitalPatientIdGenerator;
	private final AadhaarHmacService aadhaarHmacService;
	private final AuditService auditService;
	private final AttemptLockoutService attemptLockoutService;
	private final TransactionTemplate transactionTemplate;

	public HospitalPatientService(
		AccountRepository accountRepository,
		HospitalStaffRepository hospitalStaffRepository,
		ProfileRepository profileRepository,
		HospitalPatientLinkRepository hospitalPatientLinkRepository,
		ProfileService profileService,
		HospitalPatientIdGenerator hospitalPatientIdGenerator,
		AadhaarHmacService aadhaarHmacService,
		AuditService auditService,
		AttemptLockoutService attemptLockoutService,
		TransactionTemplate transactionTemplate
	) {
		this.accountRepository = accountRepository;
		this.hospitalStaffRepository = hospitalStaffRepository;
		this.profileRepository = profileRepository;
		this.hospitalPatientLinkRepository = hospitalPatientLinkRepository;
		this.profileService = profileService;
		this.hospitalPatientIdGenerator = hospitalPatientIdGenerator;
		this.aadhaarHmacService = aadhaarHmacService;
		this.auditService = auditService;
		this.attemptLockoutService = attemptLockoutService;
		this.transactionTemplate = transactionTemplate;
	}

	/**
	 * Registers a new UNCLAIMED patient profile, links an existing profile via HP-ID,
	 * or returns an idempotent "Already registered" summary when an active link already exists.
	 */
	public HospitalPatientResponse createPatient(
		UUID accountId,
		UUID hospitalId,
		CreateHospitalPatientRequest request
	) {
		int idCollisions = 0;
		int raceCollisions = 0;
		while (true) {
			try {
				return transactionTemplate.execute(
					status -> createPatientInTransaction(accountId, hospitalId, request)
				);
			} catch (DataIntegrityViolationException ex) {
				if (isConstraintViolation(ex, MV_ID_UNIQUE_CONSTRAINT)
					|| isConstraintViolation(ex, HP_ID_UNIQUE_CONSTRAINT)) {
					idCollisions++;
					if (idCollisions < MAX_ID_COLLISION_RETRIES) {
						continue;
					}
					throw new ResponseStatusException(
						HttpStatus.INTERNAL_SERVER_ERROR,
						HospitalPatientIdGenerator.GENERATION_FAILED_MESSAGE
					);
				}
				if (isConstraintViolation(ex, ACTIVE_LINK_UNIQUE_INDEX)
					|| isConstraintViolation(ex, AADHAAR_UNIQUE_CONSTRAINT)) {
					raceCollisions++;
					if (raceCollisions < MAX_RACE_RETRIES) {
						continue;
					}
					throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
				}
				throw ex;
			}
		}
	}

	/**
	 * Links an existing profile without Aadhaar to the hospital by normalized MV-ID, DOB, and gender,
	 * enforcing per-hospital MV-ID attempt lockouts and returning link-only details.
	 */
	public HospitalPatientResponse linkPatientByMvId(
		UUID accountId,
		UUID hospitalId,
		LinkHospitalPatientByMvIdRequest request
	) {
		int idCollisions = 0;
		int raceCollisions = 0;
		while (true) {
			try {
				return transactionTemplate.execute(
					status -> linkPatientByMvIdInTransaction(accountId, hospitalId, request)
				);
			} catch (FailedLinkMatchException ex) {
				attemptLockoutService.recordFailure(
					AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
					ex.subjectKey()
				);
				throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
			} catch (DataIntegrityViolationException ex) {
				if (isConstraintViolation(ex, HP_ID_UNIQUE_CONSTRAINT)) {
					idCollisions++;
					if (idCollisions < MAX_ID_COLLISION_RETRIES) {
						continue;
					}
					throw new ResponseStatusException(
						HttpStatus.INTERNAL_SERVER_ERROR,
						HospitalPatientIdGenerator.GENERATION_FAILED_MESSAGE
					);
				}
				if (isConstraintViolation(ex, ACTIVE_LINK_UNIQUE_INDEX)) {
					raceCollisions++;
					if (raceCollisions < MAX_RACE_RETRIES) {
						continue;
					}
					throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
				}
				throw ex;
			}
		}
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

		Optional<Profile> existingByAadhaar = profileRepository.findByAadhaarHash(aadhaarHash);
		if (existingByAadhaar.isPresent()) {
			return handleExistingAadhaarMatch(caller, existingByAadhaar.get(), request, trimmedName);
		}

		if (profileRepository.existsDuplicateByContactMobileAndDobAndFullNameIgnoreCase(
			request.contactMobile(),
			request.dob(),
			trimmedName
		)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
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
		HospitalPatientLink savedLink = hospitalPatientLinkRepository.saveAndFlush(link);

		auditService.log(
			caller.account(),
			hospital.getId(),
			savedProfile.getId(),
			AuditService.HOSPITAL_PROFILE_CREATED
		);

		return toCreatedProfileResponse(savedProfile, savedLink);
	}

	private HospitalPatientResponse handleExistingAadhaarMatch(
		AuthorizedCaller caller,
		Profile matchedProfile,
		CreateHospitalPatientRequest request,
		String trimmedName
	) {
		if (!matchedProfile.getDob().equals(request.dob())
			|| matchedProfile.getGender() != request.gender()) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
		}

		if (profileRepository.existsOtherByContactMobileAndDobAndFullNameIgnoreCase(
			request.contactMobile(),
			request.dob(),
			trimmedName,
			matchedProfile.getId()
		)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
		}

		Hospital hospital = caller.staff().getHospital();
		Optional<HospitalPatientLink> existingActiveLink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(
				hospital.getId(),
				matchedProfile.getId(),
				HospitalPatientLinkStatus.ACTIVE
			);
		if (existingActiveLink.isPresent()) {
			return toLinkOnlyResponse(existingActiveLink.get(), true);
		}

		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(matchedProfile);
		link.setStatus(HospitalPatientLinkStatus.ACTIVE);
		link.setLinkedByStaff(caller.staff());
		link.setLinkedAt(Instant.now());
		link.setConfirmedAt(null);
		link.setDeskName(trimmedName);
		link.setHospitalPatientId(hospitalPatientIdGenerator.generateUnique());
		HospitalPatientLink savedLink = hospitalPatientLinkRepository.saveAndFlush(link);

		auditService.log(
			caller.account(),
			hospital.getId(),
			matchedProfile.getId(),
			AuditService.HOSPITAL_PATIENT_LINKED
		);

		return toLinkOnlyResponse(savedLink, false);
	}

	private HospitalPatientResponse linkPatientByMvIdInTransaction(
		UUID accountId,
		UUID hospitalId,
		LinkHospitalPatientByMvIdRequest request
	) {
		AuthorizedCaller caller = requireAuthorizedStaff(accountId, hospitalId, CREATE_ALLOWED_ROLES);

		String normalizedMvId = request.mvId().trim().toUpperCase(Locale.ROOT);
		String subjectKey = attemptLockoutService.buildSubjectKey(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			hospitalId.toString(),
			normalizedMvId
		);
		if (attemptLockoutService.isLocked(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DETAILS_MISMATCH_MESSAGE);
		}

		Profile matchedProfile = profileRepository.findByMvId(normalizedMvId).orElse(null);
		if (!matchesNoAadhaarIdentity(matchedProfile, request)) {
			throw new FailedLinkMatchException(subjectKey);
		}

		Hospital hospital = caller.staff().getHospital();
		Optional<HospitalPatientLink> existingActiveLink = hospitalPatientLinkRepository
			.findByHospitalIdAndProfileIdAndStatusWithProfile(
				hospital.getId(),
				matchedProfile.getId(),
				HospitalPatientLinkStatus.ACTIVE
			);
		if (existingActiveLink.isPresent()) {
			attemptLockoutService.recordSuccess(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey);
			return toLinkOnlyResponse(existingActiveLink.get(), true);
		}

		HospitalPatientLink link = new HospitalPatientLink();
		link.setHospital(hospital);
		link.setProfile(matchedProfile);
		link.setStatus(HospitalPatientLinkStatus.ACTIVE);
		link.setLinkedByStaff(caller.staff());
		link.setLinkedAt(Instant.now());
		link.setConfirmedAt(null);
		link.setDeskName(request.deskName().trim());
		link.setHospitalPatientId(hospitalPatientIdGenerator.generateUnique());
		HospitalPatientLink savedLink = hospitalPatientLinkRepository.saveAndFlush(link);

		auditService.log(
			caller.account(),
			hospital.getId(),
			matchedProfile.getId(),
			AuditService.HOSPITAL_PATIENT_LINKED
		);
		attemptLockoutService.recordSuccess(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, subjectKey);

		return toLinkOnlyResponse(savedLink, false);
	}

	private static boolean matchesNoAadhaarIdentity(Profile profile, LinkHospitalPatientByMvIdRequest request) {
		return profile != null
			&& profile.getAadhaarHash() == null
			&& profile.getAadhaarLast4() == null
			&& profile.getDob().equals(request.dob())
			&& profile.getGender() == request.gender();
	}

	private HospitalPatientResponse toCreatedProfileResponse(Profile profile, HospitalPatientLink link) {
		return new HospitalPatientResponse(
			profile.getId(),
			profile.getMvId(),
			profile.getFullName(),
			profile.getDob(),
			profile.getGender(),
			profile.getStatus().name(),
			aadhaarHmacService.maskLast4(profile.getAadhaarLast4()),
			link.getDeskName(),
			link.getHospitalPatientId(),
			link.getStatus().name(),
			false,
			null
		);
	}

	private static HospitalPatientResponse toLinkOnlyResponse(HospitalPatientLink link, boolean alreadyRegistered) {
		String statusText = link.getConfirmedAt() != null
			? CONFIRMED_LINK_STATUS_TEXT
			: UNCONFIRMED_LINK_STATUS_TEXT;
		return new HospitalPatientResponse(
			null,
			null,
			null,
			null,
			null,
			statusText,
			null,
			link.getDeskName(),
			link.getHospitalPatientId(),
			link.getStatus().name(),
			alreadyRegistered,
			alreadyRegistered ? ALREADY_REGISTERED_MESSAGE : null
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

	private static boolean isConstraintViolation(Throwable error, String constraintName) {
		String target = constraintName.toLowerCase(Locale.ROOT);
		Throwable current = error;
		while (current != null) {
			if (current instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
				if (cve.getConstraintName().toLowerCase(Locale.ROOT).contains(target)) {
					return true;
				}
			}
			if (current.getMessage() != null && current.getMessage().toLowerCase(Locale.ROOT).contains(target)) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}

	private static ResponseStatusException hospitalNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, HOSPITAL_NOT_FOUND_MESSAGE);
	}

	private record AuthorizedCaller(Account account, HospitalStaff staff) {
	}

	private static final class FailedLinkMatchException extends RuntimeException {

		private final String subjectKey;

		private FailedLinkMatchException(String subjectKey) {
			super("Link match failed");
			this.subjectKey = subjectKey;
		}

		private String subjectKey() {
			return subjectKey;
		}

	}

}
