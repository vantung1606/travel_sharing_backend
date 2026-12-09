package com.wayfare.security;

import com.wayfare.entity.Role;
import com.wayfare.entity.User;
import com.wayfare.repository.UserRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class JwtAuthenticationFilterTest {

    @Mock JwtTokenProvider tokenProvider;
    @Mock ObjectProvider<com.wayfare.modules.admin.service.PermissionService> permissionServiceProvider;
    @Mock UserRepository userRepository;
    @Mock TokenRevocationService tokenRevocationService;
    @Mock HttpServletRequest request;
    @Mock HttpServletResponse response;
    @Mock FilterChain filterChain;

    JwtAuthenticationFilter filter;

    @BeforeEach
    void setUp() {
        SecurityContextHolder.clearContext();
        filter = new JwtAuthenticationFilter(tokenProvider, permissionServiceProvider, userRepository, tokenRevocationService);
        org.mockito.Mockito.lenient().when(permissionServiceProvider.getIfAvailable()).thenReturn(null);
    }

    @Test
    void lockedUserTokenIsRejected() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer locked-token");
        when(tokenProvider.validateToken("locked-token")).thenReturn(true);
        when(tokenProvider.getEmailFromToken("locked-token")).thenReturn("locked@example.invalid");
        when(tokenRevocationService.isRevoked("locked-token")).thenReturn(false);
        User locked = User.builder()
                .id(1L)
                .email("locked@example.invalid")
                .isLocked(true)
                .status("LOCKED")
                .roles(Set.of(Role.builder().name("ROLE_USER").build()))
                .build();
        when(userRepository.findByEmail("locked@example.invalid")).thenReturn(Optional.of(locked));

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
        verify(filterChain).doFilter(request, response);
    }

    @Test
    void liveDatabaseRolesReplaceStaleTokenRoles() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer live-token");
        when(tokenProvider.validateToken("live-token")).thenReturn(true);
        when(tokenProvider.getEmailFromToken("live-token")).thenReturn("user@example.invalid");
        org.mockito.Mockito.lenient().when(tokenProvider.getRolesFromToken("live-token")).thenReturn(List.of("ROLE_ADMIN"));
        when(tokenRevocationService.isRevoked("live-token")).thenReturn(false);
        User user = User.builder()
                .id(2L)
                .email("user@example.invalid")
                .isLocked(false)
                .status("ACTIVE")
                .roles(Set.of(Role.builder().name("ROLE_USER").build()))
                .build();
        when(userRepository.findByEmail("user@example.invalid")).thenReturn(Optional.of(user));

        filter.doFilterInternal(request, response, filterChain);

        Authentication auth = SecurityContextHolder.getContext().getAuthentication();
        assertNotNull(auth);
        assertEquals("user@example.invalid", auth.getName());
        assertTrue(auth.getAuthorities().stream().anyMatch(a -> "ROLE_USER".equals(a.getAuthority())));
        assertTrue(auth.getAuthorities().stream().noneMatch(a -> "ROLE_ADMIN".equals(a.getAuthority())));
    }

    @Test
    void revokedTokenIsRejected() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer revoked");
        when(tokenProvider.validateToken("revoked")).thenReturn(true);
        when(tokenRevocationService.isRevoked("revoked")).thenReturn(true);

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }

    @Test
    void tokenIssuedBeforePasswordResetIsRejected() throws Exception {
        when(request.getHeader("Authorization")).thenReturn("Bearer old");
        when(tokenProvider.validateToken("old")).thenReturn(true);
        when(tokenProvider.getEmailFromToken("old")).thenReturn("user@example.invalid");
        when(tokenRevocationService.isRevoked("old")).thenReturn(false);
        when(tokenProvider.getIssuedAt("old")).thenReturn(java.util.Date.from(
                LocalDateTime.of(2026, 1, 1, 0, 0).atZone(java.time.ZoneId.systemDefault()).toInstant()));
        User user = User.builder()
                .id(3L)
                .email("user@example.invalid")
                .isLocked(false)
                .status("ACTIVE")
                .tokenInvalidBefore(LocalDateTime.of(2026, 6, 1, 0, 0))
                .roles(Set.of(Role.builder().name("ROLE_USER").build()))
                .build();
        when(userRepository.findByEmail("user@example.invalid")).thenReturn(Optional.of(user));

        filter.doFilterInternal(request, response, filterChain);

        assertNull(SecurityContextHolder.getContext().getAuthentication());
    }
}
