package com.wayfare.modules.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wayfare.entity.AuditLog;
import com.wayfare.entity.Place;
import com.wayfare.entity.Post;
import com.wayfare.entity.Report;
import com.wayfare.entity.Role;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.place.service.PlaceService;
import com.wayfare.modules.report.service.ReportService;
import com.wayfare.modules.telegram.controller.TelegramWebhookController;
import com.wayfare.modules.telegram.service.TelegramNotificationService;
import com.wayfare.repository.AuditLogRepository;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.ReportRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
class TelegramWebhookControllerTest {

    private final ObjectMapper objectMapper = new ObjectMapper();

    @Mock
    private TelegramNotificationService telegramService;
    @Mock
    private PlaceService placeService;
    @Mock
    private ReportService reportService;
    @Mock
    private NotificationService notificationService;
    @Mock
    private PlaceRepository placeRepository;
    @Mock
    private ReportRepository reportRepository;
    @Mock
    private UserRepository userRepository;
    @Mock
    private PostRepository postRepository;
    @Mock
    private ItineraryRepository itineraryRepository;
    @Mock
    private AuditLogRepository auditLogRepository;
    @Mock
    private ActivityLogService activityLogService;

    private TelegramWebhookController controller;

    @BeforeEach
    void setUp() {
        controller = new TelegramWebhookController(
                telegramService,
                placeService,
                reportService,
                notificationService,
                placeRepository,
                reportRepository,
                userRepository,
                postRepository,
                itineraryRepository,
                auditLogRepository,
                activityLogService
        );
    }

    @Test
    void rejectsWhenSecretNotConfigured() {
        when(telegramService.getWebhookSecret()).thenReturn("");
        ResponseEntity<String> res = controller.handleUpdate("any", null);
        assertEquals(HttpStatus.SERVICE_UNAVAILABLE, res.getStatusCode());
    }

    @Test
    void rejectsWhenSecretMismatch() {
        when(telegramService.getWebhookSecret()).thenReturn("top-secret-123");
        ResponseEntity<String> res = controller.handleUpdate("wrong", null);
        assertEquals(HttpStatus.FORBIDDEN, res.getStatusCode());
    }

    @Test
    void ignoresCommandFromUnauthorizedChat() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("999999")).thenReturn(false);

        JsonNode update = objectMapper.readTree("""
            {"message":{"chat":{"id":999999},"text":"/stats"}}
            """);

        ResponseEntity<String> res = controller.handleUpdate("secret", update);
        assertEquals(HttpStatus.OK, res.getStatusCode());
        verify(telegramService, never()).sendMessage(anyString(), anyString(), any());
    }

    @Test
    void sendsStatsForAuthorizedAdmin() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);
        when(userRepository.count()).thenReturn(262L);
        when(placeRepository.countByStatus("ACTIVE")).thenReturn(573L);
        when(placeRepository.countByStatus("PENDING_APPROVAL")).thenReturn(2L);
        when(postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE")).thenReturn(36L);
        when(postRepository.countByStatus("PENDING_APPROVAL")).thenReturn(1L);
        when(itineraryRepository.countPublic()).thenReturn(44L);
        when(reportRepository.countByStatus("PENDING")).thenReturn(1L);

        JsonNode update = objectMapper.readTree("""
            {"message":{"chat":{"id":123456},"text":"/stats"}}
            """);

        ResponseEntity<String> res = controller.handleUpdate("secret", update);
        assertEquals(HttpStatus.OK, res.getStatusCode());
        verify(telegramService).sendMessage(eq("123456"), contains("573"), isNull());
        verify(telegramService).sendMessage(eq("123456"), contains("262"), isNull());
    }

    @Test
    void approvesPendingPlaceFromCallback() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);

        Place place = Place.builder().id(10L).name("Cầu Rồng").status("PENDING_APPROVAL").build();
        when(placeRepository.findById(10L)).thenReturn(Optional.of(place));

        JsonNode update = objectMapper.readTree("""
            {
              "callback_query": {
                "id": "cb1",
                "from": {"username": "vantung"},
                "data": "approve_place:10",
                "message": {"message_id": 77, "chat": {"id": 123456}}
              }
            }
            """);

        controller.handleUpdate("secret", update);
        verify(placeService).approvePlace(10L);
        verify(activityLogService).recordLog(isNull(User.class), eq("PLACE_APPROVE_TELEGRAM"), contains("Cầu Rồng"), isNull());
        verify(telegramService).editMessageText(eq("123456"), eq(77L), contains("ĐÃ DUYỆT"));
    }

    @Test
    void doesNotDoubleProcessNonPendingPlace() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);

        Place place = Place.builder().id(11L).name("Bà Nà Hills").status("ACTIVE").build();
        when(placeRepository.findById(11L)).thenReturn(Optional.of(place));

        JsonNode update = objectMapper.readTree("""
            {
              "callback_query": {
                "id": "cb2",
                "from": {"username": "vantung"},
                "data": "reject_place:11",
                "message": {"message_id": 78, "chat": {"id": 123456}}
              }
            }
            """);

        controller.handleUpdate("secret", update);
        verify(placeService, never()).rejectPlace(anyLong(), anyString());
        verify(telegramService).answerCallbackQuery(eq("cb2"), contains("ACTIVE"), eq(true));
    }

    @Test
    void resolvesReportFromCallback() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);

        Report report = Report.builder().id(5L).targetType("POST").status("PENDING").build();
        when(reportRepository.findById(5L)).thenReturn(Optional.of(report));
        when(userRepository.searchUsers(null, null, "ROLE_ADMIN"))
                .thenReturn(List.of(User.builder().email("admin@wayfare.vn").build()));

        JsonNode update = objectMapper.readTree("""
            {
              "callback_query": {
                "id": "cb3",
                "from": {"username": "vantung"},
                "data": "resolve_report:5",
                "message": {"message_id": 80, "chat": {"id": 123456}}
              }
            }
            """);

        controller.handleUpdate("secret", update);
        verify(reportService).resolveReport(eq(5L), eq("RESOLVE"), contains("@vantung"), eq("admin@wayfare.vn"));
        verify(telegramService).editMessageText(eq("123456"), eq(80L), contains("ĐÃ XỬ LÝ"));
    }

    @Test
    void approvesPostFromCallback() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);

        Post post = Post.builder().id(9L).title("Review Hội An").status("PENDING_APPROVAL").build();
        when(postRepository.findById(9L)).thenReturn(Optional.of(post));

        JsonNode update = objectMapper.readTree("""
            {
              "callback_query": {
                "id": "cb4",
                "from": {"username": "vantung"},
                "data": "approve_post:9",
                "message": {"message_id": 81, "chat": {"id": 123456}}
              }
            }
            """);

        controller.handleUpdate("secret", update);
        assertEquals("ACTIVE", post.getStatus());
        verify(postRepository).save(post);
        verify(telegramService).editMessageText(eq("123456"), eq(81L), contains("ĐÃ DUYỆT HIỆN"));
    }

    @Test
    void banBlocksAdminAndLocksNormalUser() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);

        Role adminRole = new Role();
        adminRole.setName("ROLE_ADMIN");
        User admin = User.builder().id(1L).email("boss@wayfare.vn").roles(Set.of(adminRole)).isLocked(false).status("ACTIVE").build();
        when(userRepository.findByEmail("boss@wayfare.vn")).thenReturn(Optional.of(admin));

        controller.handleUpdate("secret", objectMapper.readTree("""
            {"message":{"chat":{"id":123456},"from":{"username":"vantung"},"text":"/ban boss@wayfare.vn"}}
            """));
        assertFalse(admin.getIsLocked());
        verify(telegramService).sendMessage(eq("123456"), contains("ROLE_ADMIN"), isNull());

        Role userRole = new Role();
        userRole.setName("ROLE_USER");
        User normal = User.builder().id(2L).email("spam@wayfare.vn").roles(Set.of(userRole)).isLocked(false).status("ACTIVE").build();
        when(userRepository.findByEmail("spam@wayfare.vn")).thenReturn(Optional.of(normal));

        controller.handleUpdate("secret", objectMapper.readTree("""
            {"message":{"chat":{"id":123456},"from":{"username":"vantung"},"text":"/ban spam@wayfare.vn"}}
            """));
        assertTrue(normal.getIsLocked());
        assertEquals("LOCKED", normal.getStatus());
        assertNotNull(normal.getTokenInvalidBefore());
        verify(userRepository).save(normal);
    }

    @Test
    void sendsRecentLogs() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);
        AuditLog logItem = AuditLog.builder()
                .action("USER_LOGIN")
                .details("Đăng nhập thành công")
                .createdAt(LocalDateTime.of(2026, 12, 24, 23, 0))
                .build();
        when(auditLogRepository.findTop10ByOrderByCreatedAtDesc()).thenReturn(List.of(logItem));

        controller.handleUpdate("secret", objectMapper.readTree("""
            {"message":{"chat":{"id":123456},"text":"/logs"}}
            """));
        verify(telegramService).sendMessage(eq("123456"), contains("USER_LOGIN"), isNull());
    }

    @Test
    void broadcastRequiresConfirmationAndSends() throws Exception {
        when(telegramService.getWebhookSecret()).thenReturn("secret");
        when(telegramService.isAllowedAdmin("123456")).thenReturn(true);
        when(userRepository.count()).thenReturn(262L);
        when(telegramService.buildBroadcastConfirmKeyboard(anyString()))
                .thenAnswer(inv -> {
                    String tok = inv.getArgument(0);
                    return List.of(List.of(Map.of("text", "OK", "callback_data", "broadcast_send:" + tok)));
                });
        when(userRepository.searchUsers(null, null, "ROLE_ADMIN"))
                .thenReturn(List.of(User.builder().email("admin@wayfare.vn").build()));
        when(notificationService.sendBroadcastNotification(eq("SYSTEM"), eq("Bảo trì lúc 2h"), eq("/"), eq("admin@wayfare.vn")))
                .thenReturn(262);

        controller.handleUpdate("secret", objectMapper.readTree("""
            {"message":{"chat":{"id":123456},"text":"/broadcast Bảo trì lúc 2h"}}
            """));

        @SuppressWarnings("unchecked")
        ArgumentCaptor<List<List<Map<String, String>>>> kbCaptor = ArgumentCaptor.forClass(List.class);
        verify(telegramService).sendMessage(eq("123456"), contains("XÁC NHẬN GỬI"), kbCaptor.capture());
        String callbackData = kbCaptor.getValue().get(0).get(0).get("callback_data");

        controller.handleUpdate("secret", objectMapper.readTree("""
            {
              "callback_query": {
                "id": "cb5",
                "from": {"username": "vantung"},
                "data": "%s",
                "message": {"message_id": 99, "chat": {"id": 123456}}
              }
            }
            """.formatted(callbackData)));

        verify(notificationService).sendBroadcastNotification("SYSTEM", "Bảo trì lúc 2h", "/", "admin@wayfare.vn");
        verify(telegramService).editMessageText(eq("123456"), eq(99L), contains("262"));
    }

    @Test
    void notificationServiceHelpersWork() {
        TelegramNotificationService service = new TelegramNotificationService(
                objectMapper, "tok", "111, 222", "sec"
        );
        assertTrue(service.isConfigured());
        assertTrue(service.isAllowedAdmin("111"));
        assertTrue(service.isAllowedAdmin("222"));
        assertFalse(service.isAllowedAdmin("333"));
        assertEquals("a &lt;b&gt; &amp; c", TelegramNotificationService.escapeHtml("a <b> & c"));
        assertEquals("resolve_report:42", service.buildReportModerationKeyboard(42L).get(0).get(0).get("callback_data"));
        assertEquals("approve_post:7", service.buildPostModerationKeyboard(7L).get(0).get(0).get("callback_data"));
    }
}
