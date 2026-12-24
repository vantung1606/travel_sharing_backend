package com.wayfare.modules.telegram.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.wayfare.common.util.VietnamTimeUtils;
import com.wayfare.entity.AuditLog;
import com.wayfare.entity.Place;
import com.wayfare.entity.Post;
import com.wayfare.entity.Report;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.place.service.PlaceService;
import com.wayfare.modules.report.service.ReportService;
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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@RestController
@RequestMapping("/api/webhooks/telegram")
@RequiredArgsConstructor
@Slf4j
public class TelegramWebhookController {

    private static final DateTimeFormatter LOG_TIME_FMT = DateTimeFormatter.ofPattern("dd/MM HH:mm");

    private final TelegramNotificationService telegramService;
    private final PlaceService placeService;
    private final ReportService reportService;
    private final NotificationService notificationService;
    private final PlaceRepository placeRepository;
    private final ReportRepository reportRepository;
    private final UserRepository userRepository;
    private final PostRepository postRepository;
    private final ItineraryRepository itineraryRepository;
    private final AuditLogRepository auditLogRepository;
    private final ActivityLogService activityLogService;

    private final ConcurrentHashMap<String, String> pendingBroadcasts = new ConcurrentHashMap<>();

    @PostMapping
    public ResponseEntity<String> handleUpdate(
            @RequestHeader(value = "X-Telegram-Bot-Api-Secret-Token", required = false) String secretHeader,
            @RequestBody(required = false) JsonNode update
    ) {
        String expectedSecret = telegramService.getWebhookSecret();
        if (expectedSecret == null || expectedSecret.isBlank()) {
            log.warn("Telegram webhook rejected: TELEGRAM_WEBHOOK_SECRET is not configured.");
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body("Webhook secret not configured");
        }
        if (!isValidSecret(expectedSecret, secretHeader)) {
            log.warn("Telegram webhook rejected: invalid secret token header.");
            return ResponseEntity.status(HttpStatus.FORBIDDEN).body("Forbidden");
        }
        if (update == null || update.isNull()) {
            return ResponseEntity.ok("OK");
        }

        try {
            if (update.has("callback_query")) {
                handleCallbackQuery(update.get("callback_query"));
            } else if (update.has("message")) {
                handleMessage(update.get("message"));
            }
        } catch (Exception e) {
            log.error("Error processing Telegram webhook update: {}", e.getMessage(), e);
        }

        // Luôn trả 200 OK sau khi xác thực hợp lệ để Telegram không retry lặp vô hạn
        return ResponseEntity.ok("OK");
    }

    private void handleMessage(JsonNode message) {
        if (message == null || !message.has("chat") || !message.has("text")) {
            return;
        }
        String chatId = message.get("chat").path("id").asText("");
        if (!telegramService.isAllowedAdmin(chatId)) {
            log.warn("Ignored Telegram command from unauthorized chatId={}", chatId);
            return;
        }

        String rawText = message.get("text").asText("").trim();
        String[] parts = rawText.split("\\s+", 2);
        String command = parts[0].toLowerCase();
        String argument = parts.length > 1 ? parts[1].trim() : "";

        // Bỏ hậu tố @botname nếu gửi trong group chat
        int atIdx = command.indexOf('@');
        if (atIdx > 0) {
            command = command.substring(0, atIdx);
        }
        String adminUsername = message.path("from").path("username").asText("Admin");

        log.info("Processing Telegram admin command '{}' from chatId={}", command, chatId);

        switch (command) {
            case "/start", "/help" -> sendHelp(chatId);
            case "/app" -> telegramService.sendMiniAppButton(
                    chatId,
                    "📱 <b>WAYFARE ADMIN MINI APP</b>\nBấm nút bên dưới để mở giao diện quản trị trực quan ngay trong Telegram:",
                    "🚀 Mở Bảng Quản Trị"
            );
            case "/stats" -> sendStats(chatId);
            case "/pending" -> sendPendingPlaces(chatId);
            case "/reports" -> sendPendingReports(chatId);
            case "/posts_pending" -> sendPendingPosts(chatId);
            case "/user" -> sendUserInfo(chatId, argument);
            case "/ban" -> toggleUserLock(chatId, argument, true, adminUsername);
            case "/unban" -> toggleUserLock(chatId, argument, false, adminUsername);
            case "/logs" -> sendRecentLogs(chatId);
            case "/broadcast" -> previewBroadcast(chatId, argument);
            default -> telegramService.sendMessage(
                    chatId,
                    "Lệnh không hợp lệ. Gõ /help để xem danh sách lệnh quản trị Wayfare.",
                    null
            );
        }
    }

    private void handleCallbackQuery(JsonNode callbackQuery) {
        String callbackId = callbackQuery.path("id").asText("");
        String data = callbackQuery.path("data").asText("");
        JsonNode msgNode = callbackQuery.path("message");
        String chatId = msgNode.path("chat").path("id").asText("");
        long messageId = msgNode.path("message_id").asLong(0L);
        String adminUsername = callbackQuery.path("from").path("username").asText("Admin");

        if (!telegramService.isAllowedAdmin(chatId)) {
            log.warn("Rejected Telegram callback from unauthorized chatId={}", chatId);
            telegramService.answerCallbackQuery(callbackId, "Bạn không có quyền quản trị.", true);
            return;
        }

        log.info("Processing Telegram callback '{}' from admin=@{} (chatId={})", data, adminUsername, chatId);

        if (data.startsWith("approve_place:")) {
            handlePlaceDecision(callbackId, chatId, messageId, adminUsername, data.substring("approve_place:".length()), true);
        } else if (data.startsWith("reject_place:")) {
            handlePlaceDecision(callbackId, chatId, messageId, adminUsername, data.substring("reject_place:".length()), false);
        } else if (data.startsWith("resolve_report:")) {
            handleReportDecision(callbackId, chatId, messageId, adminUsername, data.substring("resolve_report:".length()), true);
        } else if (data.startsWith("dismiss_report:")) {
            handleReportDecision(callbackId, chatId, messageId, adminUsername, data.substring("dismiss_report:".length()), false);
        } else if (data.startsWith("approve_post:")) {
            handlePostDecision(callbackId, chatId, messageId, adminUsername, data.substring("approve_post:".length()), true);
        } else if (data.startsWith("hide_post:")) {
            handlePostDecision(callbackId, chatId, messageId, adminUsername, data.substring("hide_post:".length()), false);
        } else if (data.startsWith("broadcast_send:")) {
            handleBroadcastDecision(callbackId, chatId, messageId, adminUsername, data.substring("broadcast_send:".length()), true);
        } else if (data.startsWith("broadcast_cancel:")) {
            handleBroadcastDecision(callbackId, chatId, messageId, adminUsername, data.substring("broadcast_cancel:".length()), false);
        } else {
            telegramService.answerCallbackQuery(callbackId, "Hành động không được hỗ trợ.", false);
        }
    }

    private void handlePlaceDecision(
            String callbackId, String chatId, long messageId, String adminUsername, String idText, boolean approve
    ) {
        Long placeId = parseId(idText);
        if (placeId == null) {
            telegramService.answerCallbackQuery(callbackId, "ID địa điểm không hợp lệ.", true);
            return;
        }
        Place place = placeRepository.findById(placeId).orElse(null);
        if (place == null) {
            telegramService.answerCallbackQuery(callbackId, "Không tìm thấy địa điểm #" + placeId, true);
            return;
        }
        if (!"PENDING_APPROVAL".equalsIgnoreCase(place.getStatus())) {
            telegramService.answerCallbackQuery(callbackId, "Địa điểm đã được xử lý trước đó (" + place.getStatus() + ").", true);
            if (messageId > 0) {
                telegramService.editMessageText(
                        chatId, messageId,
                        "ℹ️ Địa điểm <b>" + TelegramNotificationService.escapeHtml(place.getName())
                                + "</b> (#" + placeId + ") đã ở trạng thái: <b>" + TelegramNotificationService.escapeHtml(place.getStatus()) + "</b>."
                );
            }
            return;
        }

        try {
            if (approve) {
                placeService.approvePlace(placeId);
                recordAuditLog(place.getOwner(), "PLACE_APPROVE_TELEGRAM",
                        "Admin @" + adminUsername + " đã DUYỆT địa điểm '" + place.getName() + "' (#" + placeId + ") qua Telegram Bot.");
                telegramService.answerCallbackQuery(callbackId, "Đã duyệt địa điểm #" + placeId, false);
                if (messageId > 0) {
                    telegramService.editMessageText(
                            chatId, messageId,
                            "✅ <b>ĐÃ DUYỆT</b> địa điểm <b>" + TelegramNotificationService.escapeHtml(place.getName())
                                    + "</b> (#" + placeId + ")\n• Xử lý bởi: @" + TelegramNotificationService.escapeHtml(adminUsername) + " (Telegram)"
                    );
                }
            } else {
                placeService.rejectPlace(placeId, "Từ chối nhanh bởi Quản trị viên qua Telegram Bot");
                recordAuditLog(place.getOwner(), "PLACE_REJECT_TELEGRAM",
                        "Admin @" + adminUsername + " đã TỪ CHỐI địa điểm '" + place.getName() + "' (#" + placeId + ") qua Telegram Bot.");
                telegramService.answerCallbackQuery(callbackId, "Đã từ chối địa điểm #" + placeId, false);
                if (messageId > 0) {
                    telegramService.editMessageText(
                            chatId, messageId,
                            "❌ <b>ĐÃ TỪ CHỐI</b> địa điểm <b>" + TelegramNotificationService.escapeHtml(place.getName())
                                    + "</b> (#" + placeId + ")\n• Xử lý bởi: @" + TelegramNotificationService.escapeHtml(adminUsername) + " (Telegram)"
                    );
                }
            }
        } catch (Exception e) {
            log.error("Failed to {} place #{} via Telegram: {}", approve ? "approve" : "reject", placeId, e.getMessage(), e);
            telegramService.answerCallbackQuery(callbackId, "Lỗi khi xử lý địa điểm #" + placeId, true);
        }
    }

    private void handleReportDecision(
            String callbackId, String chatId, long messageId, String adminUsername, String idText, boolean resolve
    ) {
        Long reportId = parseId(idText);
        if (reportId == null) {
            telegramService.answerCallbackQuery(callbackId, "ID báo cáo không hợp lệ.", true);
            return;
        }
        Report report = reportRepository.findById(reportId).orElse(null);
        if (report == null) {
            telegramService.answerCallbackQuery(callbackId, "Không tìm thấy báo cáo #" + reportId, true);
            return;
        }
        if (!"PENDING".equalsIgnoreCase(report.getStatus())) {
            telegramService.answerCallbackQuery(callbackId, "Báo cáo đã xử lý (" + report.getStatus() + ").", true);
            if (messageId > 0) {
                telegramService.editMessageText(
                        chatId, messageId,
                        "ℹ️ Báo cáo #" + reportId + " đã ở trạng thái: <b>" + TelegramNotificationService.escapeHtml(report.getStatus()) + "</b>."
                );
            }
            return;
        }

        try {
            String action = resolve ? "RESOLVE" : "DISMISS";
            String notes = (resolve ? "Đã xử lý" : "Đã bác bỏ") + " qua Telegram Bot bởi @" + adminUsername;
            reportService.resolveReport(reportId, action, notes, resolveAdminEmail());
            recordAuditLog(null, resolve ? "REPORT_RESOLVE_TELEGRAM" : "REPORT_DISMISS_TELEGRAM",
                    "Admin @" + adminUsername + " đã " + (resolve ? "XỬ LÝ" : "BÁC BỎ") + " báo cáo #" + reportId + " qua Telegram Bot.");

            telegramService.answerCallbackQuery(callbackId, (resolve ? "Đã xử lý" : "Đã bác bỏ") + " báo cáo #" + reportId, false);
            if (messageId > 0) {
                telegramService.editMessageText(
                        chatId, messageId,
                        (resolve ? "✅ <b>ĐÃ XỬ LÝ</b>" : "↩️ <b>ĐÃ BÁC BỎ</b>")
                                + " báo cáo #" + reportId + " [" + TelegramNotificationService.escapeHtml(report.getTargetType()) + "]\n"
                                + "• Xử lý bởi: @" + TelegramNotificationService.escapeHtml(adminUsername) + " (Telegram)"
                );
            }
        } catch (Exception e) {
            log.error("Failed to {} report #{} via Telegram: {}", resolve ? "resolve" : "dismiss", reportId, e.getMessage(), e);
            telegramService.answerCallbackQuery(callbackId, "Lỗi khi xử lý báo cáo #" + reportId, true);
        }
    }

    private void handlePostDecision(
            String callbackId, String chatId, long messageId, String adminUsername, String idText, boolean approve
    ) {
        Long postId = parseId(idText);
        if (postId == null) {
            telegramService.answerCallbackQuery(callbackId, "ID bài viết không hợp lệ.", true);
            return;
        }
        Post post = postRepository.findById(postId).orElse(null);
        if (post == null) {
            telegramService.answerCallbackQuery(callbackId, "Không tìm thấy bài viết #" + postId, true);
            return;
        }

        try {
            post.setStatus(approve ? "ACTIVE" : "HIDDEN");
            post.setUpdatedAt(LocalDateTime.now(VietnamTimeUtils.VIETNAM_ZONE));
            postRepository.save(post);
            recordAuditLog(post.getAuthor(), approve ? "POST_APPROVE_TELEGRAM" : "POST_HIDE_TELEGRAM",
                    "Admin @" + adminUsername + " đã " + (approve ? "DUYỆT HIỆN" : "ẨN") + " bài viết #" + postId + " qua Telegram Bot.");

            telegramService.answerCallbackQuery(callbackId, (approve ? "Đã duyệt" : "Đã ẩn") + " bài viết #" + postId, false);
            if (messageId > 0) {
                telegramService.editMessageText(
                        chatId, messageId,
                        (approve ? "✅ <b>ĐÃ DUYỆT HIỆN</b>" : "🗑 <b>ĐÃ ẨN</b>")
                                + " bài viết #" + postId + "\n• Xử lý bởi: @" + TelegramNotificationService.escapeHtml(adminUsername) + " (Telegram)"
                );
            }
        } catch (Exception e) {
            log.error("Failed to update post #{} via Telegram: {}", postId, e.getMessage(), e);
            telegramService.answerCallbackQuery(callbackId, "Lỗi khi xử lý bài viết #" + postId, true);
        }
    }

    private void handleBroadcastDecision(
            String callbackId, String chatId, long messageId, String adminUsername, String token, boolean confirm
    ) {
        String content = pendingBroadcasts.remove(token);
        if (content == null) {
            telegramService.answerCallbackQuery(callbackId, "Yêu cầu gửi đã hết hạn hoặc đã xử lý.", true);
            return;
        }
        if (!confirm) {
            telegramService.answerCallbackQuery(callbackId, "Đã hủy gửi thông báo.", false);
            if (messageId > 0) {
                telegramService.editMessageText(chatId, messageId, "❌ <b>ĐÃ HỦY</b> gửi thông báo toàn hệ thống.");
            }
            return;
        }

        try {
            int sentCount = notificationService.sendBroadcastNotification("SYSTEM", content, "/", resolveAdminEmail());
            recordAuditLog(null, "BROADCAST_TELEGRAM",
                    "Admin @" + adminUsername + " gửi thông báo toàn hệ thống tới " + sentCount + " người dùng qua Telegram: " + TelegramNotificationService.truncate(content, 120));
            telegramService.answerCallbackQuery(callbackId, "Đã gửi tới " + sentCount + " người dùng!", false);
            if (messageId > 0) {
                telegramService.editMessageText(
                        chatId, messageId,
                        "📣 <b>ĐÃ GỬI THÔNG BÁO</b> tới <b>" + sentCount + "</b> người dùng.\n"
                                + "• Nội dung: " + TelegramNotificationService.escapeHtml(content)
                );
            }
        } catch (Exception e) {
            log.error("Failed to broadcast notification via Telegram: {}", e.getMessage(), e);
            telegramService.answerCallbackQuery(callbackId, "Lỗi khi gửi thông báo hàng loạt.", true);
        }
    }

    private void sendHelp(String chatId) {
        String text = "🤖 <b>WAYFARE ADMIN BOT</b>\n"
                + "Danh sách lệnh quản trị:\n\n"
                + "• /app — Mở giao diện quản trị trực quan (Mini App)\n"
                + "• /stats — Thống kê nhanh toàn hệ thống\n"
                + "• /pending — Xem &amp; duyệt địa điểm chờ duyệt\n"
                + "• /reports — Xem &amp; xử lý báo cáo vi phạm\n"
                + "• /posts_pending — Xem &amp; duyệt bài viết chờ kiểm duyệt\n"
                + "• /user &lt;email&gt; — Tra cứu thông tin tài khoản\n"
                + "• /ban &lt;email&gt; — Khóa tài khoản (chặn khóa Admin)\n"
                + "• /unban &lt;email&gt; — Mở khóa tài khoản\n"
                + "• /logs — Xem 8 dòng Audit Log mới nhất\n"
                + "• /broadcast &lt;nội dung&gt; — Gửi thông báo toàn hệ thống (có xác nhận)\n"
                + "• /help — Hiện lại hướng dẫn này\n\n"
                + "☀️ Báo cáo tổng kết tự động gửi lúc <b>08:00 sáng</b> mỗi ngày.";
        telegramService.sendMessage(chatId, text, null);
    }

    private void sendStats(String chatId) {
        long users = userRepository.count();
        long activePlaces = placeRepository.countByStatus("ACTIVE");
        long pendingPlaces = placeRepository.countByStatus("PENDING_APPROVAL");
        long posts = postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE");
        long pendingPosts = postRepository.countByStatus("PENDING_APPROVAL");
        long itineraries = itineraryRepository.countPublic();
        long pendingReports = reportRepository.countByStatus("PENDING");

        String text = "📊 <b>THỐNG KÊ HỆ THỐNG WAYFARE</b>\n"
                + "• <b>Người dùng:</b> " + users + "\n"
                + "• <b>Địa điểm đang hoạt động:</b> " + activePlaces + "\n"
                + "• <b>Địa điểm chờ duyệt:</b> " + pendingPlaces + "\n"
                + "• <b>Bài viết công khai:</b> " + posts + "\n"
                + "• <b>Bài viết chờ kiểm duyệt:</b> " + pendingPosts + "\n"
                + "• <b>Lịch trình công khai:</b> " + itineraries + "\n"
                + "• <b>Báo cáo chờ xử lý:</b> " + pendingReports;
        telegramService.sendMessage(chatId, text, null);
    }

    private void sendPendingPlaces(String chatId) {
        List<Place> pending = placeRepository.findByStatus("PENDING_APPROVAL");
        if (pending.isEmpty()) {
            telegramService.sendMessage(chatId, "✅ Hiện không có địa điểm nào chờ duyệt.", null);
            return;
        }
        int limit = Math.min(5, pending.size());
        telegramService.sendMessage(
                chatId,
                "📍 Đang có <b>" + pending.size() + "</b> địa điểm chờ duyệt. Hiển thị <b>" + limit + "</b> mục mới nhất:",
                null
        );
        for (int i = 0; i < limit; i++) {
            Place p = pending.get(i);
            String address = p.getAddress() != null ? p.getAddress() : "";
            String city = p.getCity() != null ? p.getCity() : "";
            String aiNote = p.getAiModerationNote() != null ? p.getAiModerationNote() : "";
            String text = "📍 <b>#" + p.getId() + " — " + TelegramNotificationService.escapeHtml(p.getName()) + "</b>\n"
                    + "• <b>Địa chỉ:</b> " + TelegramNotificationService.escapeHtml(address + (city.isBlank() ? "" : ", " + city)) + "\n"
                    + "• <b>Sơ duyệt AI:</b> " + TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(aiNote, 250));
            telegramService.sendMessage(chatId, text, telegramService.buildPlaceModerationKeyboard(p.getId()));
        }
    }

    private void sendPendingReports(String chatId) {
        List<Report> pending = reportRepository.findByStatusOrderByCreatedAtDesc("PENDING");
        if (pending.isEmpty()) {
            telegramService.sendMessage(chatId, "✅ Hiện không có báo cáo vi phạm nào chờ xử lý.", null);
            return;
        }
        int limit = Math.min(5, pending.size());
        telegramService.sendMessage(
                chatId,
                "🚨 Đang có <b>" + pending.size() + "</b> báo cáo chờ xử lý. Hiển thị <b>" + limit + "</b> mục mới nhất:",
                null
        );
        for (int i = 0; i < limit; i++) {
            Report r = pending.get(i);
            String text = "🚨 <b>#" + r.getId() + " [" + TelegramNotificationService.escapeHtml(r.getTargetType()) + "]</b> "
                    + TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(r.getTargetTitle(), 120)) + "\n"
                    + "• <b>Nhóm:</b> " + TelegramNotificationService.escapeHtml(r.getCategory()) + "\n"
                    + "• <b>Lý do:</b> " + TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(r.getReason(), 200));
            telegramService.sendMessage(chatId, text, telegramService.buildReportModerationKeyboard(r.getId()));
        }
    }

    private void sendPendingPosts(String chatId) {
        List<Post> pending = postRepository.findByStatusOrderByCreatedAtDesc("PENDING_APPROVAL");
        if (pending.isEmpty()) {
            telegramService.sendMessage(chatId, "✅ Hiện không có bài viết nào chờ kiểm duyệt.", null);
            return;
        }
        int limit = Math.min(5, pending.size());
        telegramService.sendMessage(
                chatId,
                "📝 Đang có <b>" + pending.size() + "</b> bài viết chờ kiểm duyệt. Hiển thị <b>" + limit + "</b> mục mới nhất:",
                null
        );
        for (int i = 0; i < limit; i++) {
            Post p = pending.get(i);
            String author = (p.getAuthor() != null && p.getAuthor().getFullName() != null) ? p.getAuthor().getFullName() : "Ẩn danh";
            String text = "📝 <b>Bài viết #" + p.getId() + "</b>\n"
                    + "• <b>Tác giả:</b> " + TelegramNotificationService.escapeHtml(author) + "\n"
                    + "• <b>Tiêu đề:</b> " + TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(p.getTitle(), 160));
            telegramService.sendMessage(chatId, text, telegramService.buildPostModerationKeyboard(p.getId()));
        }
    }

    private void sendUserInfo(String chatId, String emailArg) {
        String email = emailArg.trim().toLowerCase();
        if (email.isEmpty()) {
            telegramService.sendMessage(chatId, "Cú pháp: <code>/user email@domain.com</code>", null);
            return;
        }
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            telegramService.sendMessage(chatId, "❌ Không tìm thấy người dùng với email: <code>" + TelegramNotificationService.escapeHtml(email) + "</code>", null);
            return;
        }
        String roles = user.getRoles() == null ? "NONE" : user.getRoles().stream()
                .map(r -> r.getName())
                .collect(Collectors.joining(", "));
        long postCount = postRepository.countByAuthorId(user.getId());
        String lockState = Boolean.TRUE.equals(user.getIsLocked()) ? "🔒 ĐÃ KHÓA" : "🟢 Hoạt động";

        String text = "👤 <b>THÔNG TIN NGƯỜI DÙNG (#" + user.getId() + ")</b>\n"
                + "• <b>Họ tên:</b> " + TelegramNotificationService.escapeHtml(user.getFullName()) + "\n"
                + "• <b>Email:</b> <code>" + TelegramNotificationService.escapeHtml(user.getEmail()) + "</code>\n"
                + "• <b>Vai trò:</b> " + TelegramNotificationService.escapeHtml(roles) + "\n"
                + "• <b>Hạng:</b> " + TelegramNotificationService.escapeHtml(user.getTier()) + "\n"
                + "• <b>Trạng thái:</b> " + lockState + " (" + TelegramNotificationService.escapeHtml(user.getStatus()) + ")\n"
                + "• <b>Số bài viết:</b> " + postCount;
        telegramService.sendMessage(chatId, text, null);
    }

    private void toggleUserLock(String chatId, String emailArg, boolean lock, String adminUsername) {
        String email = emailArg.trim().toLowerCase();
        if (email.isEmpty()) {
            telegramService.sendMessage(chatId, "Cú pháp: <code>" + (lock ? "/ban" : "/unban") + " email@domain.com</code>", null);
            return;
        }
        User user = userRepository.findByEmail(email).orElse(null);
        if (user == null) {
            telegramService.sendMessage(chatId, "❌ Không tìm thấy người dùng: <code>" + TelegramNotificationService.escapeHtml(email) + "</code>", null);
            return;
        }
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> "ROLE_ADMIN".equalsIgnoreCase(r.getName()));
        if (lock && isAdmin) {
            telegramService.sendMessage(chatId, "⛔ Không được phép khóa tài khoản <b>ROLE_ADMIN</b> qua Telegram Bot.", null);
            return;
        }

        user.setIsLocked(lock);
        user.setStatus(lock ? "LOCKED" : "ACTIVE");
        if (lock) {
            user.setTokenInvalidBefore(LocalDateTime.now(VietnamTimeUtils.VIETNAM_ZONE));
        }
        userRepository.save(user);

        recordAuditLog(user, lock ? "USER_LOCK_TELEGRAM" : "USER_UNLOCK_TELEGRAM",
                "Admin @" + adminUsername + " đã " + (lock ? "KHÓA" : "MỞ KHÓA") + " tài khoản " + user.getEmail() + " qua Telegram Bot.");

        telegramService.sendMessage(
                chatId,
                (lock ? "🔒 <b>ĐÃ KHÓA</b>" : "🔓 <b>ĐÃ MỞ KHÓA</b>")
                        + " tài khoản <code>" + TelegramNotificationService.escapeHtml(user.getEmail()) + "</code>"
                        + (lock ? "\n• Phiên đăng nhập hiện tại đã bị thu hồi ngay." : ""),
                null
        );
    }

    private void sendRecentLogs(String chatId) {
        List<AuditLog> logs = auditLogRepository.findTop10ByOrderByCreatedAtDesc();
        if (logs.isEmpty()) {
            telegramService.sendMessage(chatId, "Chưa có dòng Audit Log nào.", null);
            return;
        }
        int limit = Math.min(8, logs.size());
        StringBuilder sb = new StringBuilder("📜 <b>AUDIT LOG MỚI NHẤT (").append(limit).append(")</b>\n");
        for (int i = 0; i < limit; i++) {
            AuditLog l = logs.get(i);
            String time = l.getCreatedAt() != null ? l.getCreatedAt().format(LOG_TIME_FMT) : "--";
            sb.append("\n• <code>").append(time).append("</code> <b>")
                    .append(TelegramNotificationService.escapeHtml(l.getAction())).append("</b>\n  ")
                    .append(TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(l.getDetails(), 110)));
        }
        telegramService.sendMessage(chatId, sb.toString(), null);
    }

    private void previewBroadcast(String chatId, String message) {
        if (message == null || message.isBlank()) {
            telegramService.sendMessage(chatId, "Cú pháp: <code>/broadcast Nội dung thông báo...</code>", null);
            return;
        }
        String token = UUID.randomUUID().toString().replace("-", "").substring(0, 10);
        pendingBroadcasts.put(token, message.trim());
        long userCount = userRepository.count();
        String text = "📣 <b>XÁC NHẬN GỬI THÔNG BÁO TOÀN HỆ THỐNG</b>\n"
                + "• <b>Số người nhận:</b> ~" + userCount + " người dùng\n"
                + "• <b>Nội dung:</b> " + TelegramNotificationService.escapeHtml(message.trim()) + "\n\n"
                + "Bạn chắc chắn muốn gửi ngay?";
        telegramService.sendMessage(chatId, text, telegramService.buildBroadcastConfirmKeyboard(token));
    }

    private void recordAuditLog(User subject, String action, String description) {
        try {
            activityLogService.recordLog(subject, action, description, null);
        } catch (Exception e) {
            log.warn("Failed to record Telegram audit log {}: {}", action, e.getMessage());
        }
    }

    private String resolveAdminEmail() {
        List<User> admins = userRepository.searchUsers(null, null, "ROLE_ADMIN");
        if (!admins.isEmpty() && admins.get(0).getEmail() != null) {
            return admins.get(0).getEmail();
        }
        return "admin@gmail.com";
    }

    private Long parseId(String text) {
        try {
            return Long.parseLong(text.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private boolean isValidSecret(String expected, String actual) {
        if (actual == null || actual.isBlank()) {
            return false;
        }
        return MessageDigest.isEqual(
                expected.getBytes(StandardCharsets.UTF_8),
                actual.trim().getBytes(StandardCharsets.UTF_8)
        );
    }
}
