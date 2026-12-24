package com.wayfare.modules.telegram.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.wayfare.entity.Place;
import com.wayfare.entity.Report;
import jakarta.annotation.PostConstruct;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;

@Service
@Slf4j
public class TelegramNotificationService {

    private static final String TELEGRAM_API_BASE = "https://api.telegram.org/bot";
    private static final int MAX_MESSAGE_LENGTH = 3900;
    private static final long ERROR_ALERT_COOLDOWN_SECONDS = 60L;

    private final ObjectMapper objectMapper;
    private final HttpClient httpClient;
    private final String botToken;
    private final String adminChatId;
    private final String webhookSecret;
    private final String miniAppUrl;
    private final ConcurrentHashMap<String, Instant> errorCooldownMap = new ConcurrentHashMap<>();

    public TelegramNotificationService(
            ObjectMapper objectMapper,
            @Value("${telegram.bot-token:}") String botToken,
            @Value("${telegram.admin-chat-id:}") String adminChatId,
            @Value("${telegram.webhook-secret:}") String webhookSecret
    ) {
        this(objectMapper, botToken, adminChatId, webhookSecret,
                "https://travelsharingfrontend-production.up.railway.app/tg-admin");
    }

    @org.springframework.beans.factory.annotation.Autowired
    public TelegramNotificationService(
            ObjectMapper objectMapper,
            @Value("${telegram.bot-token:}") String botToken,
            @Value("${telegram.admin-chat-id:}") String adminChatId,
            @Value("${telegram.webhook-secret:}") String webhookSecret,
            @Value("${telegram.miniapp-url:https://travelsharingfrontend-production.up.railway.app/tg-admin}") String miniAppUrl
    ) {
        this.objectMapper = objectMapper;
        this.botToken = botToken != null ? botToken.trim() : "";
        this.adminChatId = adminChatId != null ? adminChatId.trim() : "";
        this.webhookSecret = webhookSecret != null ? webhookSecret.trim() : "";
        this.miniAppUrl = miniAppUrl != null ? miniAppUrl.trim() : "";
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .build();
    }

    @PostConstruct
    public void registerBotCommands() {
        if (!isConfigured()) {
            return;
        }
        CompletableFuture.runAsync(() -> {
            List<Map<String, String>> commands = List.of(
                    Map.of("command", "app", "description", "Mở giao diện quản trị Wayfare (Mini App)"),
                    Map.of("command", "stats", "description", "Thống kê nhanh toàn hệ thống"),
                    Map.of("command", "pending", "description", "Xem & duyệt địa điểm chờ duyệt"),
                    Map.of("command", "reports", "description", "Xem & xử lý báo cáo vi phạm"),
                    Map.of("command", "posts_pending", "description", "Xem & duyệt bài viết chờ kiểm duyệt"),
                    Map.of("command", "user", "description", "Tra cứu tài khoản: /user <email>"),
                    Map.of("command", "ban", "description", "Khóa tài khoản: /ban <email>"),
                    Map.of("command", "unban", "description", "Mở khóa tài khoản: /unban <email>"),
                    Map.of("command", "logs", "description", "Xem 8 dòng Audit Log mới nhất"),
                    Map.of("command", "broadcast", "description", "Gửi thông báo toàn hệ thống (có xác nhận)"),
                    Map.of("command", "help", "description", "Hiện hướng dẫn lệnh quản trị")
            );
            postToTelegram("setMyCommands", Map.of("commands", commands));
        });
    }

    public boolean isConfigured() {
        return !botToken.isEmpty() && !adminChatId.isEmpty();
    }

    public String getWebhookSecret() {
        return webhookSecret;
    }

    public String getBotToken() {
        return botToken;
    }

    public String getMiniAppUrl() {
        return miniAppUrl;
    }

    public Set<String> getAllowedAdminChatIds() {
        if (adminChatId.isEmpty()) {
            return Set.of();
        }
        return Arrays.stream(adminChatId.split(","))
                .map(String::trim)
                .filter(s -> !s.isEmpty())
                .collect(Collectors.toSet());
    }

    public boolean isAllowedAdmin(String chatId) {
        if (chatId == null || chatId.isBlank()) {
            return false;
        }
        return getAllowedAdminChatIds().contains(chatId.trim());
    }

    public void notifyPendingPlace(Place place) {
        if (!isConfigured() || place == null) {
            return;
        }
        // Snapshot dữ liệu ngay trên thread hiện tại để tránh LazyInitializationException trong CompletableFuture
        final Long placeId = place.getId();
        final String name = place.getName();
        final String categoryName = place.getCategoryName();
        final String address = place.getAddress() != null ? place.getAddress() : "";
        final String city = place.getCity() != null ? place.getCity() : "";
        final String aiNote = place.getAiModerationNote() != null ? place.getAiModerationNote() : "Chưa có ghi chú AI";
        final String submitter = (place.getOwner() != null && place.getOwner().getFullName() != null)
                ? place.getOwner().getFullName()
                : "Ẩn danh";

        CompletableFuture.runAsync(() -> {
            String text = "📍 <b>ĐỊA ĐIỂM MỚI CHỜ DUYỆT (#" + placeId + ")</b>\n"
                    + "• <b>Tên:</b> " + escapeHtml(name) + "\n"
                    + "• <b>Danh mục:</b> " + escapeHtml(categoryName) + "\n"
                    + "• <b>Địa chỉ:</b> " + escapeHtml(address + (city.isBlank() ? "" : ", " + city)) + "\n"
                    + "• <b>Người gửi:</b> " + escapeHtml(submitter) + "\n"
                    + "• <b>Sơ duyệt AI:</b> " + escapeHtml(truncate(aiNote, 400));

            List<List<Map<String, String>>> keyboard = buildPlaceModerationKeyboard(placeId);
            sendToAllAdmins(text, keyboard);
        });
    }

    public void notifyNewReport(Report report) {
        if (!isConfigured() || report == null) {
            return;
        }
        // Snapshot dữ liệu ngay trên thread hiện tại để tránh LazyInitializationException trong CompletableFuture
        final Long reportId = report.getId();
        final String targetType = report.getTargetType();
        final Long targetId = report.getTargetId();
        final String targetTitle = report.getTargetTitle();
        final String category = report.getCategory();
        final String reason = report.getReason();
        final String reporterName = (report.getReporter() != null && report.getReporter().getFullName() != null)
                ? report.getReporter().getFullName()
                : "Ẩn danh";

        CompletableFuture.runAsync(() -> {
            String text = "🚨 <b>BÁO CÁO VI PHẠM MỚI (#" + reportId + ")</b>\n"
                    + "• <b>Loại:</b> " + escapeHtml(targetType) + " (#" + targetId + ")\n"
                    + "• <b>Đối tượng:</b> " + escapeHtml(truncate(targetTitle, 200)) + "\n"
                    + "• <b>Nhóm vi phạm:</b> " + escapeHtml(category) + "\n"
                    + "• <b>Lý do:</b> " + escapeHtml(truncate(reason, 300)) + "\n"
                    + "• <b>Người báo cáo:</b> " + escapeHtml(reporterName);

            sendToAllAdmins(text, buildReportModerationKeyboard(reportId));
        });
    }

    public void notifySystemError(String context, Throwable ex) {
        if (!isConfigured() || ex == null) {
            return;
        }
        String key = ex.getClass().getSimpleName() + ":" + truncate(String.valueOf(ex.getMessage()), 80);
        Instant now = Instant.now();
        Instant lastSent = errorCooldownMap.get(key);
        if (lastSent != null && Duration.between(lastSent, now).getSeconds() < ERROR_ALERT_COOLDOWN_SECONDS) {
            return;
        }
        errorCooldownMap.put(key, now);

        CompletableFuture.runAsync(() -> {
            String text = "🔥 <b>LỖI HỆ THỐNG (500)</b>\n"
                    + "• <b>Vị trí:</b> " + escapeHtml(context) + "\n"
                    + "• <b>Loại lỗi:</b> <code>" + escapeHtml(ex.getClass().getName()) + "</code>\n"
                    + "• <b>Chi tiết:</b> " + escapeHtml(truncate(String.valueOf(ex.getMessage()), 500));
            sendToAllAdmins(text, null);
        });
    }

    public List<List<Map<String, String>>> buildPlaceModerationKeyboard(Long placeId) {
        Map<String, String> approveBtn = new LinkedHashMap<>();
        approveBtn.put("text", "✅ Duyệt");
        approveBtn.put("callback_data", "approve_place:" + placeId);

        Map<String, String> rejectBtn = new LinkedHashMap<>();
        rejectBtn.put("text", "❌ Từ chối");
        rejectBtn.put("callback_data", "reject_place:" + placeId);

        return List.of(List.of(approveBtn, rejectBtn));
    }

    public List<List<Map<String, String>>> buildReportModerationKeyboard(Long reportId) {
        Map<String, String> resolveBtn = new LinkedHashMap<>();
        resolveBtn.put("text", "✅ Xử lý (Ẩn/Xóa)");
        resolveBtn.put("callback_data", "resolve_report:" + reportId);

        Map<String, String> dismissBtn = new LinkedHashMap<>();
        dismissBtn.put("text", "↩️ Bác bỏ");
        dismissBtn.put("callback_data", "dismiss_report:" + reportId);

        return List.of(List.of(resolveBtn, dismissBtn));
    }

    public List<List<Map<String, String>>> buildPostModerationKeyboard(Long postId) {
        Map<String, String> approveBtn = new LinkedHashMap<>();
        approveBtn.put("text", "✅ Duyệt hiện");
        approveBtn.put("callback_data", "approve_post:" + postId);

        Map<String, String> hideBtn = new LinkedHashMap<>();
        hideBtn.put("text", "🗑 Ẩn bài");
        hideBtn.put("callback_data", "hide_post:" + postId);

        return List.of(List.of(approveBtn, hideBtn));
    }

    public List<List<Map<String, String>>> buildBroadcastConfirmKeyboard(String token) {
        Map<String, String> sendBtn = new LinkedHashMap<>();
        sendBtn.put("text", "📣 Xác nhận gửi tất cả");
        sendBtn.put("callback_data", "broadcast_send:" + token);

        Map<String, String> cancelBtn = new LinkedHashMap<>();
        cancelBtn.put("text", "❌ Hủy");
        cancelBtn.put("callback_data", "broadcast_cancel:" + token);

        return List.of(List.of(sendBtn, cancelBtn));
    }

    public void sendToAllAdmins(String htmlText, List<List<Map<String, String>>> inlineKeyboard) {
        for (String chatId : getAllowedAdminChatIds()) {
            sendMessage(chatId, htmlText, inlineKeyboard);
        }
    }

    public boolean sendMessage(String chatId, String htmlText, List<List<Map<String, String>>> inlineKeyboard) {
        return sendMessageRaw(chatId, htmlText, inlineKeyboard);
    }

    public boolean sendMiniAppButton(String chatId, String htmlText, String buttonLabel) {
        if (!isConfigured() || chatId == null || chatId.isBlank() || miniAppUrl.isBlank()) {
            return false;
        }
        Map<String, Object> webAppBtn = new LinkedHashMap<>();
        webAppBtn.put("text", buttonLabel);
        webAppBtn.put("web_app", Map.of("url", miniAppUrl));

        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId.trim());
        payload.put("text", truncate(htmlText, MAX_MESSAGE_LENGTH));
        payload.put("parse_mode", "HTML");
        payload.put("disable_web_page_preview", true);
        payload.put("reply_markup", Map.of("inline_keyboard", List.of(List.of(webAppBtn))));
        return postToTelegram("sendMessage", payload);
    }

    private boolean sendMessageRaw(String chatId, String htmlText, List<List<Map<String, String>>> inlineKeyboard) {
        if (!isConfigured() || chatId == null || chatId.isBlank()) {
            log.debug("Telegram bot not configured; skipping sendMessage.");
            return false;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId.trim());
        payload.put("text", truncate(htmlText, MAX_MESSAGE_LENGTH));
        payload.put("parse_mode", "HTML");
        payload.put("disable_web_page_preview", true);
        if (inlineKeyboard != null && !inlineKeyboard.isEmpty()) {
            payload.put("reply_markup", Map.of("inline_keyboard", inlineKeyboard));
        }
        return postToTelegram("sendMessage", payload);
    }

    public boolean editMessageText(String chatId, long messageId, String htmlText) {
        if (!isConfigured() || chatId == null || chatId.isBlank()) {
            return false;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("chat_id", chatId.trim());
        payload.put("message_id", messageId);
        payload.put("text", truncate(htmlText, MAX_MESSAGE_LENGTH));
        payload.put("parse_mode", "HTML");
        payload.put("disable_web_page_preview", true);
        return postToTelegram("editMessageText", payload);
    }

    public boolean answerCallbackQuery(String callbackQueryId, String text, boolean showAlert) {
        if (!isConfigured() || callbackQueryId == null || callbackQueryId.isBlank()) {
            return false;
        }
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("callback_query_id", callbackQueryId);
        payload.put("text", truncate(text, 190));
        payload.put("show_alert", showAlert);
        return postToTelegram("answerCallbackQuery", payload);
    }

    protected boolean postToTelegram(String method, Map<String, Object> payload) {
        try {
            String body = objectMapper.writeValueAsString(payload);
            HttpRequest request = HttpRequest.newBuilder()
                    .uri(URI.create(TELEGRAM_API_BASE + botToken + "/" + method))
                    .header("Content-Type", "application/json; charset=UTF-8")
                    .timeout(Duration.ofSeconds(10))
                    .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                    .build();

            HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
            if (response.statusCode() >= 200 && response.statusCode() < 300) {
                log.info("Telegram API '{}' succeeded (status={})", method, response.statusCode());
                return true;
            }
            log.error("Telegram API '{}' failed (status={}): {}", method, response.statusCode(), response.body());
            return false;
        } catch (Exception e) {
            log.error("Failed calling Telegram API '{}': {}", method, e.getMessage());
            return false;
        }
    }

    public static String escapeHtml(String value) {
        if (value == null) {
            return "";
        }
        return value
                .replace("&", "&amp;")
                .replace("<", "&lt;")
                .replace(">", "&gt;");
    }

    public static String truncate(String value, int maxLength) {
        if (value == null) {
            return "";
        }
        if (value.length() <= maxLength) {
            return value;
        }
        return value.substring(0, Math.max(0, maxLength - 3)) + "...";
    }
}

