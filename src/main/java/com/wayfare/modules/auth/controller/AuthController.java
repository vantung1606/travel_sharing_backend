package com.wayfare.modules.auth.controller;

import com.wayfare.common.dto.ApiResponse;
import com.wayfare.modules.auth.dto.AuthResponse;
import com.wayfare.modules.auth.dto.GoogleAuthRequest;
import com.wayfare.modules.auth.dto.LoginRequest;
import com.wayfare.modules.auth.dto.RegisterRequest;
import com.wayfare.modules.auth.service.AuthService;
import com.wayfare.modules.admin.dto.EffectivePermissionsDto;
import com.wayfare.modules.admin.service.PermissionService;
import com.wayfare.entity.User;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.repository.UserRepository;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/auth")
@CrossOrigin(origins = "*")
@Slf4j
public class AuthController {

    private final AuthService authService;
    private final PermissionService permissionService;
    private final UserRepository userRepository;

    public AuthController(AuthService authService, PermissionService permissionService, UserRepository userRepository) {
        this.authService = authService;
        this.permissionService = permissionService;
        this.userRepository = userRepository;
    }

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<AuthResponse>> register(@Valid @RequestBody RegisterRequest request, HttpServletRequest httpRequest) {
        log.info("REST request to register new user with email: {}", request.getEmail());
        AuthResponse response = authService.register(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Đăng ký tài khoản thành công!", response));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<AuthResponse>> login(@Valid @RequestBody LoginRequest request, HttpServletRequest httpRequest) {
        log.info("REST request to login user with email: {}", request.getEmail());
        AuthResponse response = authService.login(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Đăng nhập thành công!", response));
    }

    @PostMapping("/google")
    public ResponseEntity<ApiResponse<AuthResponse>> googleLogin(@Valid @RequestBody GoogleAuthRequest request, HttpServletRequest httpRequest) {
        log.info("REST request to authenticate with Google OAuth token");
        AuthResponse response = authService.loginWithGoogle(request, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Đăng nhập bằng tài khoản Google thành công! 🎉", response));
    }

    @GetMapping("/me/permissions")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<EffectivePermissionsDto>> getMyPermissions(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để xem quyền của tài khoản.");
        }
        User user = userRepository.findByEmail(authentication.getName())
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy tài khoản đang đăng nhập."));
        return ResponseEntity.ok(ApiResponse.success(
                "Lấy quyền hiệu lực thành công.",
                permissionService.getEffectivePermissions(user.getId())
        ));
    }

    @PostMapping("/logout")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<ApiResponse<Void>> logout(
            org.springframework.security.core.Authentication authentication,
            HttpServletRequest httpRequest) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để đăng xuất.");
        }
        String bearer = httpRequest.getHeader("Authorization");
        String rawToken = (bearer != null && bearer.startsWith("Bearer ")) ? bearer.substring(7) : null;
        log.info("REST request to logout principal: {}", authentication.getName());
        authService.logout(authentication.getName(), httpRequest, rawToken);
        return ResponseEntity.ok(ApiResponse.success("Đăng xuất thành công!", null));
    }

    @PostMapping("/forgot-password")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> forgotPassword(
            @Valid @RequestBody com.wayfare.modules.auth.dto.ForgotPasswordRequest request) {
        log.info("REST request forgot password for email: {}", request.getEmail());
        java.util.Map<String, Object> result = authService.forgotPassword(request);
        return ResponseEntity.ok(ApiResponse.success("Mã xác thực OTP đã được gửi đến email của bạn!", result));
    }

    @PostMapping("/verify-otp")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> verifyOtp(
            @Valid @RequestBody com.wayfare.modules.auth.dto.VerifyOtpRequest request) {
        log.info("REST request verify OTP for email: {}", request.getEmail());
        java.util.Map<String, Object> result = authService.verifyOtp(request);
        return ResponseEntity.ok(ApiResponse.success("Xác thực mã OTP thành công!", result));
    }

    @PostMapping("/reset-password")
    public ResponseEntity<ApiResponse<Void>> resetPassword(
            @Valid @RequestBody com.wayfare.modules.auth.dto.ResetPasswordRequest request) {
        log.info("REST request reset password for email: {}", request.getEmail());
        authService.resetPassword(request);
        return ResponseEntity.ok(ApiResponse.success("Đặt lại mật khẩu thành công! Bạn có thể đăng nhập bằng mật khẩu mới.", null));
    }
}


