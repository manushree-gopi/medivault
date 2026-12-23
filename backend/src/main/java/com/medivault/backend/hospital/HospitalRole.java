package com.medivault.backend.hospital;

/**
 * Role held by a staff member within a hospital.
 * Only HOSPITAL_ADMIN may manage the hospital's staff roster.
 */
public enum HospitalRole {
	HOSPITAL_ADMIN,
	DOCTOR,
	NURSE,
	LAB_TECH,
	FRONT_DESK
}
