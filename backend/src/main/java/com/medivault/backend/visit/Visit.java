package com.medivault.backend.visit;

import com.medivault.backend.hospital.Hospital;
import com.medivault.backend.hospital.HospitalStaff;
import com.medivault.backend.profile.Profile;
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

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Internal JPA entity representing an immutable clinical visit recorded by a hospital doctor.
 */
@Entity
@Table(name = "visits")
public class Visit {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "hospital_id", nullable = false)
	private Hospital hospital;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "profile_id", nullable = false)
	private Profile profile;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "doctor_staff_id", nullable = false)
	private HospitalStaff doctorStaff;

	@Column(name = "visit_date", nullable = false)
	private LocalDate visitDate;

	@Column(name = "chief_complaint", nullable = false, columnDefinition = "text")
	private String chiefComplaint;

	@Column(nullable = false, columnDefinition = "text")
	private String diagnosis;

	@Column(columnDefinition = "text")
	private String advice;

	@Column(name = "bp_systolic")
	private Integer bpSystolic;

	@Column(name = "bp_diastolic")
	private Integer bpDiastolic;

	@Column
	private Integer pulse;

	@Column(name = "temperature_c", precision = 4, scale = 1)
	private BigDecimal temperatureC;

	@Column(name = "weight_kg", precision = 5, scale = 1)
	private BigDecimal weightKg;

	@Column
	private Integer spo2;

	@Column(name = "created_at", nullable = false, updatable = false)
	private Instant createdAt;

	public Visit() {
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

	public HospitalStaff getDoctorStaff() {
		return doctorStaff;
	}

	public void setDoctorStaff(HospitalStaff doctorStaff) {
		this.doctorStaff = doctorStaff;
	}

	public LocalDate getVisitDate() {
		return visitDate;
	}

	public void setVisitDate(LocalDate visitDate) {
		this.visitDate = visitDate;
	}

	public String getChiefComplaint() {
		return chiefComplaint;
	}

	public void setChiefComplaint(String chiefComplaint) {
		this.chiefComplaint = chiefComplaint;
	}

	public String getDiagnosis() {
		return diagnosis;
	}

	public void setDiagnosis(String diagnosis) {
		this.diagnosis = diagnosis;
	}

	public String getAdvice() {
		return advice;
	}

	public void setAdvice(String advice) {
		this.advice = advice;
	}

	public Integer getBpSystolic() {
		return bpSystolic;
	}

	public void setBpSystolic(Integer bpSystolic) {
		this.bpSystolic = bpSystolic;
	}

	public Integer getBpDiastolic() {
		return bpDiastolic;
	}

	public void setBpDiastolic(Integer bpDiastolic) {
		this.bpDiastolic = bpDiastolic;
	}

	public Integer getPulse() {
		return pulse;
	}

	public void setPulse(Integer pulse) {
		this.pulse = pulse;
	}

	public BigDecimal getTemperatureC() {
		return temperatureC;
	}

	public void setTemperatureC(BigDecimal temperatureC) {
		this.temperatureC = temperatureC;
	}

	public BigDecimal getWeightKg() {
		return weightKg;
	}

	public void setWeightKg(BigDecimal weightKg) {
		this.weightKg = weightKg;
	}

	public Integer getSpo2() {
		return spo2;
	}

	public void setSpo2(Integer spo2) {
		this.spo2 = spo2;
	}

	public Instant getCreatedAt() {
		return createdAt;
	}

	public void setCreatedAt(Instant createdAt) {
		this.createdAt = createdAt;
	}

}
