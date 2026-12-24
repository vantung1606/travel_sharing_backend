package com.wayfare.modules.telegram.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.wayfare.entity.Place;
import com.wayfare.entity.Report;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.place.service.PlaceService;
import com.wayfare.modules.telegram.service.TelegramNotificationService;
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
import java.util.List;

@RestController
@RequestMapping("/api/webhooks/telegram")
@RequiredArgsConstructor
@Slf4j
public class TelegramWebhookController {

    private final TelegramNotificationService telegramService;
    private final PlaceService placeService;
    private final PlaceRepository placeRepository;
    private final ReportRepository reportRepository;
    private final UserRepository userRepository;
    private final PostRepository postRepository;
    private final ItineraryRepository itineraryRepository;
    private final ActivityLogService activityLogService;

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
        String command = rawText.split("\\s+")[0].toLowerCase();
        // Bỏ hậu tố @botname nếu gửi trong group chat
        int atIdx = command.indexOf('@');
        if (atIdx > 0) {
            command = command.substring(0, atIdx);
        }

        log.info("Processing Telegram admin command '{}' from chatId={}", command, chatId);

        switch (command) {
            case "/start", "/help" -> sendHelp(chatId);
            case "/stats" -> sendStats(chatId);
            case "/pending" -> sendPendingPlaces(chatId);
            case "/reports" -> sendPendingReports(chatId);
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
        } else {
            telegramService.answerCallbackQuery(callbackId, "Hành động không được hỗ trợ.", false);
        }
    }

    private void handlePlaceDecision(
            String callbackId,
            String chatId,
            long messageId,
            String adminUsername,
            String idText,
            boolean approve
    ) {
        Long placeId;
        try {
            placeId = Long.parseLong(idText.trim());
        } catch (NumberFormatException e) {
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
                        chatId,
                        messageId,
                        "ℹ️ Địa điểm <b>" + TelegramNotificationService.escapeHtml(place.getName())
                                + "</b> (#" + placeId + ") đã ở trạng thái: <b>" + TelegramNotificationService.escapeHtml(place.getStatus()) + "</b>."
                );
            }
            return;
        }

        try {
            if (approve) {
                placeService.approvePlace(placeId);
                recordAuditLog(place, "PLACE_APPROVE_TELEGRAM",
                        "Admin @" + adminUsername + " đã DUYỆT địa điểm '" + place.getName() + "' (#" + placeId + ") qua Telegram Bot.");
                telegramService.answerCallbackQuery(callbackId, "Đã duyệt địa điểm #" + placeId, false);
                if (messageId > 0) {
                    telegramService.editMessageText(
                            chatId,
                            messageId,
                            "✅ <b>ĐÃ DUYỆT</b> địa điểm <b>" + TelegramNotificationService.escapeHtml(place.getName())
                                    + "</b> (#" + placeId + ")\n• Xử lý bởi: @" + TelegramNotificationService.escapeHtml(adminUsername) + " (Telegram)"
                    );
                }
            } else {
                placeService.rejectPlace(placeId, "Từ chối nhanh bởi Quản trị viên qua Telegram Bot");
                recordAuditLog(place, "PLACE_REJECT_TELEGRAM",
                        "Admin @" + adminUsername + " đã TỪ CHỐI địa điểm '" + place.getName() + "' (#" + placeId + ") qua Telegram Bot.");
                telegramService.answerCallbackQuery(callbackId, "Đã từ chối địa điểm #" + placeId, false);
                if (messageId > 0) {
                    telegramService.editMessageText(
                            chatId,
                            messageId,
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

    private void recordAuditLog(Place place, String action, String description) {
        try {
            activityLogService.recordLog(place.getOwner(), action, description, null);
        } catch (Exception e) {
            log.warn("Failed to record Telegram audit log {}: {}", action, e.getMessage());
        }
    }

    private void sendHelp(String chatId) {
        String text = "🤖 <b>WAYFARE ADMIN BOT</b>\n"
                + "Danh sách lệnh quản trị nhanh:\n\n"
                + "• /stats — Thống kê nhanh toàn hệ thống\n"
                + "• /pending — Xem &amp; duyệt địa điểm chờ duyệt (tối đa 5)\n"
                + "• /reports — Xem báo cáo vi phạm đang chờ (tối đa 5)\n"
                + "• /help — Hiện lại hướng dẫn này";
        telegramService.sendMessage(chatId, text, null);
    }

    private void sendStats(String chatId) {
        long users = userRepository.count();
        long activePlaces = placeRepository.countByStatus("ACTIVE");
        long pendingPlaces = placeRepository.countByStatus("PENDING_APPROVAL");
        long posts = postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE");
        long itineraries = itineraryRepository.countPublic();
        long pendingReports = reportRepository.countByStatus("PENDING");

        String text = "📊 <b>THỐNG KÊ HỆ THỐNG WAYFARE</b>\n"
                + "• <b>Người dùng:</b> " + users + "\n"
                + "• <b>Địa điểm đang hoạt động:</b> " + activePlaces + "\n"
                + "• <b>Địa điểm chờ duyệt:</b> " + pendingPlaces + "\n"
                + "• <b>Bài viết công khai:</b> " + posts + "\n"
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
        StringBuilder sb = new StringBuilder("🚨 <b>BÁO CÁO CHỜ XỬ LÝ (")
                .append(pending.size())
                .append(")</b>\n");
        for (int i = 0; i < limit; i++) {
            Report r = pending.get(i);
            sb.append("\n• <b>#").append(r.getId()).append(" [")
                    .append(TelegramNotificationService.escapeHtml(r.getTargetType())).append("]</b> ")
                    .append(TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(r.getTargetTitle(), 100)))
                    .append("\n  Lý do: ")
                    .append(TelegramNotificationService.escapeHtml(TelegramNotificationService.truncate(r.getReason(), 120)));
        }
        sb.append("\n\nVào Web Admin (/admin/reports) để xem chi tiết &amp; xử lý.");
        telegramService.sendMessage(chatId, sb.toString(), null);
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
