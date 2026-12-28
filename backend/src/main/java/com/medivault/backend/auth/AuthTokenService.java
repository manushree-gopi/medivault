package com.medivault.backend.auth;

import com.medivault.backend.account.Account;
import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;

/**
 * Service issuing 15-minute HS256 JWT access tokens and rotating SHA-256 hashed 7-day refresh tokens.
 */
@Service
public class AuthTokenService {

	static final Duration ACCESS_TOKEN_TTL = Duration.ofMinutes(15);
	static final Duration REFRESH_TOKEN_TTL = Duration.ofDays(7);
	private static final int REFRESH_TOKEN_BYTES = 32;
	private static final Base64.Encoder BASE64_URL_ENCODER = Base64.getUrlEncoder().withoutPadding();

	private final JwtEncoder jwtEncoder;
	private final RefreshTokenRepository refreshTokenRepository;
	private final SecureRandom secureRandom = new SecureRandom();

	public AuthTokenService(JwtEncoder jwtEncoder, RefreshTokenRepository refreshTokenRepository) {
		this.jwtEncoder = jwtEncoder;
		this.refreshTokenRepository = refreshTokenRepository;
	}

	/**
	 * Issues a fresh access token and persisted refresh token for the given account.
	 */
	@Transactional
	public AuthTokenResponse issueTokens(Account account) {
		return issueTokenPair(account, Instant.now());
	}

	/**
	 * Validates and rotates a refresh token, revoking all active account tokens if a revoked token is reused.
	 */
	// Commit active token revocations on reuse detection even when rejecting the request with 401.
	@Transactional(noRollbackFor = ResponseStatusException.class)
	public AuthTokenResponse refresh(String rawRefreshToken) {
		String tokenHash = sha256Hex(rawRefreshToken);
		RefreshToken existing = refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
			.orElseThrow(() -> new ResponseStatusException(
				HttpStatus.UNAUTHORIZED,
				"Invalid or expired refresh token"
			));

		Instant now = Instant.now();
		if (existing.getRevokedAt() != null) {
			revokeAllActiveTokens(existing.getAccount().getId(), now);
			throw new ResponseStatusException(
				HttpStatus.UNAUTHORIZED,
				"Invalid or expired refresh token"
			);
		}

		if (!existing.getExpiresAt().isAfter(now)) {
			throw new ResponseStatusException(
				HttpStatus.UNAUTHORIZED,
				"Invalid or expired refresh token"
			);
		}

		existing.setRevokedAt(now);
		refreshTokenRepository.saveAndFlush(existing);

		return issueTokenPair(existing.getAccount(), now);
	}

	/**
	 * Revokes the matching refresh token if present and not already revoked.
	 */
	@Transactional
	public void logout(String rawRefreshToken) {
		if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
			return;
		}
		String tokenHash = sha256Hex(rawRefreshToken);
		refreshTokenRepository.findByTokenHashForUpdate(tokenHash)
			.ifPresent(token -> {
				if (token.getRevokedAt() == null) {
					token.setRevokedAt(Instant.now());
					refreshTokenRepository.save(token);
				}
			});
	}

	private AuthTokenResponse issueTokenPair(Account account, Instant now) {
		String accessToken = generateAccessToken(account.getId(), now);

		byte[] randomBytes = new byte[REFRESH_TOKEN_BYTES];
		secureRandom.nextBytes(randomBytes);
		String rawRefreshToken = BASE64_URL_ENCODER.encodeToString(randomBytes);

		RefreshToken refreshToken = new RefreshToken();
		refreshToken.setAccount(account);
		refreshToken.setTokenHash(sha256Hex(rawRefreshToken));
		refreshToken.setCreatedAt(now);
		refreshToken.setExpiresAt(now.plus(REFRESH_TOKEN_TTL));
		refreshTokenRepository.save(refreshToken);

		return new AuthTokenResponse(accessToken, rawRefreshToken, ACCESS_TOKEN_TTL.toSeconds());
	}

	private String generateAccessToken(UUID accountId, Instant now) {
		JwsHeader header = JwsHeader.with(MacAlgorithm.HS256).build();
		JwtClaimsSet claims = JwtClaimsSet.builder()
			.subject(accountId.toString())
			.issuedAt(now)
			.expiresAt(now.plus(ACCESS_TOKEN_TTL))
			.build();
		return jwtEncoder.encode(JwtEncoderParameters.from(header, claims)).getTokenValue();
	}

	private void revokeAllActiveTokens(UUID accountId, Instant revokedAt) {
		List<RefreshToken> activeTokens = refreshTokenRepository.findByAccount_IdAndRevokedAtIsNull(accountId);
		for (RefreshToken activeToken : activeTokens) {
			activeToken.setRevokedAt(revokedAt);
		}
		refreshTokenRepository.saveAllAndFlush(activeTokens);
	}

	static String sha256Hex(String value) {
		try {
			MessageDigest digest = MessageDigest.getInstance("SHA-256");
			byte[] hash = digest.digest(value.getBytes(StandardCharsets.UTF_8));
			return HexFormat.of().formatHex(hash);
		} catch (NoSuchAlgorithmException ex) {
			throw new IllegalStateException("SHA-256 algorithm unavailable", ex);
		}
	}

}
