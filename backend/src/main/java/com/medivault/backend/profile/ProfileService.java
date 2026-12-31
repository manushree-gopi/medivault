package com.medivault.backend.profile;

import com.medivault.backend.access.AccessRole;
import com.medivault.backend.access.AccessStatus;
import com.medivault.backend.access.ProfileAccess;
import com.medivault.backend.access.ProfileAccessRepository;
import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.function.Supplier;

/**
 * Service handling patient profile creation, access-scoped retrieval, and atomic DOB-verified claiming.
 */
@Service
public class ProfileService {

	private static final String MV_ID_PREFIX = "MV-";
	private static final String MV_ID_ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	private static final int MV_ID_RANDOM_LENGTH = 8;
	private static final int MAX_MV_ID_GENERATION_ATTEMPTS = 10;
	private static final int MAX_CREATE_TRANSACTION_RETRIES = 5;
	private static final int MAX_CLAIM_ATTEMPTS = 5;
	private static final String AADHAAR_UNIQUE_CONSTRAINT = "uk_profiles_aadhaar_hash";
	private static final String MV_ID_UNIQUE_CONSTRAINT = "uk_profiles_mv_id";
	private static final String DUPLICATE_PROFILE_MESSAGE = "A profile with these details already exists";
	private static final String PROFILE_NOT_FOUND_MESSAGE = "Profile not found";

	private final ProfileRepository profileRepository;
	private final ProfileAccessRepository profileAccessRepository;
	private final AccountRepository accountRepository;
	private final AadhaarHmacService aadhaarHmacService;
	private final AuditService auditService;
	private final TransactionTemplate transactionTemplate;
	private final SecureRandom secureRandom = new SecureRandom();

	public ProfileService(
		ProfileRepository profileRepository,
		ProfileAccessRepository profileAccessRepository,
		AccountRepository accountRepository,
		AadhaarHmacService aadhaarHmacService,
		AuditService auditService,
		TransactionTemplate transactionTemplate
	) {
		this.profileRepository = profileRepository;
		this.profileAccessRepository = profileAccessRepository;
		this.accountRepository = accountRepository;
		this.aadhaarHmacService = aadhaarHmacService;
		this.auditService = auditService;
		this.transactionTemplate = transactionTemplate;
	}

	/**
	 * Creates an ACTIVE profile and grants the caller ACTIVE OWNER access in a single transaction,
	 * retrying if a generated mv_id collides.
	 */
	public ProfileResponse createProfile(UUID accountId, CreateProfileRequest request) {
		return executeCreateWithMvIdRetry(
			() -> createProfileInTransaction(accountId, request),
			DUPLICATE_PROFILE_MESSAGE
		);
	}

	/**
	 * Runs a profile-creation transaction with retries on generated mv_id collisions and 409 mapping
	 * for concurrent duplicate Aadhaar inserts.
	 */
	public <T> T executeCreateWithMvIdRetry(Supplier<T> action, String aadhaarDuplicateMessage) {
		for (int attempt = 0; attempt < MAX_CREATE_TRANSACTION_RETRIES; attempt++) {
			try {
				return transactionTemplate.execute(status -> action.get());
			} catch (DataIntegrityViolationException ex) {
				if (isConstraintViolation(ex, AADHAAR_UNIQUE_CONSTRAINT)) {
					throw new ResponseStatusException(HttpStatus.CONFLICT, aadhaarDuplicateMessage);
				}
				if (isConstraintViolation(ex, MV_ID_UNIQUE_CONSTRAINT) && attempt < MAX_CREATE_TRANSACTION_RETRIES - 1) {
					continue;
				}
				throw ex;
			}
		}
		throw new IllegalStateException("Failed to create profile after MV ID collision retries");
	}

	/**
	 * Lists all profiles on which the caller holds an ACTIVE profile_access row.
	 */
	@Transactional(readOnly = true)
	public List<ProfileResponse> listProfiles(UUID accountId) {
		requireAccount(accountId);
		return profileAccessRepository.findByAccountIdAndStatusWithProfile(accountId, AccessStatus.ACTIVE)
			.stream()
			.map(access -> toProfileResponse(access.getProfile(), access.getRole()))
			.toList();
	}

	/**
	 * Returns a profile when the caller has ACTIVE access, or 404 to avoid leaking profile existence.
	 */
	@Transactional(readOnly = true)
	public ProfileResponse getProfile(UUID accountId, UUID profileId) {
		requireAccount(accountId);
		ProfileAccess access = profileAccessRepository
			.findByProfileIdAndAccountIdAndStatusWithProfile(profileId, accountId, AccessStatus.ACTIVE)
			.orElseThrow(ProfileService::notFound);
		return toProfileResponse(access.getProfile(), access.getRole());
	}

	/**
	 * Lists UNCLAIMED profiles matching the caller's mobile number with masked names only.
	 */
	@Transactional(readOnly = true)
	public List<ClaimableProfileResponse> listClaimableProfiles(UUID accountId) {
		Account caller = requireAccount(accountId);
		return profileRepository.findByStatusAndContactMobileOrderByCreatedAtAsc(ProfileStatus.UNCLAIMED, caller.getMobile())
			.stream()
			.map(profile -> new ClaimableProfileResponse(maskName(profile.getFullName())))
			.toList();
	}

	/**
	 * Claims an UNCLAIMED profile by MV-ID when caller mobile, attempt limit, DOB, and recorded Aadhaar match.
	 */
	// Commit claim_attempts increments even when rejecting with 404.
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public ProfileResponse claimProfile(UUID accountId, ClaimProfileRequest request) {
		Account caller = requireAccount(accountId);
		Profile profile = profileRepository.findByMvIdForUpdate(request.mvId().trim())
			.orElseThrow(ProfileService::notFound);

		if (profile.getStatus() != ProfileStatus.UNCLAIMED) {
			throw notFound();
		}
		if (!caller.getMobile().equals(profile.getContactMobile())) {
			throw notFound();
		}
		if (profile.getClaimAttempts() >= MAX_CLAIM_ATTEMPTS) {
			throw notFound();
		}
		if (!profile.getDob().equals(request.dob()) || !matchesRecordedAadhaar(profile, request.aadhaar())) {
			profile.setClaimAttempts(profile.getClaimAttempts() + 1);
			profileRepository.saveAndFlush(profile);
			throw notFound();
		}

		profile.setStatus(ProfileStatus.ACTIVE);
		profile.setClaimAttempts(0);
		Profile savedProfile = profileRepository.saveAndFlush(profile);

		ProfileAccess ownerAccess = createOwnerAccess(savedProfile, caller);
		profileAccessRepository.saveAndFlush(ownerAccess);

		auditService.log(
			caller,
			savedProfile.getCreatedByHospitalId(),
			savedProfile.getId(),
			AuditService.PROFILE_CLAIMED
		);

		return toProfileResponse(savedProfile, AccessRole.OWNER);
	}

	private boolean matchesRecordedAadhaar(Profile profile, String aadhaar) {
		String recordedHash = profile.getAadhaarHash();
		if (recordedHash == null) {
			return true;
		}
		return aadhaarHmacService.matchesHash(aadhaar, recordedHash);
	}

	private ProfileResponse createProfileInTransaction(UUID accountId, CreateProfileRequest request) {
		Account caller = requireAccount(accountId);
		aadhaarHmacService.validateDemoAadhaar(request.aadhaar());

		String aadhaarHash = null;
		String aadhaarLast4 = null;
		if (request.aadhaar() != null) {
			aadhaarHash = aadhaarHmacService.hash(request.aadhaar());
			aadhaarLast4 = request.aadhaar().substring(8);
			if (profileRepository.findByAadhaarHash(aadhaarHash).isPresent()) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_PROFILE_MESSAGE);
			}
		}

		Profile profile = new Profile();
		profile.setMvId(generateUniqueMvId());
		profile.setFullName(request.fullName().trim());
		profile.setDob(request.dob());
		profile.setGender(request.gender());
		profile.setRelation(normalizeOptional(request.relation()));
		profile.setContactMobile(request.contactMobile() != null ? request.contactMobile() : caller.getMobile());
		profile.setStatus(ProfileStatus.ACTIVE);
		profile.setAadhaarLast4(aadhaarLast4);
		profile.setAadhaarHash(aadhaarHash);
		profile.setClaimAttempts(0);

		Profile savedProfile = profileRepository.saveAndFlush(profile);
		ProfileAccess ownerAccess = createOwnerAccess(savedProfile, caller);
		profileAccessRepository.saveAndFlush(ownerAccess);

		return toProfileResponse(savedProfile, AccessRole.OWNER);
	}

	private Account requireAccount(UUID accountId) {
		return accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
	}

	private ProfileAccess createOwnerAccess(Profile profile, Account owner) {
		ProfileAccess access = new ProfileAccess();
		access.setProfile(profile);
		access.setAccount(owner);
		access.setRole(AccessRole.OWNER);
		access.setCanView(true);
		access.setCanDownload(true);
		access.setCanGenerateQr(true);
		access.setStatus(AccessStatus.ACTIVE);
		access.setGrantedByAccount(owner);
		return access;
	}

	private ProfileResponse toProfileResponse(Profile profile, AccessRole role) {
		String aadhaarMasked = (role == AccessRole.OWNER || role == AccessRole.GUARDIAN)
			? aadhaarHmacService.maskLast4(profile.getAadhaarLast4())
			: null;
		return new ProfileResponse(
			profile.getId(),
			profile.getMvId(),
			profile.getFullName(),
			profile.getDob(),
			profile.getGender(),
			profile.getRelation(),
			profile.getStatus(),
			role,
			aadhaarMasked
		);
	}

	/**
	 * Generates a unique MediVault patient identifier (MV- followed by 8 non-ambiguous characters).
	 */
	public String generateUniqueMvId() {
		for (int attempt = 0; attempt < MAX_MV_ID_GENERATION_ATTEMPTS; attempt++) {
			String candidate = generateMvId();
			if (!profileRepository.existsByMvId(candidate)) {
				return candidate;
			}
		}
		throw new IllegalStateException("Failed to generate unique MediVault ID");
	}

	private String generateMvId() {
		StringBuilder sb = new StringBuilder(MV_ID_PREFIX.length() + MV_ID_RANDOM_LENGTH);
		sb.append(MV_ID_PREFIX);
		for (int i = 0; i < MV_ID_RANDOM_LENGTH; i++) {
			int idx = secureRandom.nextInt(MV_ID_ALPHABET.length());
			sb.append(MV_ID_ALPHABET.charAt(idx));
		}
		return sb.toString();
	}

	static String maskName(String fullName) {
		if (fullName == null) {
			return "*";
		}
		String trimmed = fullName.trim();
		if (trimmed.isEmpty()) {
			return "*";
		}
		int firstCharEnd = trimmed.offsetByCodePoints(0, 1);
		int totalCodePoints = trimmed.codePointCount(0, trimmed.length());
		int starCount = Math.max(1, totalCodePoints - 1);
		return trimmed.substring(0, firstCharEnd) + "*".repeat(starCount);
	}

	private static String normalizeOptional(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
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

	private static ResponseStatusException notFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, PROFILE_NOT_FOUND_MESSAGE);
	}

}
