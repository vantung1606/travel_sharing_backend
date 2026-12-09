package com.wayfare.repository;

import com.wayfare.entity.RevokedAccessToken;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.stereotype.Repository;

import java.time.Instant;

@Repository
public interface RevokedAccessTokenRepository extends JpaRepository<RevokedAccessToken, Long> {
    boolean existsByTokenHash(String tokenHash);

    void deleteByExpiresAtBefore(Instant cutoff);
}
