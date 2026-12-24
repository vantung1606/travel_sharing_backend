package com.wayfare.modules.telegram.controller;

import com.wayfare.common.dto.ApiResponse;
import com.wayfare.common.util.VietnamTimeUtils;
import com.wayfare.entity.AuditLog;
import com.wayfare.entity.Place;
import com.wayfare.entity.Post;
import com.wayfare.entity.Report;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.place.service.PlaceService;
import com.wayfare.modules.report.service.ReportService;
import com.wayfare.modules.telegram.service.TelegramInitDataValidator;
import com.wayfare.modules.telegram.service.TelegramNotificationService;
import com.wayfare.repository.AuditLogRepository;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.ReportRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/webhooks/telegram/miniapp")
@RequiredArgsConstructor
@Slf4j
public class TelegramMiniAppController {

    private final TelegramNotificationService telegramService;
    private final TelegramInitDataValidator initDataValidator;
    private final PlaceService placeService;
    private final ReportService reportService;
    private final PlaceRepository placeRepository;
    private final ReportRepository reportRepository;
    private final PostRepository postRepository;
    private final UserRepository userRepository;
    private final ItineraryRepository itineraryRepository;
    private final AuditLogRepository auditLogRepository;
    private final ActivityLogService activityLogService;

    private TelegramInitDataValidator.ValidatedAdmin requireAdmin(String initData) {
        TelegramInitDataValidator.ValidatedAdmin validated =
                initDataValidator.validate(initData, telegramService.getBotToken());
        if (validated == null) {
            return null;
        }
        if (!telegramService.isAllowedAdmin(validated.userId())) {
            log.warn("Telegram Mini App denied unauthorized userId={}", validated.userId());
            return null;
        }
        return validated;
    }

    private ResponseEntity<ApiResponse<?>> unauthorized() {
        return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
                .body(ApiResponse.error("Phiên Telegram Admin không hợp lệ hoặc đã hết hạn."));
    }

    @GetMapping("/stats")
    public ResponseEntity<ApiResponse<?>> getStats(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();

        Map<String, Object> data = new LinkedHashMap<>();
        data.put("users", userRepository.count());
        data.put("activePlaces", placeRepository.countByStatus("ACTIVE"));
        data.put("pendingPlaces", placeRepository.countByStatus("PENDING_APPROVAL"));
        data.put("publicPosts", postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE"));
        data.put("pendingPosts", postRepository.countByStatus("PENDING_APPROVAL"));
        data.put("publicItineraries", itineraryRepository.countPublic());
        data.put("pendingReports", reportRepository.countByStatus("PENDING"));
        data.put("adminName", admin.firstName());
        data.put("adminUsername", admin.username());
        return ResponseEntity.ok(ApiResponse.success("OK", data));
    }

    @GetMapping("/places/pending")
    public ResponseEntity<ApiResponse<?>> getPendingPlaces(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData
    ) {
        if (requireAdmin(initData) == null) return unauthorized();
        List<Map<String, Object>> list = placeRepository.findByStatus("PENDING_APPROVAL").stream()
                .map(p -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", p.getId());
                    m.put("name", p.getName());
                    m.put("categoryName", p.getCategoryName());
                    m.put("address", p.getAddress());
                    m.put("city", p.getCity());
                    m.put("coverImageUrl", p.getCoverImageUrl());
                    m.put("aiModerationStatus", p.getAiModerationStatus());
                    m.put("aiModerationNote", p.getAiModerationNote());
                    m.put("ownerName", p.getOwner() != null ? p.getOwner().getFullName() : "Ẩn danh");
                    m.put("createdAt", p.getCreatedAt());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success("OK", list));
    }

    @PostMapping("/places/{id}/approve")
    public ResponseEntity<ApiResponse<?>> approvePlace(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @PathVariable Long id
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();
        placeService.approvePlace(id);
        recordAudit(null, "PLACE_APPROVE_MINIAPP", "Admin @" + admin.username() + " đã duyệt địa điểm #" + id + " qua Telegram Mini App.");
        return ResponseEntity.ok(ApiResponse.success("Đã duyệt địa điểm #" + id, null));
    }

    @PostMapping("/places/{id}/reject")
    public ResponseEntity<ApiResponse<?>> rejectPlace(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, String> body
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();
        String reason = (body != null && body.get("reason") != null && !body.get("reason").isBlank())
                ? body.get("reason").trim()
                : "Từ chối qua Telegram Mini App bởi @" + admin.username();
        placeService.rejectPlace(id, reason);
        recordAudit(null, "PLACE_REJECT_MINIAPP", "Admin @" + admin.username() + " đã từ chối địa điểm #" + id + " qua Telegram Mini App.");
        return ResponseEntity.ok(ApiResponse.success("Đã từ chối địa điểm #" + id, null));
    }

    @GetMapping("/reports/pending")
    public ResponseEntity<ApiResponse<?>> getPendingReports(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData
    ) {
        if (requireAdmin(initData) == null) return unauthorized();
        List<Map<String, Object>> list = reportRepository.findByStatusOrderByCreatedAtDesc("PENDING").stream()
                .map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", r.getId());
                    m.put("targetType", r.getTargetType());
                    m.put("targetId", r.getTargetId());
                    m.put("targetTitle", r.getTargetTitle());
                    m.put("category", r.getCategory());
                    m.put("reason", r.getReason());
                    m.put("reporterName", r.getReporter() != null ? r.getReporter().getFullName() : "Ẩn danh");
                    m.put("createdAt", r.getCreatedAt());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success("OK", list));
    }

    @PostMapping("/reports/{id}/{action}")
    public ResponseEntity<ApiResponse<?>> handleReport(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @PathVariable Long id,
            @PathVariable String action
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();
        boolean isResolve = "resolve".equalsIgnoreCase(action);
        String resolvedAction = isResolve ? "RESOLVE" : "DISMISS";
        String notes = (isResolve ? "Đã xử lý" : "Đã bác bỏ") + " qua Telegram Mini App bởi @" + admin.username();
        reportService.resolveReport(id, resolvedAction, notes, resolveAdminEmail());
        recordAudit(null, isResolve ? "REPORT_RESOLVE_MINIAPP" : "REPORT_DISMISS_MINIAPP",
                "Admin @" + admin.username() + " đã " + (isResolve ? "XỬ LÝ" : "BÁC BỎ") + " báo cáo #" + id + " qua Telegram Mini App.");
        return ResponseEntity.ok(ApiResponse.success((isResolve ? "Đã xử lý" : "Đã bác bỏ") + " báo cáo #" + id, null));
    }

    @GetMapping("/posts/pending")
    public ResponseEntity<ApiResponse<?>> getPendingPosts(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData
    ) {
        if (requireAdmin(initData) == null) return unauthorized();
        List<Map<String, Object>> list = postRepository.findByStatusOrderByCreatedAtDesc("PENDING_APPROVAL").stream()
                .map(p -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", p.getId());
                    m.put("title", p.getTitle());
                    String firstImage = null;
                    if (p.getImages() != null && !p.getImages().isBlank()) {
                        firstImage = p.getImages().split(";;;")[0].trim();
                    }
                    m.put("imageUrl", firstImage);
                    m.put("authorName", p.getAuthor() != null ? p.getAuthor().getFullName() : "Ẩn danh");
                    m.put("category", p.getCategory());
                    m.put("createdAt", p.getCreatedAt());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success("OK", list));
    }

    @PostMapping("/posts/{id}/{action}")
    public ResponseEntity<ApiResponse<?>> handlePost(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @PathVariable Long id,
            @PathVariable String action
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();
        Post post = postRepository.findById(id).orElse(null);
        if (post == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error("Không tìm thấy bài viết #" + id));
        }
        boolean approve = "approve".equalsIgnoreCase(action);
        post.setStatus(approve ? "ACTIVE" : "HIDDEN");
        post.setUpdatedAt(LocalDateTime.now(VietnamTimeUtils.VIETNAM_ZONE));
        postRepository.save(post);
        recordAudit(post.getAuthor(), approve ? "POST_APPROVE_MINIAPP" : "POST_HIDE_MINIAPP",
                "Admin @" + admin.username() + " đã " + (approve ? "DUYỆT HIỆN" : "ẨN") + " bài viết #" + id + " qua Telegram Mini App.");
        return ResponseEntity.ok(ApiResponse.success((approve ? "Đã duyệt" : "Đã ẩn") + " bài viết #" + id, null));
    }

    @GetMapping("/users")
    public ResponseEntity<ApiResponse<?>> searchUsers(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @RequestParam(value = "q", required = false, defaultValue = "") String query
    ) {
        if (requireAdmin(initData) == null) return unauthorized();
        String kw = query.trim().isEmpty() ? null : query.trim();
        List<Map<String, Object>> list = userRepository.searchUsers(kw, null, null).stream()
                .limit(20)
                .map(u -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", u.getId());
                    m.put("fullName", u.getFullName());
                    m.put("email", u.getEmail());
                    m.put("handle", u.getHandle());
                    m.put("tier", u.getTier());
                    m.put("status", u.getStatus());
                    m.put("isLocked", Boolean.TRUE.equals(u.getIsLocked()));
                    m.put("roles", u.getRoles() == null ? List.of() : u.getRoles().stream().map(r -> r.getName()).toList());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success("OK", list));
    }

    @PostMapping("/users/{id}/{action}")
    public ResponseEntity<ApiResponse<?>> toggleUserLock(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData,
            @PathVariable Long id,
            @PathVariable String action
    ) {
        TelegramInitDataValidator.ValidatedAdmin admin = requireAdmin(initData);
        if (admin == null) return unauthorized();
        User user = userRepository.findById(id).orElse(null);
        if (user == null) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND).body(ApiResponse.error("Không tìm thấy người dùng #" + id));
        }
        boolean lock = "lock".equalsIgnoreCase(action);
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
        if (lock && isAdmin) {
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body(ApiResponse.error("Không được khóa tài khoản ROLE_ADMIN."));
        }
        user.setIsLocked(lock);
        user.setStatus(lock ? "LOCKED" : "ACTIVE");
        if (lock) {
            user.setTokenInvalidBefore(LocalDateTime.now(VietnamTimeUtils.VIETNAM_ZONE));
        }
        userRepository.save(user);
        recordAudit(user, lock ? "USER_LOCK_MINIAPP" : "USER_UNLOCK_MINIAPP",
                "Admin @" + admin.username() + " đã " + (lock ? "KHÓA" : "MỞ KHÓA") + " tài khoản " + user.getEmail() + " qua Telegram Mini App.");
        return ResponseEntity.ok(ApiResponse.success((lock ? "Đã khóa " : "Đã mở khóa ") + user.getEmail(), null));
    }

    @GetMapping("/logs")
    public ResponseEntity<ApiResponse<?>> getLogs(
            @RequestHeader(value = "X-Telegram-Init-Data", required = false) String initData
    ) {
        if (requireAdmin(initData) == null) return unauthorized();
        List<Map<String, Object>> list = auditLogRepository.findTop10ByOrderByCreatedAtDesc().stream()
                .map(l -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("id", l.getId());
                    m.put("action", l.getAction());
                    m.put("details", l.getDetails());
                    m.put("userEmail", l.getUserEmail());
                    m.put("createdAt", l.getCreatedAt());
                    return m;
                })
                .collect(Collectors.toList());
        return ResponseEntity.ok(ApiResponse.success("OK", list));
    }

    private void recordAudit(User subject, String action, String details) {
        try {
            activityLogService.recordLog(subject, action, details, null);
        } catch (Exception e) {
            log.warn("Failed to record Mini App audit log {}: {}", action, e.getMessage());
        }
    }

    private String resolveAdminEmail() {
        List<User> admins = userRepository.searchUsers(null, null, "ROLE_ADMIN");
        return (!admins.isEmpty() && admins.get(0).getEmail() != null)
                ? admins.get(0).getEmail()
                : "admin@gmail.com";
    }
}

