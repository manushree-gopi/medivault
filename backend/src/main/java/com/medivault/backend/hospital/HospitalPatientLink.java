package com.medivault.backend.hospital;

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
 * Internal JPA entity linking a hospital to a patient profile and recording the staff member who created the link.
 */
@Entity
@Table(name = "hospital_patient_links")
public class HospitalPatientLink {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "hospital_id", nullable = false)
	private Hospital hospital;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "profile_id", nullable = false)
	private Profile profile;

	@Enumerated(EnumType.STRING)
	@Column(nullable = false, length = 20)
	private HospitalPatientLinkStatus status = HospitalPatientLinkStatus.ACTIVE;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "linked_by_staff_id", nullable = false)
	private HospitalStaff linkedByStaff;

	@Column(name = "linked_at", nullable = false, updatable = false)
	private Instant linkedAt;

	@Column(name = "unlinked_at")
	private Instant unlinkedAt;

	@Column(name = "hospital_patient_id", length = 64)
	private String hospitalPatientId;

	@Column(name = "desk_name", length = 255)
	private String deskName;

	@Column(name = "confirmed_at")
	private Instant confirmedAt;

	public HospitalPatientLink() {
	}

	@PrePersist
	void onCreate() {
		if (linkedAt == null) {
			linkedAt = Instant.now();
		}
		if (status == null) {
			status = HospitalPatientLinkStatus.ACTIVE;
		}
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public Hospital getHospital() {
		return hospital;
	}

	public void setHospital(Hospital hospital) {
		this.hospital = hospital;
	}

	public Profile getProfile() {
		return profile;
	}

	public void setProfile(Profile profile) {
		this.profile = profile;
	}

	public HospitalPatientLinkStatus getStatus() {
		return status;
	}

	public void setStatus(HospitalPatientLinkStatus status) {
		this.status = status;
	}

	public HospitalStaff getLinkedByStaff() {
		return linkedByStaff;
	}

	public void setLinkedByStaff(HospitalStaff linkedByStaff) {
		this.linkedByStaff = linkedByStaff;
	}

	public Instant getLinkedAt() {
		return linkedAt;
	}

	public void setLinkedAt(Instant linkedAt) {
		this.linkedAt = linkedAt;
	}

	public Instant getUnlinkedAt() {
		return unlinkedAt;
	}

	public void setUnlinkedAt(Instant unlinkedAt) {
		this.unlinkedAt = unlinkedAt;
	}

	public String getHospitalPatientId() {
		return hospitalPatientId;
	}

	public void setHospitalPatientId(String hospitalPatientId) {
		this.hospitalPatientId = hospitalPatientId;
	}

	public String getDeskName() {
		return deskName;
	}

	public void setDeskName(String deskName) {
		this.deskName = deskName;
	}

	public Instant getConfirmedAt() {
		return confirmedAt;
	}

	public void setConfirmedAt(Instant confirmedAt) {
		this.confirmedAt = confirmedAt;
	}

}
