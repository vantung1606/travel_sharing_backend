package com.wayfare.modules.auth.service;

import com.wayfare.modules.admin.service.ActivityLogService;

import com.wayfare.modules.auth.dto.AuthResponse;
import com.wayfare.modules.auth.dto.GoogleAuthRequest;
import com.wayfare.modules.auth.dto.LoginRequest;
import com.wayfare.modules.auth.dto.RegisterRequest;
import com.wayfare.entity.Role;
import com.wayfare.entity.User;
import com.wayfare.repository.RoleRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDateTime;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuthService {

    private final UserRepository userRepository;
    private final RoleRepository roleRepository;
    private final PasswordEncoder passwordEncoder;
    private final ActivityLogService activityLogService;
    private final com.wayfare.security.JwtTokenProvider tokenProvider;
    private final GoogleOAuthService googleOAuthService;
    private final org.springframework.beans.factory.ObjectProvider<com.wayfare.modules.admin.service.PermissionService> permissionServiceProvider;
    private final com.wayfare.repository.PasswordResetTokenRepository passwordResetTokenRepository;
    private final ResendEmailService resendEmailService;
    private final com.wayfare.repository.ItineraryRepository itineraryRepository;
    private final com.wayfare.repository.PostRepository postRepository;
    private final com.wayfare.repository.UserFollowRepository userFollowRepository;
    private final com.wayfare.security.TokenRevocationService tokenRevocationService;
    private java.util.concurrent.ConcurrentHashMap<String, Long> forgotPasswordThrottle = new java.util.concurrent.ConcurrentHashMap<>();

    private String resolveEffectiveTier(User user) {
        if (user == null) return "bronze";
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName() != null && r.getName().contains("ADMIN"));
        if (isAdmin) return "diamond";
        String dbRaw = user.getTier() != null ? user.getTier().trim().toLowerCase() : "bronze";
        int dbLevel = "diamond".equals(dbRaw) ? 4 : ("gold".equals(dbRaw) ? 3 : ("silver".equals(dbRaw) ? 2 : 1));
        long itinsCount = user.getId() != null ? itineraryRepository.countByCreatorId(user.getId()) : 0L;
        long postsCount = user.getId() != null ? postRepository.countByAuthorId(user.getId()) : 0L;
        long followersCount = user.getId() != null ? userFollowRepository.countByFollowingId(user.getId()) : 0L;
        long xp = (itinsCount * 60L) + (postsCount * 40L) + (followersCount * 15L);
        int xpLevel = xp >= 800 ? 4 : (xp >= 400 ? 3 : (xp >= 150 ? 2 : 1));
        int finalLevel = Math.max(dbLevel, xpLevel);
        return finalLevel == 4 ? "diamond" : (finalLevel == 3 ? "gold" : (finalLevel == 2 ? "silver" : "bronze"));
    }

    private Set<String> resolvePermissions(String email) {
        if (email == null || email.isBlank()) return Set.of();
        try {
            com.wayfare.modules.admin.service.PermissionService permService = permissionServiceProvider.getIfAvailable();
            if (permService != null) {
                return permService.getEffectivePermissionCodesByEmail(email);
            }
        } catch (Exception e) {
            log.warn("Could not fetch effective permissions for {}: {}", email, e.getMessage());
        }
        return Set.of();
    }

    @Transactional
    public AuthResponse register(RegisterRequest request) {
        return register(request, null);
    }

    @Transactional
    public AuthResponse register(RegisterRequest request, HttpServletRequest httpRequest) {
        log.info("Starting user registration for email: {}", request.getEmail());

        if (userRepository.existsByEmail(request.getEmail())) {
            log.warn("Registration failed. Email already exists: {}", request.getEmail());
            throw new RuntimeException("Email này đã được đăng ký tài khoản trên hệ thống!");
        }

        // Fetch or create ROLE_USER
        Role defaultRole = roleRepository.findByName("ROLE_USER")
                .orElseGet(() -> roleRepository.save(Role.builder()
                        .name("ROLE_USER")
                        .description("Quyền người dùng tiêu chuẩn")
                        .build()));

        // Generate unique handle
        String baseHandle = "@" + request.getEmail().split("@")[0].toLowerCase().replaceAll("[^a-zA-Z0-9_]", "");
        String handle = baseHandle;
        int count = 1;
        while (userRepository.existsByHandle(handle)) {
            handle = baseHandle + count++;
        }

        User newUser = User.builder()
                .fullName(request.getFullName())
                .email(request.getEmail())
                .password(passwordEncoder.encode(request.getPassword()))
                .handle(handle)
                .avatarUrl("https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=300&q=80")
                .isVerified(true)
                .lastLoginAt(LocalDateTime.now())
                .roles(Set.of(defaultRole))
                .build();

        User savedUser = userRepository.save(newUser);
        log.info("User registered successfully. Assigned ID: {}, Handle: {}", savedUser.getId(), savedUser.getHandle());

        activityLogService.recordLog(savedUser, "REGISTER", "Người dùng tạo tài khoản mới: " + savedUser.getEmail(), httpRequest);

        String token = tokenProvider.generateToken(savedUser);

        return AuthResponse.builder()
                .token(token)
                .id(savedUser.getId())
                .email(savedUser.getEmail())
                .fullName(savedUser.getFullName())
                .handle(savedUser.getHandle())
                .avatar(savedUser.getAvatarUrl())
                .tier(resolveEffectiveTier(savedUser))
                .roles(savedUser.getRoles().stream().map(Role::getName).collect(Collectors.toSet()))
                .permissions(resolvePermissions(savedUser.getEmail()))
                .build();
    }

    @Transactional
    public AuthResponse login(LoginRequest request) {
        return login(request, null);
    }

    @Transactional
    public AuthResponse login(LoginRequest request, HttpServletRequest httpRequest) {
        String input = request.getEmail() != null ? request.getEmail().trim() : "";
        log.info("Attempting login for identifier: {}", input);

        User user = userRepository.findByEmail(input)
                .or(() -> userRepository.findByHandle(input.startsWith("@") ? input : "@" + input))
                .or(() -> userRepository.findByHandle(input))
                .or(() -> !input.contains("@") ? userRepository.findByEmail(input + "@gmail.com") : Optional.empty())
                .orElseThrow(() -> {
                    log.warn("Login failed. User not found for identifier: {}", input);
                    return new RuntimeException("Email hoặc mật khẩu không chính xác!");
                });

        boolean passwordMatch = passwordEncoder.matches(request.getPassword(), user.getPassword());

        if (!passwordMatch) {
            log.warn("Login failed. Password mismatch for identifier: {}", input);
            throw new RuntimeException("Email hoặc mật khẩu không chính xác!");
        }

        if (Boolean.TRUE.equals(user.getIsLocked()) || "LOCKED".equalsIgnoreCase(user.getStatus())) {
            log.warn("Login blocked. Account is locked: {}", user.getEmail());
            throw new RuntimeException("Tài khoản của bạn đã bị tạm khóa. Vui lòng liên hệ Quản trị viên!");
        }

        user.setLastLoginAt(LocalDateTime.now());
        userRepository.save(user);
        log.info("Login successful for user ID: {}, email: {}. Updated lastLoginAt.", user.getId(), user.getEmail());

        activityLogService.recordLog(user, "LOGIN", "Đăng nhập thành công vào hệ thống Wayfare", httpRequest);

        String token = tokenProvider.generateToken(user);

        return AuthResponse.builder()
                .token(token)
                .id(user.getId())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .handle(user.getHandle())
                .avatar(user.getAvatarUrl() != null ? user.getAvatarUrl() : "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=300&q=80")
                .tier(resolveEffectiveTier(user))
                .roles(user.getRoles().stream().map(Role::getName).collect(Collectors.toSet()))
                .permissions(resolvePermissions(user.getEmail()))
                .build();
    }

    @Transactional
    public void logout(String email, HttpServletRequest httpRequest) {
        logout(email, httpRequest, null);
    }

    @Transactional
    public void logout(String email, HttpServletRequest httpRequest, String rawAccessToken) {
        log.info("Processing logout request for authenticated principal: {}", email);
        if (email == null || email.isBlank()) {
            activityLogService.recordLog((User) null, "LOGOUT", "Người dùng đã đăng xuất khỏi hệ thống Wayfare", httpRequest);
            return;
        }
        User user = userRepository.findByEmail(email.trim()).orElse(null);
        if (user != null) {
            user.setLastLoginAt(LocalDateTime.now().minusMinutes(15));
            userRepository.save(user);
            if (rawAccessToken != null && !rawAccessToken.isBlank()) {
                java.util.Date expiry = null;
                try {
                    expiry = tokenProvider.getExpiration(rawAccessToken);
                } catch (Exception ignored) {
                    expiry = null;
                }
                tokenRevocationService.revoke(rawAccessToken, user.getId(), expiry);
            }
            log.info("User {} (ID: {}) logged out successfully.", user.getEmail(), user.getId());
        }
        activityLogService.recordLog(user, "LOGOUT", "Người dùng đã đăng xuất khỏi hệ thống Wayfare", httpRequest);
    }

    @Transactional
    public AuthResponse loginWithGoogle(GoogleAuthRequest request, HttpServletRequest httpRequest) {
        log.info("Processing Google OAuth authentication request...");
        GoogleOAuthService.GoogleUserInfo googleUser = googleOAuthService.verifyGoogleToken(request.getIdToken());

        String email = googleUser.getEmail();
        if (email == null || email.isBlank()) {
            throw new RuntimeException("Không nhận diện được địa chỉ email từ tài khoản Google!");
        }
        if (!googleUser.isEmailVerified()) {
            throw new RuntimeException("Tài khoản Google này chưa được xác minh email!");
        }

        User user = userRepository.findByEmail(email).orElse(null);
        boolean isNewUser = false;

        if (user == null) {
            isNewUser = true;
            log.info("Google email {} is not registered in system. Creating new user account...", email);

            Role defaultRole = roleRepository.findByName("ROLE_USER")
                    .orElseGet(() -> roleRepository.save(Role.builder()
                            .name("ROLE_USER")
                            .description("Quyền người dùng tiêu chuẩn")
                            .build()));

            // Generate clean handle
            String baseHandle = "@" + email.split("@")[0].toLowerCase().replaceAll("[^a-zA-Z0-9_]", "");
            String handle = baseHandle;
            int count = 1;
            while (userRepository.existsByHandle(handle)) {
                handle = baseHandle + count++;
            }

            user = User.builder()
                    .fullName(googleUser.getName() != null && !googleUser.getName().isBlank() ? googleUser.getName() : email.split("@")[0])
                    .email(email)
                    .password(passwordEncoder.encode(UUID.randomUUID().toString()))
                    .handle(handle)
                    .avatarUrl(googleUser.getPicture() != null ? googleUser.getPicture() : "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=300&q=80")
                    .isVerified(true)
                    .status("ACTIVE")
                    .isLocked(false)
                    .lastLoginAt(LocalDateTime.now())
                    .roles(Set.of(defaultRole))
                    .build();

            user = userRepository.save(user);
            log.info("User created via Google Sign-In with ID: {}, Handle: {}", user.getId(), user.getHandle());
        } else {
            // Check account status
            if (Boolean.TRUE.equals(user.getIsLocked()) || "LOCKED".equalsIgnoreCase(user.getStatus())) {
                log.warn("Google login rejected: Account {} is currently locked", email);
                throw new RuntimeException("Tài khoản của bạn đã bị khóa bởi Quản trị viên!");
            }

            // Sync avatar if current avatar is empty
            if (googleUser.getPicture() != null && (user.getAvatarUrl() == null || user.getAvatarUrl().isBlank())) {
                user.setAvatarUrl(googleUser.getPicture());
            }
            user.setLastLoginAt(LocalDateTime.now());
            user = userRepository.save(user);
            log.info("User {} logged in via Google Sign-In with ID: {}", email, user.getId());
        }

        // Record audit activity log
        String action = isNewUser ? "REGISTER_GOOGLE" : "LOGIN_GOOGLE";
        String details = isNewUser ? "Đăng ký tài khoản mới qua Google Sign-In: " + email : "Đăng nhập thành công qua Google Sign-In: " + email;
        activityLogService.recordLog(user, action, details, httpRequest);

        // Generate production JWT token
        String token = tokenProvider.generateToken(user);

        return AuthResponse.builder()
                .token(token)
                .id(user.getId())
                .email(user.getEmail())
                .fullName(user.getFullName())
                .handle(user.getHandle())
                .avatar(user.getAvatarUrl() != null ? user.getAvatarUrl() : "https://images.unsplash.com/photo-1534528741775-53994a69daeb?auto=format&fit=crop&w=300&q=80")
                .tier(resolveEffectiveTier(user))
                .roles(user.getRoles().stream().map(Role::getName).collect(Collectors.toSet()))
                .permissions(resolvePermissions(user.getEmail()))
                .build();
    }

    @Transactional
    public Map<String, Object> forgotPassword(com.wayfare.modules.auth.dto.ForgotPasswordRequest request) {
        String email = request.getEmail().trim().toLowerCase();
        log.info("Xử lý yêu cầu quên mật khẩu cho email: {}", email);

        Optional<User> user = userRepository.findByEmail(email);
        long now = System.currentTimeMillis();
        Long lastAttempt = forgotPasswordThrottle.get(email);
        boolean throttled = lastAttempt != null && (now - lastAttempt) < 30_000;
        forgotPasswordThrottle.put(email, now);
        if (user.isPresent() && !throttled) {
            passwordResetTokenRepository.findTopByEmailAndIsUsedFalseOrderByCreatedAtDesc(email)
                    .ifPresent(prev -> {
                        prev.setIsUsed(true);
                        passwordResetTokenRepository.save(prev);
                    });
            int randomPin = 100000 + new java.security.SecureRandom().nextInt(900000);
            String otp = String.valueOf(randomPin);
            com.wayfare.entity.PasswordResetToken token = com.wayfare.entity.PasswordResetToken.builder()
                    .email(email)
                    .otpCode(otp)
                    .expiryTime(LocalDateTime.now().plusMinutes(5))
                    .isUsed(false)
                    .attempts(0)
                    .build();
            passwordResetTokenRepository.save(token);
            ResendEmailService.SendResult sendResult = resendEmailService.sendPasswordResetOtp(email, otp, user.get().getFullName());
            if (!sendResult.isSuccess()) {
                log.warn("Forgot-password email send failed for existing account");
            }
        }

        Map<String, Object> response = new HashMap<>();
        response.put("email", email);
        response.put("expiresInSeconds", 300);
        response.put("emailSent", true);
        response.put("message", "Nếu tài khoản tồn tại, mã xác thực OTP đã được gửi đến email của bạn.");
        return response;
    }

    @Transactional
    public Map<String, Object> verifyOtp(com.wayfare.modules.auth.dto.VerifyOtpRequest request) {
        String email = request.getEmail().trim().toLowerCase();
        String otp = request.getOtp().trim();
        log.info("Xác thực mã OTP cho email: {}", email);

        com.wayfare.entity.PasswordResetToken token = passwordResetTokenRepository
                .findTopByEmailAndIsUsedFalseOrderByCreatedAtDesc(email)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy yêu cầu đặt lại mật khẩu hoặc mã OTP đã hết hạn!"));

        if (LocalDateTime.now().isAfter(token.getExpiryTime())) {
            token.setIsUsed(true);
            passwordResetTokenRepository.save(token);
            throw new RuntimeException("Mã OTP đã hết hạn! Vui lòng yêu cầu gửi lại mã mới.");
        }

        if (token.getAttempts() >= 5) {
            token.setIsUsed(true);
            passwordResetTokenRepository.save(token);
            throw new RuntimeException("Bạn đã nhập sai mã OTP quá 5 lần. Vui lòng yêu cầu gửi mã mới!");
        }

        if (!token.getOtpCode().equals(otp)) {
            token.setAttempts(token.getAttempts() + 1);
            passwordResetTokenRepository.save(token);
            int remaining = 5 - token.getAttempts();
            throw new RuntimeException("Mã OTP không chính xác! Bạn còn " + remaining + " lần thử.");
        }

        // OTP hợp lệ: cấp resetToken dùng 1 lần trong 10 phút
        String resetToken = UUID.randomUUID().toString();
        token.setResetToken(resetToken);
        token.setExpiryTime(LocalDateTime.now().plusMinutes(10));
        passwordResetTokenRepository.save(token);

        Map<String, Object> response = new HashMap<>();
        response.put("email", email);
        response.put("resetToken", resetToken);
        return response;
    }

    @Transactional
    public void resetPassword(com.wayfare.modules.auth.dto.ResetPasswordRequest request) {
        String email = request.getEmail().trim().toLowerCase();
        String resetToken = request.getResetToken().trim();
        log.info("Đặt lại mật khẩu mới cho email: {}", email);

        com.wayfare.entity.PasswordResetToken token = passwordResetTokenRepository
                .findByResetTokenAndIsUsedFalse(resetToken)
                .orElseThrow(() -> new RuntimeException("Mã xác thực không hợp lệ hoặc đã qua sử dụng!"));

        if (!token.getEmail().equalsIgnoreCase(email)) {
            throw new RuntimeException("Thông tin xác thực không trùng khớp!");
        }

        if (LocalDateTime.now().isAfter(token.getExpiryTime())) {
            token.setIsUsed(true);
            passwordResetTokenRepository.save(token);
            throw new RuntimeException("Phiên đặt lại mật khẩu đã hết hạn. Vui lòng thực hiện lại từ đầu.");
        }

        User user = userRepository.findByEmail(email)
                .orElseThrow(() -> new com.wayfare.exception.ResourceNotFoundException("Tài khoản không tồn tại!"));

        user.setPassword(passwordEncoder.encode(request.getNewPassword().trim()));
        user.setTokenInvalidBefore(LocalDateTime.now());
        userRepository.save(user);

        token.setIsUsed(true);
        passwordResetTokenRepository.save(token);
        log.info("Đặt lại mật khẩu thành công cho tài khoản: {}", email);
    }
}
