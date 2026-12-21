package com.medivault.backend.auth;

import com.medivault.backend.account.Account;
import com.medivault.backend.account.AccountRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.env.Environment;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Optional;

/**
 * Service handling OTP generation, HMAC-SHA256 hashing, rate limiting, and verification.
 */
@Service
public class OtpAuthService {

	private static final int OTP_BOUND = 1_000_000;
	private static final Duration OTP_EXPIRY = Duration.ofMinutes(5);
	private static final Duration RATE_LIMIT_WINDOW = Duration.ofMinutes(10);
	private static final int MAX_REQUESTS_IN_WINDOW = 3;
	private static final int MAX_VERIFY_ATTEMPTS = 5;
	private static final String HMAC_ALGORITHM = "HmacSHA256";

	private final OtpRequestRepository otpRequestRepository;
	private final AccountRepository accountRepository;
	private final OtpSender otpSender;
	private final AuthTokenService authTokenService;
	private final Environment environment;
	private final boolean demoMode;
	private final SecureRandom secureRandom = new SecureRandom();

	public OtpAuthService(
		OtpRequestRepository otpRequestRepository,
		AccountRepository accountRepository,
		OtpSender otpSender,
		AuthTokenService authTokenService,
		Environment environment,
		@Value("${app.demo-mode:false}") boolean demoMode
	) {
		this.otpRequestRepository = otpRequestRepository;
		this.accountRepository = accountRepository;
		this.otpSender = otpSender;
		this.authTokenService = authTokenService;
		this.environment = environment;
		this.demoMode = demoMode;
	}

	/**
	 * Enforces the per-mobile rate limit, stores a hashed 6-digit OTP, and triggers delivery.
	 */
	@Transactional
	public OtpSendResponse requestOtp(String mobile) {
		Instant now = Instant.now();
		Instant windowStart = now.minus(RATE_LIMIT_WINDOW);
		long recentCount = otpRequestRepository.countByMobileAndCreatedAtGreaterThanEqual(mobile, windowStart);
		if (recentCount >= MAX_REQUESTS_IN_WINDOW) {
			throw new ResponseStatusException(
				HttpStatus.TOO_MANY_REQUESTS,
				"Too many OTP requests. Please try again later."
			);
		}

		String otp = String.format(Locale.ROOT, "%06d", secureRandom.nextInt(OTP_BOUND));
		String otpHash = hashOtp(otp);

		OtpRequest otpRequest = new OtpRequest();
		otpRequest.setMobile(mobile);
		otpRequest.setOtpHash(otpHash);
		otpRequest.setCreatedAt(now);
		otpRequest.setExpiresAt(now.plus(OTP_EXPIRY));
		otpRequestRepository.save(otpRequest);

		otpSender.sendOtp(mobile, otp);

		return new OtpSendResponse("OTP sent", OTP_EXPIRY.toSeconds(), demoMode ? otp : null);
	}

	/**
	 * Verifies an OTP against the latest active request, tracks attempts, and upserts the account.
	 */
	// Commit failed attempt counter increments even when rejecting with ResponseStatusException.
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public OtpVerifyResponse verifyOtp(String mobile, String otp) {
		Instant now = Instant.now();
		OtpRequest otpRequest = otpRequestRepository
			.findTopByMobileAndConsumedAtIsNullAndExpiresAtAfterOrderByCreatedAtDesc(mobile, now)
			.orElseThrow(() -> new ResponseStatusException(
				HttpStatus.UNAUTHORIZED,
				"Invalid or expired OTP"
			));

		if (otpRequest.getAttempts() >= MAX_VERIFY_ATTEMPTS) {
			throw new ResponseStatusException(
				HttpStatus.TOO_MANY_REQUESTS,
				"Maximum OTP verification attempts exceeded"
			);
		}

		byte[] expectedHash = hashOtp(otp).getBytes(StandardCharsets.UTF_8);
		byte[] actualHash = otpRequest.getOtpHash().getBytes(StandardCharsets.UTF_8);
		if (!MessageDigest.isEqual(expectedHash, actualHash)) {
			otpRequest.setAttempts(otpRequest.getAttempts() + 1);
			otpRequestRepository.saveAndFlush(otpRequest);
			throw new ResponseStatusException(
				HttpStatus.UNAUTHORIZED,
				"Invalid or expired OTP"
			);
		}

		otpRequest.setConsumedAt(now);
		otpRequestRepository.save(otpRequest);

		Optional<Account> existingAccount = accountRepository.findByMobile(mobile);
		boolean newAccount = existingAccount.isEmpty();
		Account account = existingAccount.orElseGet(() -> {
			Account created = new Account();
			created.setMobile(mobile);
			created.setCreatedAt(now);
			return created;
		});
		account.setLastLoginAt(now);
		Account savedAccount = accountRepository.saveAndFlush(account);

		AuthTokenResponse tokens = authTokenService.issueTokens(savedAccount);
		return new OtpVerifyResponse(
			true,
			newAccount,
			tokens.accessToken(),
			tokens.refreshToken(),
			tokens.expiresInSeconds()
		);
	}

	private String hashOtp(String otp) {
		byte[] secretBytes = requireHmacSecret();
		try {
			Mac mac = Mac.getInstance(HMAC_ALGORITHM);
			mac.init(new SecretKeySpec(secretBytes, HMAC_ALGORITHM));
			byte[] digest = mac.doFinal(otp.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(digest);
		} catch (GeneralSecurityException ex) {
			throw new IllegalStateException("Failed to compute OTP HMAC", ex);
		}
	}

	private byte[] requireHmacSecret() {
		String secret;
		try {
			secret = environment.getProperty("app.otp.hmac-secret");
		} catch (IllegalArgumentException ex) {
			secret = null;
		}
		if (secret == null || secret.isBlank()) {
			secret = environment.getProperty("OTP_HMAC_SECRET");
		}
		if (secret == null || secret.isBlank()) {
			throw new IllegalStateException("OTP_HMAC_SECRET environment variable must be configured");
		}
		return secret.getBytes(StandardCharsets.UTF_8);
	}

}
