package com.wayfare.repository;

import com.wayfare.entity.RefreshToken;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;

public interface RefreshTokenRepository extends JpaRepository<RefreshToken, Long> {

    boolean existsByTokenAndIsRevokedTrue(String token);

    void deleteByIsRevokedTrueAndExpiryDateBefore(Instant now);
}

