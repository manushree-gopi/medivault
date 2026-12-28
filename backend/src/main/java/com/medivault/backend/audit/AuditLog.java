package com.medivault.backend.audit;

import com.medivault.backend.account.Account;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.util.UUID;

/**
 * Append-only JPA entity recording security and lifecycle audit actions using IDs only.
 */
@Entity
@Table(name = "audit_logs")
public class AuditLog {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "actor_account_id")
	private Account actorAccount;

	@Column(name = "hospital_id")
	private UUID hospitalId;

	@Column(name = "profile_id")
	private UUID profileId;

	@Column(nullable = false, columnDefinition = "text")
	private String action;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public AuditLog() {
	}

	@PrePersist
	void onCreate() {
		if (createdAt == null) {
			createdAt = Instant.now();
		}
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public Account getActorAccount() {
		return actorAccount;
	}

	public void setActorAccount(Account actorAccount) {
		this.actorAccount = actorAccount;
	}

	public UUID getHospitalId() {
		return hospitalId;
	}

	public void setHospitalId(UUID hospitalId) {
		this.hospitalId = hospitalId;
	}

	public UUID getProfileId() {
		return profileId;
	}

	public void setProfileId(UUID profileId) {
		this.profileId = profileId;
	}

	public String getAction() {
		return action;
	}

	public void setAction(String action) {
		this.action = action;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public void setCreatedAt(Instant createdAt) {
		this.createdAt = createdAt;
	}

}
