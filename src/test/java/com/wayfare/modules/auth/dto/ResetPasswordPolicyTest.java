package com.wayfare.modules.auth.dto;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResetPasswordPolicyTest {

    private final Validator validator = Validation.buildDefaultValidatorFactory().getValidator();

    @Test
    void resetPasswordMatchesRegisterBounds() {
        ResetPasswordRequest tooLong = ResetPasswordRequest.builder()
                .email("a@b.co")
                .resetToken("t")
                .newPassword("x".repeat(101))
                .build();
        ResetPasswordRequest ok = ResetPasswordRequest.builder()
                .email("a@b.co")
                .resetToken("t")
                .newPassword("abcdef")
                .build();
        assertFalse(validator.validate(tooLong).isEmpty());
        assertTrue(validator.validate(ok).isEmpty());
    }
}
