package com.wayfare.exception;

import com.wayfare.common.dto.ApiResponse;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler(null);

    @AfterEach
    void clear() {
        SecurityContextHolder.clearContext();
    }

    @Test
    void loginRequiredResourceNotFoundIs401() {
        ResponseEntity<ApiResponse<Void>> res = handler.handleResourceNotFoundException(
                new ResourceNotFoundException("Vui lòng đăng nhập để thực hiện thao tác này!"));
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
        assertFalse(Boolean.TRUE.equals(res.getBody().getSuccess()));
    }

    @Test
    void missingResourceIs404() {
        ResponseEntity<ApiResponse<Void>> res = handler.handleResourceNotFoundException(
                new ResourceNotFoundException("Itinerary not found with id: 9"));
        assertEquals(HttpStatus.NOT_FOUND, res.getStatusCode());
    }

    @Test
    void anonymousAccessDeniedIs401() {
        SecurityContextHolder.clearContext();
        ResponseEntity<ApiResponse<Void>> res = handler.handleAccessDeniedException(
                new AccessDeniedException("denied"));
        assertEquals(HttpStatus.UNAUTHORIZED, res.getStatusCode());
    }

    @Test
    void authenticatedAccessDeniedIs403() {
        SecurityContextHolder.getContext().setAuthentication(
                new UsernamePasswordAuthenticationToken("user@example.invalid", "n/a", List.of()));
        ResponseEntity<ApiResponse<Void>> res = handler.handleAccessDeniedException(
                new AccessDeniedException("denied"));
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }
}
