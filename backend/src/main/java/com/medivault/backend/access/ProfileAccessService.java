package com.medivault.backend.access;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Service managing family access sharing, permission updates, cancellations/revocations, and invite decisions.
 */
@Service
public class ProfileAccessService {

	private static final String ACCESS_NOT_FOUND_MESSAGE = "Access grant not found";
	private static final String INVITE_NOT_FOUND_MESSAGE = "Invite not found";
	private static final String DUPLICATE_ACCESS_MESSAGE = "Account already has pending or active access to this profile";
	private static final String OWNER_IMMUTABLE_MESSAGE = "Owner access cannot be modified or removed";
	private static final String SELF_SHARE_MESSAGE = "Cannot share profile with your own mobile";
	private static final String ACTIVE_OR_PENDING_ACCESS_INDEX = "uq_profile_access_active_or_pending_account_profile";
	private static final List<AccessStatus> NON_REVOKED_STATUSES = List.of(AccessStatus.PENDING, AccessStatus.ACTIVE);

	private final ProfileAccessRepository profileAccessRepository;
	private final AccountRepository accountRepository;
	private final AuditService auditService;

	public ProfileAccessService(
		ProfileAccessRepository profileAccessRepository,
		AccountRepository accountRepository,
		AuditService auditService
	) {
		this.profileAccessRepository = profileAccessRepository;
		this.accountRepository = accountRepository;
		this.auditService = auditService;
	}

	/**
	 * Shares a profile with a 10-digit mobile as a PENDING FAMILY grant, creating an account if needed.
	 */
	@Transactional
	public ProfileAccessResponse shareAccess(UUID accountId, UUID profileId, ShareProfileAccessRequest request) {
		Account caller = requireAccount(accountId);
		ProfileAccess callerAccess = requireManagerAccess(profileId, accountId);

		if (caller.getMobile().equals(request.mobile())) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, SELF_SHARE_MESSAGE);
		}

		Account targetAccount = accountRepository.findByMobile(request.mobile())
			.orElseGet(() -> createAccountWithMobile(request.mobile()));

		if (profileAccessRepository.existsByProfile_IdAndAccount_IdAndStatusIn(
			profileId,
			targetAccount.getId(),
			NON_REVOKED_STATUSES
		)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_ACCESS_MESSAGE);
		}

		ProfileAccess grant = new ProfileAccess();
		grant.setProfile(callerAccess.getProfile());
		grant.setAccount(targetAccount);
		grant.setRole(AccessRole.FAMILY);
		grant.setCanView(request.canView() != null ? request.canView() : true);
		grant.setCanDownload(Boolean.TRUE.equals(request.canDownload()));
		grant.setCanGenerateQr(Boolean.TRUE.equals(request.canGenerateQr()));
		grant.setSharedName(request.sharedName());
		grant.setSharedRelation(request.sharedRelation());
		grant.setStatus(AccessStatus.PENDING);
		grant.setGrantedByAccount(caller);

		try {
			ProfileAccess saved = profileAccessRepository.saveAndFlush(grant);
			auditService.log(caller, null, profileId, AuditService.PROFILE_ACCESS_SHARED);
			return toAccessResponse(saved, targetAccount.getMobile());
		} catch (DataIntegrityViolationException ex) {
			if (isConstraintViolation(ex, ACTIVE_OR_PENDING_ACCESS_INDEX)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_ACCESS_MESSAGE);
			}
			throw ex;
		}
	}

	/**
	 * Lists all PENDING and ACTIVE access grants for a profile on behalf of an ACTIVE OWNER or GUARDIAN.
	 */
	@Transactional(readOnly = true)
	public List<ProfileAccessResponse> listAccessGrants(UUID accountId, UUID profileId) {
		requireAccount(accountId);
		requireManagerAccess(profileId, accountId);

		return profileAccessRepository.findByProfileIdAndStatusInWithAccount(profileId, NON_REVOKED_STATUSES)
			.stream()
			.map(grant -> toAccessResponse(grant, grant.getAccount().getMobile()))
			.toList();
	}

	/**
	 * Updates the three boolean permissions on a non-OWNER PENDING or ACTIVE grant.
	 */
	@Transactional
	public ProfileAccessResponse updatePermissions(
		UUID accountId,
		UUID profileId,
		UUID accessId,
		UpdateProfileAccessRequest request
	) {
		Account caller = requireAccount(accountId);
		requireManagerAccess(profileId, accountId);
		ProfileAccess target = requireEditableGrant(profileId, accessId);

		if (request.canView() != null) {
			target.setCanView(request.canView());
		}
		if (request.canDownload() != null) {
			target.setCanDownload(request.canDownload());
		}
		if (request.canGenerateQr() != null) {
			target.setCanGenerateQr(request.canGenerateQr());
		}

		ProfileAccess saved = profileAccessRepository.saveAndFlush(target);
		auditService.log(caller, null, profileId, AuditService.PROFILE_ACCESS_UPDATED);
		return toAccessResponse(saved, saved.getAccount().getMobile());
	}

	/**
	 * Cancels a PENDING invite or revokes an ACTIVE non-OWNER access grant, recording the distinct audit action.
	 */
	@Transactional
	public void revokeOrCancelAccess(UUID accountId, UUID profileId, UUID accessId) {
		Account caller = requireAccount(accountId);
		requireManagerAccess(profileId, accountId);
		ProfileAccess target = requireEditableGrant(profileId, accessId);

		String auditAction = target.getStatus() == AccessStatus.PENDING
			? AuditService.PROFILE_ACCESS_CANCELLED
			: AuditService.PROFILE_ACCESS_REVOKED;

		target.setStatus(AccessStatus.REVOKED);
		target.setRevokedAt(Instant.now());
		profileAccessRepository.saveAndFlush(target);
		auditService.log(caller, null, profileId, auditAction);
	}

	/**
	 * Lists the authenticated caller's PENDING invites with profile name, permissions, and invite timestamp.
	 */
	@Transactional(readOnly = true)
	public List<AccessInviteResponse> listMyInvites(UUID accountId) {
		requireAccount(accountId);
		return profileAccessRepository.findByAccountIdAndStatusWithProfile(accountId, AccessStatus.PENDING)
			.stream()
			.map(ProfileAccessService::toInviteResponse)
			.toList();
	}

	/**
	 * Activates a PENDING invite belonging to the authenticated caller and writes an accept audit entry.
	 */
	@Transactional
	public AcceptInviteResponse acceptInvite(UUID accountId, UUID accessId) {
		Account caller = requireAccount(accountId);
		ProfileAccess invite = requirePendingInviteForAccount(accountId, accessId);

		invite.setStatus(AccessStatus.ACTIVE);
		ProfileAccess saved = profileAccessRepository.saveAndFlush(invite);
		auditService.log(caller, null, saved.getProfile().getId(), AuditService.PROFILE_ACCESS_ACCEPTED);
		return toAcceptInviteResponse(saved, saved.getAccount().getMobile());
	}

	/**
	 * Declines a PENDING invite belonging to the authenticated caller by revoking it and writing an audit entry.
	 */
	@Transactional
	public void declineInvite(UUID accountId, UUID accessId) {
		Account caller = requireAccount(accountId);
		ProfileAccess invite = requirePendingInviteForAccount(accountId, accessId);

		invite.setStatus(AccessStatus.REVOKED);
		invite.setRevokedAt(Instant.now());
		profileAccessRepository.saveAndFlush(invite);
		auditService.log(caller, null, invite.getProfile().getId(), AuditService.PROFILE_ACCESS_DECLINED);
	}

	private Account requireAccount(UUID accountId) {
		return accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
	}

	private ProfileAccess requireManagerAccess(UUID profileId, UUID accountId) {
		ProfileAccess callerAccess = profileAccessRepository
			.findByProfileIdAndAccountIdAndStatusWithProfile(profileId, accountId, AccessStatus.ACTIVE)
			.orElseThrow(ProfileAccessService::accessNotFound);
		if (callerAccess.getRole() != AccessRole.OWNER && callerAccess.getRole() != AccessRole.GUARDIAN) {
			throw accessNotFound();
		}
		return callerAccess;
	}

	private ProfileAccess requireEditableGrant(UUID profileId, UUID accessId) {
		ProfileAccess target = profileAccessRepository.findByIdAndProfileIdForUpdate(accessId, profileId)
			.orElseThrow(ProfileAccessService::accessNotFound);
		if (target.getStatus() == AccessStatus.REVOKED) {
			throw accessNotFound();
		}
		if (target.getRole() == AccessRole.OWNER) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, OWNER_IMMUTABLE_MESSAGE);
		}
		return target;
	}

	private ProfileAccess requirePendingInviteForAccount(UUID accountId, UUID accessId) {
		ProfileAccess invite = profileAccessRepository.findByIdForUpdate(accessId)
			.orElseThrow(ProfileAccessService::inviteNotFound);
		if (!invite.getAccount().getId().equals(accountId) || invite.getStatus() != AccessStatus.PENDING) {
			throw inviteNotFound();
		}
		return invite;
	}

	private Account createAccountWithMobile(String mobile) {
		Account created = new Account();
		created.setMobile(mobile);
		return accountRepository.saveAndFlush(created);
	}

	private static ProfileAccessResponse toAccessResponse(ProfileAccess grant, String mobile) {
		return new ProfileAccessResponse(
			grant.getId(),
			grant.getProfile().getId(),
			maskMobile(mobile),
			grant.getRole(),
			grant.getStatus(),
			grant.isCanView(),
			grant.isCanDownload(),
			grant.isCanGenerateQr(),
			grant.getSharedName(),
			grant.getSharedRelation(),
			grant.getGrantedAt()
		);
	}

	private static AcceptInviteResponse toAcceptInviteResponse(ProfileAccess grant, String mobile) {
		return new AcceptInviteResponse(
			grant.getId(),
			grant.getProfile().getId(),
			maskMobile(mobile),
			grant.getRole(),
			grant.getStatus(),
			grant.isCanView(),
			grant.isCanDownload(),
			grant.isCanGenerateQr(),
			grant.getGrantedAt()
		);
	}

	private static AccessInviteResponse toInviteResponse(ProfileAccess invite) {
		return new AccessInviteResponse(
			invite.getId(),
			invite.getProfile().getFullName(),
			invite.isCanView(),
			invite.isCanDownload(),
			invite.isCanGenerateQr(),
			invite.getGrantedAt()
		);
	}

	private static String maskMobile(String mobile) {
		if (mobile == null || mobile.length() < 4) {
			return "XXXXXXXXXX";
		}
		return "X".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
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

	private static ResponseStatusException accessNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, ACCESS_NOT_FOUND_MESSAGE);
	}

	private static ResponseStatusException inviteNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, INVITE_NOT_FOUND_MESSAGE);
	}

}
