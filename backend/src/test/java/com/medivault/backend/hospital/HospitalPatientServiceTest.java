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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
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

	private static DataIntegrityViolationException constraintViolation(String constraintName) {
		return new DataIntegrityViolationException(
			"Constraint violation",
			new ConstraintViolationException("Constraint violation", new SQLException("duplicate key"), constraintName)
		);
	}

}
