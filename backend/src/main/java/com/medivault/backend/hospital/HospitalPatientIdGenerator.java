package com.medivault.backend.hospital;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.server.ResponseStatusException;

import java.security.SecureRandom;

/**
 * Generates random, unique Hospital Patient IDs (HP- followed by 8 safe-alphabet characters)
 * using SecureRandom and pre-checking uniqueness against persisted links.
 */
@Component
public class HospitalPatientIdGenerator {

	static final String PREFIX = "HP-";
	// Same unambiguous 32-character alphabet used for MV-IDs (2-9 and A-Z excluding I, O).
	static final String ALPHABET = "23456789ABCDEFGHJKLMNPQRSTUVWXYZ";
	static final int RANDOM_LENGTH = 8;
	static final int MAX_GENERATION_ATTEMPTS = 10;
	static final String GENERATION_FAILED_MESSAGE = "Unable to complete registration, please try again";

	private final HospitalPatientLinkRepository hospitalPatientLinkRepository;
	private final SecureRandom secureRandom = new SecureRandom();

	public HospitalPatientIdGenerator(HospitalPatientLinkRepository hospitalPatientLinkRepository) {
		this.hospitalPatientLinkRepository = hospitalPatientLinkRepository;
	}

	/**
	 * Generates a unique HP-ID not present in hospital_patient_links, failing with 500 on repeated collisions.
	 */
	public String generateUnique() {
		for (int attempt = 0; attempt < MAX_GENERATION_ATTEMPTS; attempt++) {
			String candidate = generateCandidate();
			if (!hospitalPatientLinkRepository.existsByHospitalPatientId(candidate)) {
				return candidate;
			}
		}
		throw new ResponseStatusException(HttpStatus.INTERNAL_SERVER_ERROR, GENERATION_FAILED_MESSAGE);
	}

	String generateCandidate() {
		StringBuilder sb = new StringBuilder(PREFIX.length() + RANDOM_LENGTH);
		sb.append(PREFIX);
		for (int i = 0; i < RANDOM_LENGTH; i++) {
			int idx = secureRandom.nextInt(ALPHABET.length());
			sb.append(ALPHABET.charAt(idx));
		}
		return sb.toString();
	}

}
