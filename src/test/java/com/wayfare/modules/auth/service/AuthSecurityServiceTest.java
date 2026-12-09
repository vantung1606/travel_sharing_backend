package com.wayfare.modules.auth.service;

import com.wayfare.entity.PasswordResetToken;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.auth.dto.ForgotPasswordRequest;
import com.wayfare.modules.auth.dto.ResetPasswordRequest;
import com.wayfare.repository.PasswordResetTokenRepository;
import com.wayfare.repository.RoleRepository;
import com.wayfare.repository.UserRepository;
import com.wayfare.security.JwtTokenProvider;
import com.wayfare.security.TokenRevocationService;
import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.crypto.password.PasswordEncoder;

import java.time.LocalDateTime;
import java.util.Map;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class AuthSecurityServiceTest {

    @Mock UserRepository userRepository;
    @Mock RoleRepository roleRepository;
    @Mock PasswordEncoder passwordEncoder;
    @Mock ActivityLogService activityLogService;
    @Mock JwtTokenProvider tokenProvider;
    @Mock GoogleOAuthService googleOAuthService;
    @Mock ObjectProvider<com.wayfare.modules.admin.service.PermissionService> permissionServiceProvider;
    @Mock PasswordResetTokenRepository passwordResetTokenRepository;
    @Mock ResendEmailService resendEmailService;
    @Mock com.wayfare.repository.ItineraryRepository itineraryRepository;
    @Mock com.wayfare.repository.PostRepository postRepository;
    @Mock com.wayfare.repository.UserFollowRepository userFollowRepository;
    @Mock TokenRevocationService tokenRevocationService;
    @Mock HttpServletRequest httpRequest;

    AuthService authService;

    @BeforeEach
    void setUp() {
        authService = new AuthService(
                userRepository, roleRepository, passwordEncoder, activityLogService,
                tokenProvider, googleOAuthService, permissionServiceProvider,
                passwordResetTokenRepository, resendEmailService,
                itineraryRepository, postRepository, userFollowRepository,
                tokenRevocationService);
    }

    @Test
    void logoutWithoutAuthenticatedEmailDoesNotMutateAnotherUser() {
        User victim = User.builder().id(9L).email("victim@example.invalid").lastLoginAt(LocalDateTime.now()).build();
        authService.logout(null, httpRequest, null);
        verify(userRepository, never()).findByEmail(anyString());
        verify(userRepository, never()).save(any());
        verify(tokenRevocationService, never()).revoke(any(), any(), any());
    }

    @Test
    void logoutRevokesPresentedTokenForPrincipalOnly() {
        User user = User.builder().id(1L).email("me@example.invalid").lastLoginAt(LocalDateTime.now()).build();
        when(userRepository.findByEmail("me@example.invalid")).thenReturn(Optional.of(user));
        when(userRepository.save(user)).thenReturn(user);
        when(tokenProvider.getExpiration("jwt-raw")).thenReturn(new java.util.Date(System.currentTimeMillis() + 60_000));

        authService.logout("me@example.invalid", httpRequest, "jwt-raw");

        verify(tokenRevocationService).revoke(eq("jwt-raw"), eq(1L), any());
        verify(userRepository).save(user);
    }

    @Test
    void forgotPasswordDoesNotRevealWhetherEmailExists() {
        when(userRepository.findByEmail("missing@example.invalid")).thenReturn(Optional.empty());
        Map<String, Object> missing = authService.forgotPassword(ForgotPasswordRequest.builder().email("missing@example.invalid").build());

        User user = User.builder().id(2L).email("real@example.invalid").fullName("Real").build();
        when(userRepository.findByEmail("real@example.invalid")).thenReturn(Optional.of(user));
        when(passwordResetTokenRepository.findTopByEmailAndIsUsedFalseOrderByCreatedAtDesc("real@example.invalid"))
                .thenReturn(Optional.empty());
        when(resendEmailService.sendPasswordResetOtp(eq("real@example.invalid"), anyString(), eq("Real")))
                .thenReturn(new ResendEmailService.SendResult(true, 200, "ok"));
        Map<String, Object> present = authService.forgotPassword(ForgotPasswordRequest.builder().email("real@example.invalid").build());

        assertEquals(missing.get("emailSent"), present.get("emailSent"));
        assertEquals(missing.get("expiresInSeconds"), present.get("expiresInSeconds"));
        verify(resendEmailService, never()).sendPasswordResetOtp(eq("missing@example.invalid"), any(), any());
    }

    @Test
    void resetPasswordInvalidatesExistingSessions() {
        PasswordResetToken token = PasswordResetToken.builder()
                .email("real@example.invalid")
                .resetToken("reset-1")
                .isUsed(false)
                .expiryTime(LocalDateTime.now().plusMinutes(5))
                .build();
        when(passwordResetTokenRepository.findByResetTokenAndIsUsedFalse("reset-1")).thenReturn(Optional.of(token));
        User user = User.builder().id(2L).email("real@example.invalid").password("old").build();
        when(userRepository.findByEmail("real@example.invalid")).thenReturn(Optional.of(user));
        when(passwordEncoder.encode("newpass123")).thenReturn("encoded");
        when(userRepository.save(user)).thenReturn(user);

        authService.resetPassword(ResetPasswordRequest.builder()
                .email("real@example.invalid")
                .resetToken("reset-1")
                .newPassword("newpass123")
                .build());

        ArgumentCaptor<User> captor = ArgumentCaptor.forClass(User.class);
        verify(userRepository).save(captor.capture());
        assertNotNull(captor.getValue().getTokenInvalidBefore());
    }
}
