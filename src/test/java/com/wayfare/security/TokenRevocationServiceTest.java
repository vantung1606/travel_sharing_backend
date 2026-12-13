package com.wayfare.security;

import com.wayfare.entity.RefreshToken;
import com.wayfare.entity.User;
import com.wayfare.repository.RefreshTokenRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Date;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TokenRevocationServiceTest {

    @Mock
    private RefreshTokenRepository refreshTokenRepository;
    @Mock
    private UserRepository userRepository;

    @InjectMocks
    private TokenRevocationService tokenRevocationService;

    @Test
    void revokeStoresHashedTokenInRefreshTokensTable() {
        User user = User.builder().id(1L).email("u@example.com").build();
        when(userRepository.findById(1L)).thenReturn(Optional.of(user));
        when(refreshTokenRepository.existsByTokenAndIsRevokedTrue(any())).thenReturn(false);

        tokenRevocationService.revoke("raw-jwt-123", 1L, new Date(System.currentTimeMillis() + 60_000));

        ArgumentCaptor<RefreshToken> captor = ArgumentCaptor.forClass(RefreshToken.class);
        verify(refreshTokenRepository).save(captor.capture());
        RefreshToken saved = captor.getValue();
        assertThat(saved.getToken()).startsWith("REVOKED_AT:");
        assertThat(saved.getIsRevoked()).isTrue();
        assertThat(saved.getUser()).isSameAs(user);
    }

    @Test
    void isRevokedChecksRefreshTokensTable() {
        String key = "REVOKED_AT:" + tokenRevocationService.hashToken("raw-jwt-123");
        when(refreshTokenRepository.existsByTokenAndIsRevokedTrue(key)).thenReturn(true);

        assertThat(tokenRevocationService.isRevoked("raw-jwt-123")).isTrue();
        assertThat(tokenRevocationService.isRevoked("")).isFalse();
    }
}

