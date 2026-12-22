package com.wayfare.modules.admin.controller;

import com.wayfare.modules.admin.service.AdminUserService;
import com.wayfare.modules.auth.dto.RegisterRequest;
import com.wayfare.modules.user.dto.UserDto;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.context.junit.jupiter.SpringJUnitConfig;

import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SpringJUnitConfig(AdminUserAuthorizationTest.Config.class)
class AdminUserAuthorizationTest {
    @Configuration
    @EnableMethodSecurity
    static class Config {
        @Bean AdminUserService service() { return mock(AdminUserService.class); }
        @Bean AdminUserController controller(AdminUserService service) { return new AdminUserController(service); }
    }

    @Autowired AdminUserController controller;
    @Autowired AdminUserService service;

    @BeforeEach void setUp() { reset(service); }
    @AfterEach void clear() { SecurityContextHolder.clearContext(); }

    private void authenticate(String... authorities) {
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "operator@example.invalid", "unused", AuthorityUtils.createAuthorityList(authorities)));
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_MODERATOR"})
    void moderatorCannotCreatePrivilegedRoles(String role) {
        authenticate("ROLE_MODERATOR", "USERS_LOCK", "USERS_ASSIGN_ROLE");
        assertThrows(AccessDeniedException.class,
                () -> controller.createUser(new RegisterRequest(), role, SecurityContextHolder.getContext().getAuthentication()));
        verifyNoInteractions(service);
    }

    @Test
    void operatorWithAssignRolePermissionCanCreateNormalUser() {
        authenticate("USERS_ASSIGN_ROLE");
        RegisterRequest request = new RegisterRequest();
        controller.createUser(request, "ROLE_USER", SecurityContextHolder.getContext().getAuthentication());
        verify(service).createUser(request, "ROLE_USER");
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_MODERATOR", "ROLE_USER"})
    void adminCanCreateAllRoles(String role) {
        authenticate("ROLE_ADMIN");
        RegisterRequest request = new RegisterRequest();
        controller.createUser(request, role, SecurityContextHolder.getContext().getAuthentication());
        verify(service).createUser(request, role);
    }

    @ParameterizedTest
    @ValueSource(strings = {"ROLE_ADMIN", "ROLE_MODERATOR"})
    void moderatorCannotResetPrivilegedTarget(String role) {
        authenticate("ROLE_MODERATOR", "USERS_LOCK", "USERS_ASSIGN_ROLE");
        when(service.getUserById(7L)).thenReturn(UserDto.builder().roles(Set.of("ROLE_USER", role)).build());
        assertThrows(AccessDeniedException.class, () -> controller.resetPassword(7L,
                SecurityContextHolder.getContext().getAuthentication(), null));
        verify(service, never()).resetPassword(anyLong(), anyString(), any());
    }

    @ParameterizedTest
    @ValueSource(strings = {"USERS_LOCK", "USERS_ASSIGN_ROLE", "ROLE_ADMIN"})
    void authorizedOperatorCanResetNormalUserAndReceiveTemporaryPassword(String permission) {
        authenticate(permission);
        if (!"ROLE_ADMIN".equals(permission)) {
            when(service.getUserById(7L)).thenReturn(UserDto.builder().roles(Set.of("ROLE_USER")).build());
        }
        Map<String, Object> replacement = Map.of("tempPassword", "test-only-replacement");
        when(service.resetPassword(7L, "operator@example.invalid", null)).thenReturn(replacement);
        var response = controller.resetPassword(7L, SecurityContextHolder.getContext().getAuthentication(), null);
        assertSame(replacement, response.getBody().getData());
    }

    @Test
    void adminCanResetPrivilegedTarget() {
        authenticate("ROLE_ADMIN");
        controller.resetPassword(7L, SecurityContextHolder.getContext().getAuthentication(), null);
        verify(service).resetPassword(7L, "operator@example.invalid", null);
    }

    @Test
    void viewOnlyUserCannotCreateOrReset() {
        authenticate("USERS_VIEW");
        assertThrows(AccessDeniedException.class, () -> controller.createUser(new RegisterRequest(), "ROLE_USER",
                SecurityContextHolder.getContext().getAuthentication()));
        assertThrows(AccessDeniedException.class, () -> controller.resetPassword(7L,
                SecurityContextHolder.getContext().getAuthentication(), null));
        verifyNoInteractions(service);
    }
}
