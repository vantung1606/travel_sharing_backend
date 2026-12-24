package com.wayfare.modules.telegram;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.wayfare.entity.Place;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.place.service.PlaceService;
import com.wayfare.modules.telegram.controller.TelegramWebhookController;
import com.wayfare.modules.telegram.service.TelegramNotificationService;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.ReportRepository;
import com.wayfare.repository.UserRepository;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.util.Optional;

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
    private ActivityLogService activityLogService;

    private TelegramWebhookController controller;

    @BeforeEach
    void setUp() {
        controller = new TelegramWebhookController(
                telegramService,
                placeService,
                placeRepository,
                reportRepository,
                userRepository,
                postRepository,
                itineraryRepository,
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

        ResponseEntity<String> res = controller.handleUpdate("secret", update);
        assertEquals(HttpStatus.OK, res.getStatusCode());
        verify(placeService).approvePlace(10L);
        verify(activityLogService).recordLog(isNull(User.class), eq("PLACE_APPROVE_TELEGRAM"), contains("Cầu Rồng"), isNull());
        verify(telegramService).answerCallbackQuery(eq("cb1"), contains("Đã duyệt"), eq(false));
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
    void notificationServiceHelpersWork() {
        TelegramNotificationService service = new TelegramNotificationService(
                objectMapper, "tok", "111, 222", "sec"
        );
        assertTrue(service.isConfigured());
        assertTrue(service.isAllowedAdmin("111"));
        assertTrue(service.isAllowedAdmin("222"));
        assertFalse(service.isAllowedAdmin("333"));
        assertEquals("a &lt;b&gt; &amp; c", TelegramNotificationService.escapeHtml("a <b> & c"));
    }
}

