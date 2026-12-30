package com.medivault.backend.hospital;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import org.hibernate.exception.ConstraintViolationException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Service managing hospital registration, super-admin approval/rejection, and hospital staff rosters.
 * Enforces active-staff 404 isolation, admin-only staff management, and last-admin protection.
 */
@Service
public class HospitalService {

	private static final String HOSPITAL_NOT_FOUND_MESSAGE = "Hospital not found";
	private static final String STAFF_NOT_FOUND_MESSAGE = "Staff member not found";
	private static final String DUPLICATE_STAFF_MESSAGE = "Staff member already exists for this hospital";
	private static final String ACTIVE_STAFF_UNIQUE_INDEX = "uq_hospital_staff_active_hospital_account";

	private final HospitalRepository hospitalRepository;
	private final HospitalStaffRepository hospitalStaffRepository;
	private final AccountRepository accountRepository;
	private final SuperAdminService superAdminService;

	public HospitalService(
		HospitalRepository hospitalRepository,
		HospitalStaffRepository hospitalStaffRepository,
		AccountRepository accountRepository,
		SuperAdminService superAdminService
	) {
		this.hospitalRepository = hospitalRepository;
		this.hospitalStaffRepository = hospitalStaffRepository;
		this.accountRepository = accountRepository;
		this.superAdminService = superAdminService;
	}

	/**
	 * Registers a new hospital as PENDING and adds the caller as its active HOSPITAL_ADMIN.
	 */
	@Transactional
	public HospitalResponse registerHospital(UUID accountId, RegisterHospitalRequest request) {
		Account caller = requireAccount(accountId);

		Hospital hospital = new Hospital();
		hospital.setName(request.name().trim());
		hospital.setRegistrationNumber(request.registrationNumber().trim());
		hospital.setCity(request.city().trim());
		hospital.setStatus(HospitalStatus.PENDING);
		hospital.setCreatedByAccount(caller);
		Hospital savedHospital = hospitalRepository.saveAndFlush(hospital);

		HospitalStaff adminStaff = new HospitalStaff();
		adminStaff.setHospital(savedHospital);
		adminStaff.setAccount(caller);
		adminStaff.setFullName(request.adminName().trim());
		adminStaff.setRole(HospitalRole.HOSPITAL_ADMIN);
		adminStaff.setStatus(HospitalStaffStatus.ACTIVE);
		hospitalStaffRepository.saveAndFlush(adminStaff);

		return toHospitalResponse(savedHospital);
	}

	/**
	 * Lists all hospitals where the caller currently holds an ACTIVE staff membership.
	 */
	@Transactional(readOnly = true)
	public List<MyHospitalResponse> listMyHospitals(UUID accountId) {
		requireAccount(accountId);
		return hospitalStaffRepository.findByAccountIdAndStatusWithHospital(accountId, HospitalStaffStatus.ACTIVE)
			.stream()
			.map(HospitalService::toMyHospitalResponse)
			.toList();
	}

	/**
	 * Lists hospitals for a super admin, optionally filtered by status; non-super-admins receive 404.
	 */
	@Transactional(readOnly = true)
	public List<HospitalResponse> listHospitalsForAdmin(UUID accountId, HospitalStatus status) {
		requireSuperAdmin(accountId);
		List<Hospital> hospitals = status != null
			? hospitalRepository.findByStatusOrderByCreatedAtAsc(status)
			: hospitalRepository.findAllByOrderByCreatedAtAsc();
		return hospitals.stream()
			.map(HospitalService::toHospitalResponse)
			.toList();
	}

	/**
	 * Approves a PENDING hospital on behalf of a super admin, setting status to ACTIVE.
	 */
	@Transactional
	public HospitalResponse approveHospital(UUID accountId, UUID hospitalId) {
		return decideHospital(accountId, hospitalId, HospitalStatus.ACTIVE);
	}

	/**
	 * Rejects a PENDING hospital on behalf of a super admin, setting status to REJECTED.
	 */
	@Transactional
	public HospitalResponse rejectHospital(UUID accountId, UUID hospitalId) {
		return decideHospital(accountId, hospitalId, HospitalStatus.REJECTED);
	}

	/**
	 * Adds an active staff member to an ACTIVE hospital on behalf of an ACTIVE HOSPITAL_ADMIN.
	 */
	@Transactional
	public HospitalStaffResponse addStaff(UUID accountId, UUID hospitalId, AddHospitalStaffRequest request) {
		HospitalStaff callerStaff = requireActiveAdminOfActiveHospital(accountId, hospitalId, true);
		Hospital hospital = callerStaff.getHospital();

		String specialization = normalizeOptional(request.specialization());
		if (specialization != null && request.role() != HospitalRole.DOCTOR) {
			throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "Specialization is only allowed for DOCTOR");
		}

		Account targetAccount = accountRepository.findByMobile(request.mobile())
			.orElseGet(() -> createAccountWithMobile(request.mobile()));

		if (hospitalStaffRepository.existsByHospital_IdAndAccount_IdAndStatus(
			hospitalId,
			targetAccount.getId(),
			HospitalStaffStatus.ACTIVE
		)) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_STAFF_MESSAGE);
		}

		HospitalStaff staff = new HospitalStaff();
		staff.setHospital(hospital);
		staff.setAccount(targetAccount);
		staff.setFullName(request.fullName().trim());
		staff.setRole(request.role());
		staff.setSpecialization(specialization);
		staff.setStatus(HospitalStaffStatus.ACTIVE);

		try {
			HospitalStaff savedStaff = hospitalStaffRepository.saveAndFlush(staff);
			return toHospitalStaffResponse(savedStaff, targetAccount.getMobile());
		} catch (DataIntegrityViolationException ex) {
			if (isConstraintViolation(ex, ACTIVE_STAFF_UNIQUE_INDEX)) {
				throw new ResponseStatusException(HttpStatus.CONFLICT, DUPLICATE_STAFF_MESSAGE);
			}
			throw ex;
		}
	}

	/**
	 * Lists active staff members of an ACTIVE hospital for an ACTIVE HOSPITAL_ADMIN.
	 */
	@Transactional(readOnly = true)
	public List<HospitalStaffResponse> listStaff(UUID accountId, UUID hospitalId) {
		requireActiveAdminOfActiveHospital(accountId, hospitalId, false);
		return hospitalStaffRepository.findByHospitalIdAndStatusWithAccount(hospitalId, HospitalStaffStatus.ACTIVE)
			.stream()
			.map(staff -> toHospitalStaffResponse(staff, staff.getAccount().getMobile()))
			.toList();
	}

	/**
	 * Marks a staff member REMOVED with a removal timestamp while preserving at least one active admin.
	 */
	@Transactional
	public void removeStaff(UUID accountId, UUID hospitalId, UUID staffId) {
		requireActiveAdminOfActiveHospital(accountId, hospitalId, true);

		HospitalStaff targetStaff = hospitalStaffRepository
			.findByIdAndHospital_IdAndStatus(staffId, hospitalId, HospitalStaffStatus.ACTIVE)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, STAFF_NOT_FOUND_MESSAGE));

		if (targetStaff.getRole() == HospitalRole.HOSPITAL_ADMIN) {
			long activeAdminCount = hospitalStaffRepository.countByHospital_IdAndRoleAndStatus(
				hospitalId,
				HospitalRole.HOSPITAL_ADMIN,
				HospitalStaffStatus.ACTIVE
			);
			if (activeAdminCount <= 1) {
				throw new ResponseStatusException(
					HttpStatus.CONFLICT,
					"Hospital must keep at least one active admin"
				);
			}
		}

		targetStaff.setStatus(HospitalStaffStatus.REMOVED);
		targetStaff.setRemovedAt(Instant.now());
		hospitalStaffRepository.saveAndFlush(targetStaff);
	}

	private HospitalResponse decideHospital(UUID accountId, UUID hospitalId, HospitalStatus decision) {
		requireSuperAdmin(accountId);
		Hospital hospital = hospitalRepository.findByIdForUpdate(hospitalId)
			.orElseThrow(HospitalService::hospitalNotFound);
		if (hospital.getStatus() != HospitalStatus.PENDING) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Hospital has already been decided");
		}
		hospital.setStatus(decision);
		hospital.setDecidedAt(Instant.now());
		return toHospitalResponse(hospitalRepository.saveAndFlush(hospital));
	}

	private HospitalStaff requireActiveAdminOfActiveHospital(UUID accountId, UUID hospitalId, boolean lockHospital) {
		requireAccount(accountId);
		HospitalStaff callerStaff = hospitalStaffRepository
			.findByHospitalIdAndAccountIdAndStatusWithHospital(hospitalId, accountId, HospitalStaffStatus.ACTIVE)
			.orElseThrow(HospitalService::hospitalNotFound);

		if (callerStaff.getRole() != HospitalRole.HOSPITAL_ADMIN) {
			throw new ResponseStatusException(HttpStatus.FORBIDDEN, "Hospital admin access required");
		}

		Hospital hospital = lockHospital
			? hospitalRepository.findByIdForUpdate(hospitalId).orElseThrow(HospitalService::hospitalNotFound)
			: callerStaff.getHospital();
		if (hospital.getStatus() != HospitalStatus.ACTIVE) {
			throw new ResponseStatusException(HttpStatus.CONFLICT, "Hospital is not active");
		}
		return callerStaff;
	}

	private Account requireAccount(UUID accountId) {
		return accountRepository.findById(accountId)
			.orElseThrow(() -> new ResponseStatusException(HttpStatus.UNAUTHORIZED, "Invalid token"));
	}

	private void requireSuperAdmin(UUID accountId) {
		Account caller = requireAccount(accountId);
		if (!superAdminService.isSuperAdmin(caller)) {
			throw hospitalNotFound();
		}
	}

	private Account createAccountWithMobile(String mobile) {
		Account created = new Account();
		created.setMobile(mobile);
		return accountRepository.saveAndFlush(created);
	}

	private static HospitalResponse toHospitalResponse(Hospital hospital) {
		return new HospitalResponse(
			hospital.getId(),
			hospital.getName(),
			hospital.getRegistrationNumber(),
			hospital.getCity(),
			hospital.getStatus(),
			hospital.getCreatedAt(),
			hospital.getDecidedAt()
		);
	}

	private static MyHospitalResponse toMyHospitalResponse(HospitalStaff staff) {
		Hospital hospital = staff.getHospital();
		return new MyHospitalResponse(
			hospital.getId(),
			hospital.getName(),
			hospital.getRegistrationNumber(),
			hospital.getCity(),
			hospital.getStatus(),
			staff.getRole(),
			hospital.getCreatedAt()
		);
	}

	private static HospitalStaffResponse toHospitalStaffResponse(HospitalStaff staff, String mobile) {
		return new HospitalStaffResponse(
			staff.getId(),
			staff.getHospital().getId(),
			staff.getAccount().getId(),
			staff.getFullName(),
			staff.getRole(),
			staff.getSpecialization(),
			staff.getStatus(),
			maskMobile(mobile),
			staff.getCreatedAt(),
			staff.getRemovedAt()
		);
	}

	private static String normalizeOptional(String value) {
		if (value == null) {
			return null;
		}
		String trimmed = value.trim();
		return trimmed.isEmpty() ? null : trimmed;
	}

	private static String maskMobile(String mobile) {
		if (mobile == null || mobile.length() < 4) {
			return "XXXXXXXXXX";
		}
		return "X".repeat(mobile.length() - 4) + mobile.substring(mobile.length() - 4);
	}

	private static boolean isConstraintViolation(Throwable error, String constraintName) {
		String target = constraintName.toLowerCase(Locale.ROOT);
		Throwable current = error;
		while (current != null) {
			if (current instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
				if (cve.getConstraintName().toLowerCase(Locale.ROOT).contains(target)) {
					return true;
				}
			}
			if (current.getMessage() != null && current.getMessage().toLowerCase(Locale.ROOT).contains(target)) {
				return true;
			}
			current = current.getCause();
		}
		return false;
	}

	private static ResponseStatusException hospitalNotFound() {
		return new ResponseStatusException(HttpStatus.NOT_FOUND, HOSPITAL_NOT_FOUND_MESSAGE);
	}

}
