package com.medivault.backend.visit;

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

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Internal JPA entity representing one prescribed medicine entry linked to a clinical visit.
 */
@Entity
@Table(name = "prescription_items")
public class PrescriptionItem {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;

	@ManyToOne(fetch = FetchType.LAZY, optional = false)
	@JoinColumn(name = "visit_id", nullable = false)
	private Visit visit;

	@Column(name = "medicine_name", nullable = false, length = 120)
	private String medicineName;

	@Column(length = 40)
	private String strength;

	@Column(nullable = false, precision = 3, scale = 1)
	private BigDecimal morning = BigDecimal.ZERO;

	@Column(nullable = false, precision = 3, scale = 1)
	private BigDecimal afternoon = BigDecimal.ZERO;

	@Column(nullable = false, precision = 3, scale = 1)
	private BigDecimal night = BigDecimal.ZERO;

	@Enumerated(EnumType.STRING)
	@Column(name = "food_relation", nullable = false, length = 20)
	private FoodRelation foodRelation = FoodRelation.ANY;

	@Column(name = "duration_days", nullable = false)
	private Integer durationDays;

	@Column(length = 200)
	private String notes;

	public PrescriptionItem() {
	}

	@PrePersist
	void onCreate() {
		if (morning == null) {
			morning = BigDecimal.ZERO;
		}
		if (afternoon == null) {
			afternoon = BigDecimal.ZERO;
		}
		if (night == null) {
			night = BigDecimal.ZERO;
		}
		if (foodRelation == null) {
			foodRelation = FoodRelation.ANY;
		}
	}

	public UUID getId() {
		return id;
	}

	public void setId(UUID id) {
		this.id = id;
	}

	public Visit getVisit() {
		return visit;
	}

	public void setVisit(Visit visit) {
		this.visit = visit;
	}

	public String getMedicineName() {
		return medicineName;
	}

	public void setMedicineName(String medicineName) {
		this.medicineName = medicineName;
	}

	public String getStrength() {
		return strength;
	}

	public void setStrength(String strength) {
		this.strength = strength;
	}

	public BigDecimal getMorning() {
		return morning;
	}

	public void setMorning(BigDecimal morning) {
		this.morning = morning;
	}

	public BigDecimal getAfternoon() {
		return afternoon;
	}

	public void setAfternoon(BigDecimal afternoon) {
		this.afternoon = afternoon;
	}

	public BigDecimal getNight() {
		return night;
	}

	public void setNight(BigDecimal night) {
		this.night = night;
	}

	public FoodRelation getFoodRelation() {
		return foodRelation;
	}

	public void setFoodRelation(FoodRelation foodRelation) {
		this.foodRelation = foodRelation;
	}

	public Integer getDurationDays() {
		return durationDays;
	}

	public void setDurationDays(Integer durationDays) {
		this.durationDays = durationDays;
	}

	public String getNotes() {
		return notes;
	}

	public void setNotes(String notes) {
		this.notes = notes;
	}

}
