package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import com.medivault.backend.audit.AuditService;
import com.medivault.backend.profile.AadhaarHmacService;
import com.medivault.backend.profile.Gender;
import com.medivault.backend.profile.Profile;
import com.medivault.backend.profile.ProfileRepository;
import com.medivault.backend.profile.ProfileService;
import com.medivault.backend.profile.ProfileStatus;
import com.medivault.backend.security.AttemptLockoutService;
import org.hibernate.exception.ConstraintViolationException;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.transaction.support.SimpleTransactionStatus;
import org.springframework.transaction.support.TransactionCallback;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.server.ResponseStatusException;

import java.sql.SQLException;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

/**
 * Unit tests for HospitalPatientIdGenerator uniqueness/format and HospitalPatientService
 * constraint-violation retry handling without requiring Docker.
 */
@ExtendWith(OutputCaptureExtension.class)
class HospitalPatientServiceTest {

	private AccountRepository accountRepository;
	private HospitalStaffRepository hospitalStaffRepository;
	private ProfileRepository profileRepository;
	private HospitalPatientLinkRepository hospitalPatientLinkRepository;
	private ProfileService profileService;
	private HospitalPatientIdGenerator hospitalPatientIdGenerator;
	private AadhaarHmacService aadhaarHmacService;
	private AuditService auditService;
	private AttemptLockoutService attemptLockoutService;
	private HospitalPatientService hospitalPatientService;

	private UUID accountId;
	private UUID hospitalId;
	private Account callerAccount;
	private Hospital hospital;
	private HospitalStaff deskStaff;
	private Profile existingProfile;
	private CreateHospitalPatientRequest validRequest;

	@BeforeEach
	void setUp() {
		accountRepository = mock(AccountRepository.class);
		hospitalStaffRepository = mock(HospitalStaffRepository.class);
		profileRepository = mock(ProfileRepository.class);
		hospitalPatientLinkRepository = mock(HospitalPatientLinkRepository.class);
		profileService = mock(ProfileService.class);
		hospitalPatientIdGenerator = new HospitalPatientIdGenerator(hospitalPatientLinkRepository);
		aadhaarHmacService = new AadhaarHmacService("test-aadhaar-hmac-secret-do-not-use-in-prod");
		auditService = mock(AuditService.class);
		attemptLockoutService = mock(AttemptLockoutService.class);

		TransactionTemplate directTxTemplate = new TransactionTemplate() {
			@Override
			public <T> T execute(TransactionCallback<T> action) {
				return action.doInTransaction(new SimpleTransactionStatus());
			}
		};

		hospitalPatientService = new HospitalPatientService(
			accountRepository,
			hospitalStaffRepository,
			profileRepository,
			hospitalPatientLinkRepository,
			profileService,
			hospitalPatientIdGenerator,
			aadhaarHmacService,
			auditService,
			attemptLockoutService,
			directTxTemplate
		);

		accountId = UUID.randomUUID();
		hospitalId = UUID.randomUUID();

		callerAccount = new Account();
		callerAccount.setId(accountId);
		callerAccount.setMobile("9876543210");

		hospital = new Hospital();
		hospital.setId(hospitalId);
		hospital.setStatus(HospitalStatus.ACTIVE);

		deskStaff = new HospitalStaff();
		deskStaff.setId(UUID.randomUUID());
		deskStaff.setHospital(hospital);
		deskStaff.setAccount(callerAccount);
		deskStaff.setRole(HospitalRole.FRONT_DESK);
		deskStaff.setStatus(HospitalStaffStatus.ACTIVE);

		existingProfile = new Profile();
		existingProfile.setId(UUID.randomUUID());
		existingProfile.setMvId("MV-EXIST001");
		existingProfile.setFullName("Priya Nair");
		existingProfile.setDob(LocalDate.of(1991, 6, 15));
		existingProfile.setGender(Gender.FEMALE);
		existingProfile.setContactMobile("9111111111");
		existingProfile.setStatus(ProfileStatus.ACTIVE);

		validRequest = new CreateHospitalPatientRequest(
			"Priya Desk",
			LocalDate.of(1991, 6, 15),
			Gender.FEMALE,
			"9222222222",
			"099988887777"
		);

		when(accountRepository.findById(accountId)).thenReturn(Optional.of(callerAccount));
		when(hospitalStaffRepository.findByHospitalIdAndAccountIdAndStatusWithHospital(
			hospitalId, accountId, HospitalStaffStatus.ACTIVE
		)).thenReturn(Optional.of(deskStaff));
		when(profileRepository.findByAadhaarHash(aadhaarHmacService.hash("099988887777")))
			.thenReturn(Optional.of(existingProfile));
		when(profileRepository.existsOtherByContactMobileAndDobAndFullNameIgnoreCase(
			anyString(), any(), anyString(), any()
		)).thenReturn(false);
		when(hospitalPatientLinkRepository.existsByHospitalPatientId(anyString())).thenReturn(false);
		when(attemptLockoutService.buildSubjectKey(anyString(), anyString(), anyString()))
			.thenReturn("0".repeat(64));
		when(attemptLockoutService.isLocked(anyString(), anyString())).thenReturn(false);
	}

	@Test
	void hpIdGeneratorProducesUniqueValidIdsAcrossManyGenerations() {
		int count = 5_000;
		Set<String> generated = new HashSet<>(count);

		for (int i = 0; i < count; i++) {
			String hpId = hospitalPatientIdGenerator.generateUnique();
			assertThat(hpId).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");
			assertThat(generated.add(hpId)).isTrue();
		}
		assertThat(generated).hasSize(count);
	}

	@Test
	void hpIdGeneratorRetriesPreCheckCollisionsAndFailsWith500WhenExhausted() {
		when(hospitalPatientLinkRepository.existsByHospitalPatientId(anyString()))
			.thenReturn(true, true, false);

		String generated = hospitalPatientIdGenerator.generateUnique();
		assertThat(generated).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");
		verify(hospitalPatientLinkRepository, times(3)).existsByHospitalPatientId(anyString());

		when(hospitalPatientLinkRepository.existsByHospitalPatientId(anyString())).thenReturn(true);
		assertThatThrownBy(() -> hospitalPatientIdGenerator.generateUnique())
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> {
				ResponseStatusException rse = (ResponseStatusException) ex;
				assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
				assertThat(rse.getReason()).isEqualTo("Unable to complete registration, please try again");
			});
	}

	@Test
	void retriesHpIdUniqueConstraintViolationAndFailsWith500WhenExhausted(CapturedOutput output) {
		when(hospitalPatientLinkRepository.findByHospitalIdAndProfileIdAndStatusWithProfile(
			hospitalId, existingProfile.getId(), HospitalPatientLinkStatus.ACTIVE
		)).thenReturn(Optional.empty());

		DataIntegrityViolationException hpIdCollision = constraintViolation(
			"uq_hospital_patient_links_hospital_patient_id"
		);

		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(hpIdCollision)
			.thenThrow(hpIdCollision)
			.thenAnswer(invocation -> invocation.getArgument(0));

		HospitalPatientResponse recovered = hospitalPatientService.createPatient(accountId, hospitalId, validRequest);
		assertThat(recovered.alreadyRegistered()).isFalse();
		assertThat(recovered.hospitalPatientId()).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");
		verify(hospitalPatientLinkRepository, times(3)).saveAndFlush(any(HospitalPatientLink.class));
		assertThat(output.getAll())
			.doesNotContain(recovered.hospitalPatientId(), "Priya", "099988887777");

		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(hpIdCollision);

		assertThatThrownBy(() -> hospitalPatientService.createPatient(accountId, hospitalId, validRequest))
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> {
				ResponseStatusException rse = (ResponseStatusException) ex;
				assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
				assertThat(rse.getReason()).isEqualTo("Unable to complete registration, please try again");
			});

		assertThat(output.getAll()).doesNotContain("HP-");
	}

	@Test
	void handlesConcurrentActiveLinkConstraintViolationAsAlreadyRegistered() {
		HospitalPatientLink committedByWinner = new HospitalPatientLink();
		committedByWinner.setHospital(hospital);
		committedByWinner.setProfile(existingProfile);
		committedByWinner.setStatus(HospitalPatientLinkStatus.ACTIVE);
		committedByWinner.setLinkedAt(Instant.now());
		committedByWinner.setConfirmedAt(null);
		committedByWinner.setDeskName("Priya Winner");
		committedByWinner.setHospitalPatientId("HP-WIN23456");

		when(hospitalPatientLinkRepository.findByHospitalIdAndProfileIdAndStatusWithProfile(
			hospitalId, existingProfile.getId(), HospitalPatientLinkStatus.ACTIVE
		))
			.thenReturn(Optional.empty())
			.thenReturn(Optional.of(committedByWinner));

		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(constraintViolation("uq_hospital_patient_links_active_hospital_profile"));

		HospitalPatientResponse response = hospitalPatientService.createPatient(accountId, hospitalId, validRequest);

		assertThat(response.alreadyRegistered()).isTrue();
		assertThat(response.message()).isEqualTo("Already registered");
		assertThat(response.hospitalPatientId()).isEqualTo("HP-WIN23456");
		assertThat(response.deskName()).isEqualTo("Priya Winner");
		assertThat(response.status()).isEqualTo("Not linked yet");
		assertThat(response.linkStatus()).isEqualTo("ACTIVE");
		assertThat(response.id()).isNull();
		assertThat(response.mvId()).isNull();
		assertThat(response.fullName()).isNull();
		assertThat(response.dob()).isNull();
		assertThat(response.gender()).isNull();
		assertThat(response.aadhaarMasked()).isNull();
	}

	@Test
	void linkPatientByMvIdRetriesHpIdCollisionAndFailsWith500WhenExhausted(CapturedOutput output) {
		Profile noAadhaarProfile = noAadhaarProfile();
		LinkHospitalPatientByMvIdRequest request = new LinkHospitalPatientByMvIdRequest(
			"  mv-noaad1 ",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"Meena Desk"
		);
		when(profileRepository.findByMvId("MV-NOAAD1")).thenReturn(Optional.of(noAadhaarProfile));
		when(hospitalPatientLinkRepository.findByHospitalIdAndProfileIdAndStatusWithProfile(
			hospitalId, noAadhaarProfile.getId(), HospitalPatientLinkStatus.ACTIVE
		)).thenReturn(Optional.empty());

		DataIntegrityViolationException hpIdCollision = constraintViolation(
			"uq_hospital_patient_links_hospital_patient_id"
		);
		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(hpIdCollision)
			.thenThrow(hpIdCollision)
			.thenAnswer(invocation -> invocation.getArgument(0));

		HospitalPatientResponse recovered = hospitalPatientService.linkPatientByMvId(accountId, hospitalId, request);
		assertThat(recovered.alreadyRegistered()).isFalse();
		assertThat(recovered.hospitalPatientId()).matches("^HP-[23456789ABCDEFGHJKLMNPQRSTUVWXYZ]{8}$");
		verify(hospitalPatientLinkRepository, times(3)).saveAndFlush(any(HospitalPatientLink.class));
		verify(attemptLockoutService, times(1)).recordSuccess(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			"0".repeat(64)
		);
		assertThat(output.getAll()).doesNotContain(recovered.hospitalPatientId(), "Meena", "MV-NOAAD1");

		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(hpIdCollision);

		assertThatThrownBy(() -> hospitalPatientService.linkPatientByMvId(accountId, hospitalId, request))
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> {
				ResponseStatusException rse = (ResponseStatusException) ex;
				assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
				assertThat(rse.getReason()).isEqualTo("Unable to complete registration, please try again");
			});
	}

	@Test
	void linkPatientByMvIdHandlesConcurrentActiveLinkViolationAsAlreadyRegistered() {
		Profile noAadhaarProfile = noAadhaarProfile();
		LinkHospitalPatientByMvIdRequest request = new LinkHospitalPatientByMvIdRequest(
			"MV-NOAAD1",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"Meena Desk"
		);
		HospitalPatientLink committedByWinner = new HospitalPatientLink();
		committedByWinner.setHospital(hospital);
		committedByWinner.setProfile(noAadhaarProfile);
		committedByWinner.setStatus(HospitalPatientLinkStatus.ACTIVE);
		committedByWinner.setLinkedAt(Instant.now());
		committedByWinner.setConfirmedAt(null);
		committedByWinner.setDeskName("Meena Winner");
		committedByWinner.setHospitalPatientId("HP-MVWIN234");

		when(profileRepository.findByMvId("MV-NOAAD1")).thenReturn(Optional.of(noAadhaarProfile));
		when(hospitalPatientLinkRepository.findByHospitalIdAndProfileIdAndStatusWithProfile(
			hospitalId, noAadhaarProfile.getId(), HospitalPatientLinkStatus.ACTIVE
		))
			.thenReturn(Optional.empty())
			.thenReturn(Optional.of(committedByWinner));

		when(hospitalPatientLinkRepository.saveAndFlush(any(HospitalPatientLink.class)))
			.thenThrow(constraintViolation("uq_hospital_patient_links_active_hospital_profile"));

		HospitalPatientResponse response = hospitalPatientService.linkPatientByMvId(accountId, hospitalId, request);

		assertThat(response.alreadyRegistered()).isTrue();
		assertThat(response.message()).isEqualTo("Already registered");
		assertThat(response.hospitalPatientId()).isEqualTo("HP-MVWIN234");
		assertThat(response.deskName()).isEqualTo("Meena Winner");
		assertThat(response.status()).isEqualTo("Not linked yet");
		assertThat(response.linkStatus()).isEqualTo("ACTIVE");
		verify(attemptLockoutService, times(1)).recordSuccess(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			"0".repeat(64)
		);
		verify(attemptLockoutService, never()).recordFailure(anyString(), anyString());
	}

	@Test
	void linkPatientByMvIdRejectsUnauthorizedBeforeTouchingLockout() {
		HospitalStaff doctor = new HospitalStaff();
		doctor.setId(UUID.randomUUID());
		doctor.setHospital(hospital);
		doctor.setAccount(callerAccount);
		doctor.setRole(HospitalRole.DOCTOR);
		doctor.setStatus(HospitalStaffStatus.ACTIVE);
		when(hospitalStaffRepository.findByHospitalIdAndAccountIdAndStatusWithHospital(
			hospitalId, accountId, HospitalStaffStatus.ACTIVE
		)).thenReturn(Optional.of(doctor));

		LinkHospitalPatientByMvIdRequest request = new LinkHospitalPatientByMvIdRequest(
			"MV-NOAAD1",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"Meena Desk"
		);

		assertThatThrownBy(() -> hospitalPatientService.linkPatientByMvId(accountId, hospitalId, request))
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> assertThat(((ResponseStatusException) ex).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND));

		verifyNoInteractions(attemptLockoutService, profileRepository);
	}

	@Test
	void linkPatientByMvIdReturnsConflictImmediatelyWhenLockedWithoutLookupOrCounting() {
		when(attemptLockoutService.isLocked(AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID, "0".repeat(64)))
			.thenReturn(true);

		LinkHospitalPatientByMvIdRequest request = new LinkHospitalPatientByMvIdRequest(
			"MV-NOAAD1",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"Meena Desk"
		);

		assertThatThrownBy(() -> hospitalPatientService.linkPatientByMvId(accountId, hospitalId, request))
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> {
				ResponseStatusException rse = (ResponseStatusException) ex;
				assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
				assertThat(rse.getReason()).isEqualTo("Details don't match, please check");
			});

		verifyNoInteractions(profileRepository, hospitalPatientLinkRepository, auditService);
		verify(attemptLockoutService, never()).recordFailure(anyString(), anyString());
		verify(attemptLockoutService, never()).recordSuccess(anyString(), anyString());
	}

	@Test
	void linkPatientByMvIdCallsRecordFailureOutsideOuterTransactionAndThrowsConflict() {
		AtomicBoolean outerTxActive = new AtomicBoolean(false);
		AtomicBoolean outerTxActiveDuringRecordFailure = new AtomicBoolean(true);

		TransactionTemplate trackingTxTemplate = new TransactionTemplate() {
			@Override
			public <T> T execute(TransactionCallback<T> action) {
				outerTxActive.set(true);
				try {
					return action.doInTransaction(new SimpleTransactionStatus());
				} finally {
					outerTxActive.set(false);
				}
			}
		};
		HospitalPatientService serviceWithTrackingTx = new HospitalPatientService(
			accountRepository,
			hospitalStaffRepository,
			profileRepository,
			hospitalPatientLinkRepository,
			profileService,
			hospitalPatientIdGenerator,
			aadhaarHmacService,
			auditService,
			attemptLockoutService,
			trackingTxTemplate
		);

		when(profileRepository.findByMvId("MV-NOAAD1")).thenReturn(Optional.empty());
		doAnswer(invocation -> {
			outerTxActiveDuringRecordFailure.set(outerTxActive.get());
			return false;
		}).when(attemptLockoutService).recordFailure(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			"0".repeat(64)
		);

		LinkHospitalPatientByMvIdRequest request = new LinkHospitalPatientByMvIdRequest(
			"MV-NOAAD1",
			LocalDate.of(1990, 4, 15),
			Gender.FEMALE,
			"Meena Desk"
		);

		assertThatThrownBy(() -> serviceWithTrackingTx.linkPatientByMvId(accountId, hospitalId, request))
			.isInstanceOf(ResponseStatusException.class)
			.satisfies(ex -> {
				ResponseStatusException rse = (ResponseStatusException) ex;
				assertThat(rse.getStatusCode()).isEqualTo(HttpStatus.CONFLICT);
				assertThat(rse.getReason()).isEqualTo("Details don't match, please check");
			});

		assertThat(outerTxActiveDuringRecordFailure.get()).isFalse();
		verify(attemptLockoutService, times(1)).recordFailure(
			AttemptLockoutService.SCOPE_HOSPITAL_LINK_BY_MV_ID,
			"0".repeat(64)
		);
		verify(attemptLockoutService, never()).recordSuccess(anyString(), anyString());
	}

	private Profile noAadhaarProfile() {
		Profile profile = new Profile();
		profile.setId(UUID.randomUUID());
		profile.setMvId("MV-NOAAD1");
		profile.setFullName("Meena Devi");
		profile.setDob(LocalDate.of(1990, 4, 15));
		profile.setGender(Gender.FEMALE);
		profile.setContactMobile("9333333344");
		profile.setStatus(ProfileStatus.UNCLAIMED);
		return profile;
	}

	private static DataIntegrityViolationException constraintViolation(String constraintName) {
		return new DataIntegrityViolationException(
			"Constraint violation",
			new ConstraintViolationException("Constraint violation", new SQLException("duplicate key"), constraintName)
		);
	}

}
