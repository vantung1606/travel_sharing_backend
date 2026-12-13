package com.wayfare.security;

import com.wayfare.entity.RefreshToken;
import com.wayfare.entity.User;
import com.wayfare.repository.RefreshTokenRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.Date;
import java.util.HexFormat;

@Service
@RequiredArgsConstructor
@Slf4j
public class TokenRevocationService {

    private static final String REVOKED_PREFIX = "REVOKED_AT:";

    private final RefreshTokenRepository refreshTokenRepository;
    private final UserRepository userRepository;

    public String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hashed = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hashed);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    @Transactional
    public void revoke(String rawToken, Long userId, Date expiresAt) {
        if (!StringUtils.hasText(rawToken) || userId == null) {
            return;
        }
        String key = REVOKED_PREFIX + hashToken(rawToken);
        if (refreshTokenRepository.existsByTokenAndIsRevokedTrue(key)) {
            return;
        }
        User userRef = userRepository.findById(userId).orElse(null);
        if (userRef == null) {
            log.warn("Skip revoking token for unknown userId={}", userId);
            return;
        }
        Instant expiry = expiresAt != null ? expiresAt.toInstant() : Instant.now().plusSeconds(86400);
        refreshTokenRepository.save(RefreshToken.builder()
                .token(key)
                .user(userRef)
                .expiryDate(expiry)
                .isRevoked(true)
                .build());
        log.info("Revoked access token in refresh_tokens for userId={}", userId);
    }

    @Transactional(readOnly = true)
    public boolean isRevoked(String rawToken) {
        if (!StringUtils.hasText(rawToken)) {
            return false;
        }
        return refreshTokenRepository.existsByTokenAndIsRevokedTrue(REVOKED_PREFIX + hashToken(rawToken));
    }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    public void cleanupExpired() {
        refreshTokenRepository.deleteByIsRevokedTrueAndExpiryDateBefore(Instant.now());
    }
}
