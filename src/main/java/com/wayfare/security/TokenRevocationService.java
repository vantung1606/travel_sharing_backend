package com.wayfare.security;

import com.wayfare.entity.RevokedAccessToken;
import com.wayfare.repository.RevokedAccessTokenRepository;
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

    private final RevokedAccessTokenRepository revokedAccessTokenRepository;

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
        String hash = hashToken(rawToken);
        if (revokedAccessTokenRepository.existsByTokenHash(hash)) {
            return;
        }
        Instant expiry = expiresAt != null ? expiresAt.toInstant() : Instant.now().plusSeconds(86400);
        revokedAccessTokenRepository.save(RevokedAccessToken.builder()
                .tokenHash(hash)
                .userId(userId)
                .expiresAt(expiry)
                .build());
    }

    @Transactional(readOnly = true)
    public boolean isRevoked(String rawToken) {
        if (!StringUtils.hasText(rawToken)) {
            return false;
        }
        return revokedAccessTokenRepository.existsByTokenHash(hashToken(rawToken));
    }

    @Scheduled(fixedDelay = 3_600_000)
    @Transactional
    public void cleanupExpired() {
        revokedAccessTokenRepository.deleteByExpiresAtBefore(Instant.now());
    }
}
