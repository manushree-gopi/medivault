package com.medivault.backend.access;

import com.medivault.backend.account.Account;
import com.medivault.backend.profile.Profile;
import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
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
 * Internal JPA entity mapping an account's role-based access grant to a patient profile.
 */
@Entity
@Table(name = "profile_access")
public class ProfileAccess {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "profile_id", nullable = false)
	private Profile profile;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "account_id", nullable = false)
	private Account account;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AccessRole role;

	@Column(name = "can_view", nullable = false)
	private boolean canView = true;

	@Column(name = "can_download", nullable = false)
	private boolean canDownload = false;

	@Column(name = "can_generate_qr", nullable = false)
	private boolean canGenerateQr = false;

	@Column(name = "shared_name", length = 100)
	private String sharedName;

	@Enumerated(EnumType.STRING)
	@Column(name = "shared_relation", length = 20)
	private ShareRelation sharedRelation;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private AccessStatus status = AccessStatus.ACTIVE;

	@ManyToOne(fetch = FetchType.LAZY)
	@JoinColumn(name = "granted_by_account_id")
	private Account grantedByAccount;

	@Column(name = "granted_at", nullable = false, updatable = false)
	private Instant grantedAt;

	@Column(name = "revoked_at")
	private Instant revokedAt;

	public ProfileAccess() {
	}

	@PrePersist
	void onCreate() {
		if (grantedAt == null) {
			grantedAt = Instant.now();
		}
		if (status == null) {
			status = AccessStatus.ACTIVE;
		}
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public Profile getProfile() {
		return profile;
	}

	public void setProfile(Profile profile) {
		this.profile = profile;
	}

	public Account getAccount() {
		return account;
	}

	public void setAccount(Account account) {
		this.account = account;
	}

	public AccessRole getRole() {
		return role;
	}

	public void setRole(AccessRole role) {
		this.role = role;
	}

	public boolean isCanView() {
		return canView;
	}

	public void setCanView(boolean canView) {
		this.canView = canView;
	}

	public boolean isCanDownload() {
		return canDownload;
	}

	public void setCanDownload(boolean canDownload) {
		this.canDownload = canDownload;
	}

	public boolean isCanGenerateQr() {
		return canGenerateQr;
	}

	public void setCanGenerateQr(boolean canGenerateQr) {
		this.canGenerateQr = canGenerateQr;
	}

	public AccessStatus getStatus() {
		return status;
	}

	public void setStatus(AccessStatus status) {
		this.status = status;
	}

	public Account getGrantedByAccount() {
		return grantedByAccount;
	}

	public void setGrantedByAccount(Account grantedByAccount) {
		this.grantedByAccount = grantedByAccount;
	}

	public Instant getGrantedAt() {
		return grantedAt;
	}

	public void setGrantedAt(Instant grantedAt) {
		this.grantedAt = grantedAt;
	}

	public Instant getRevokedAt() {
		return revokedAt;
	}

	public void setRevokedAt(Instant revokedAt) {
		this.revokedAt = revokedAt;
	}

	public String getSharedName() {
		return sharedName;
	}

	public void setSharedName(String sharedName) {
		this.sharedName = sharedName;
	}

	public ShareRelation getSharedRelation() {
		return sharedRelation;
	}

	public void setSharedRelation(ShareRelation sharedRelation) {
		this.sharedRelation = sharedRelation;
	}

	@Override
	public String toString() {
		return "ProfileAccess[id=" + id
			+ ", role=" + role
			+ ", status=" + status + "]";
	}

}
