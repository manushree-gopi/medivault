package com.medivault.backend.profile;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Internal JPA entity representing a patient health profile with masked/hashed identity attributes.
 */
@Entity
@Table(name = "profiles")
public class Profile {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@Column(name = "mv_id", nullable = false, unique = true, length = 64)
	private String mvId;

	@Column(name = "full_name", nullable = false, length = 255)
	private String fullName;

	@Column(nullable = false)
	private LocalDate dob;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 10)
	private Gender gender;

	@Column(length = 50)
	private String relation;

	@Column(name = "contact_mobile", nullable = false, length = 15)
	private String contactMobile;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private ProfileStatus status = ProfileStatus.ACTIVE;

	@Column(name = "aadhaar_last4", length = 4)
	private String aadhaarLast4;

	@Column(name = "aadhaar_hash", unique = true, length = 128)
	private String aadhaarHash;

	@Column(name = "created_by_hospital_id")
	private UUID createdByHospitalId;

	@Column(name = "claim_attempts", nullable = false)
	private int claimAttempts = 0;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public Profile() {
	}

	@PrePersist
	void onCreate() {
		if (createdAt == null) {
			createdAt = Instant.now();
		}
		if (status == null) {
			status = ProfileStatus.ACTIVE;
		}
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public String getMvId() {
		return mvId;
	}

	public void setMvId(String mvId) {
		this.mvId = mvId;
	}

	public String getFullName() {
		return fullName;
	}

	public void setFullName(String fullName) {
		this.fullName = fullName;
	}

	public LocalDate getDob() {
		return dob;
	}

	public void setDob(LocalDate dob) {
		this.dob = dob;
	}

	public Gender getGender() {
		return gender;
	}

	public void setGender(Gender gender) {
		this.gender = gender;
	}

	public String getRelation() {
		return relation;
	}

	public void setRelation(String relation) {
		this.relation = relation;
	}

	public String getContactMobile() {
		return contactMobile;
	}

	public void setContactMobile(String contactMobile) {
		this.contactMobile = contactMobile;
	}

	public ProfileStatus getStatus() {
		return status;
	}

	public void setStatus(ProfileStatus status) {
		this.status = status;
	}

	public String getAadhaarLast4() {
		return aadhaarLast4;
	}

	public void setAadhaarLast4(String aadhaarLast4) {
		this.aadhaarLast4 = aadhaarLast4;
	}

	public String getAadhaarHash() {
		return aadhaarHash;
	}

	public void setAadhaarHash(String aadhaarHash) {
		this.aadhaarHash = aadhaarHash;
	}

	public UUID getCreatedByHospitalId() {
		return createdByHospitalId;
	}

	public void setCreatedByHospitalId(UUID createdByHospitalId) {
		this.createdByHospitalId = createdByHospitalId;
	}

	public int getClaimAttempts() {
		return claimAttempts;
	}

	public void setClaimAttempts(int claimAttempts) {
		this.claimAttempts = claimAttempts;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public void setCreatedAt(Instant createdAt) {
		this.createdAt = createdAt;
	}

}
