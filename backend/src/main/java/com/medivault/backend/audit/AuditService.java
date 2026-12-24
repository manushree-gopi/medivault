package com.medivault.backend.audit;

import com.medivault.backend.account.Account;
import org.springframework.stereotype.Service;

import java.util.UUID;

/**
 * Service persisting append-only audit events containing actor, hospital, profile IDs, and action names only.
 */
@Service
public class AuditService {

	public static final String HOSPITAL_PROFILE_CREATED = "HOSPITAL_PROFILE_CREATED";
	public static final String PROFILE_CLAIMED = "PROFILE_CLAIMED";

	private final AuditLogRepository auditLogRepository;

	public AuditService(AuditLogRepository auditLogRepository) {
		this.auditLogRepository = auditLogRepository;
	}

	/**
	 * Records an audit log entry without any personal data.
	 */
	public AuditLog log(Account actorAccount, UUID hospitalId, UUID profileId, String action) {
		if (action == null || action.isBlank()) {
			throw new IllegalArgumentException("Audit action must not be blank");
		}
		AuditLog entry = new AuditLog();
		entry.setActorAccount(actorAccount);
		entry.setHospitalId(hospitalId);
		entry.setProfileId(profileId);
		entry.setAction(action.trim());
		return auditLogRepository.saveAndFlush(entry);
	}

}
