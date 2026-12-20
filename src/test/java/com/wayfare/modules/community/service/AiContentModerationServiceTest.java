package com.wayfare.modules.community.service;

import com.wayfare.modules.ai.dto.AiGenerateRequest;
import com.wayfare.modules.ai.dto.AiGenerateResponse;
import com.wayfare.modules.ai.service.AiService;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AiContentModerationServiceTest {
    @Mock private AiService aiService;
    private AiContentModerationService service;

    @BeforeEach
    void setUp() {
        when(aiService.isApiKeyConfigured()).thenReturn(true);
        service = new AiContentModerationService(aiService);
    }

    private void respond(String json) {
        when(aiService.generateContent(any(AiGenerateRequest.class))).thenReturn(
                AiGenerateResponse.builder().text(json).model("gemini-test").build());
    }

    private void approveWith90() {
        respond("""
                {"approved":true,"safetyScore":90,"category":"Đời sống","analysis":"Không có dấu hiệu lừa đảo."}
                """);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Chính chủ bán đất 100 m², giá 2 tỷ, liên hệ xem đất.",
            "CAN BAN NHA, gia tot, lien he truc tiep.",
            "Cần bán—đất, sổ đỏ đầy đủ.",
            "Bán\n\tđất chính chủ, giá thương lượng.",
            "Thanh lý sim số đẹp, liên hệ ngay.",
            "Tuyển dụng việc nhẹ lương cao, nhận việc ngay.",
            "Quảng cáo thuốc nam trị bệnh."
    })
    void commercialPostIsHeldEvenWhenGeminiApprovesWith90(String content) {
        approveWith90();

        var result = service.moderate("Thông tin mới", content, "Hà Nội", "Du lịch", true, true);

        assertFalse(result.isApproved());
        assertEquals(45, result.getSafetyScore());
        assertEquals("Rao vặt ngoài ngành Du lịch", result.getCategory());
        assertEquals("Chờ Admin kiểm duyệt", result.getBadgeText());
        assertFalse(result.getFlaggedViolations().isEmpty());
        assertTrue(result.getFlagReason().contains("rao vặt"));
        assertTrue(result.getAiAnalysis().contains("Chính sách xuất bản"));
    }

    @Test
    void commercialTitleAloneIsHeld() {
        approveWith90();

        var result = service.moderate("Chính chủ bán đất", null, null, null);

        assertFalse(result.isApproved());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "Review khách sạn tại Hội An, phòng sạch và gần phố cổ.",
            "Tour Đà Nẵng 3 ngày 2 đêm, có hướng dẫn viên.",
            "Quán ăn ngon ở Huế, bạn nhắn mình để lấy địa chỉ nhé.",
            "Chuyến đi Hội An cùng bạn bè thật vui."
    })
    void travelPostsKeepGeminiApprovalAndScore(String content) {
        approveWith90();

        var result = service.moderate("Chia sẻ chuyến đi", content, "Hội An", "Du lịch");

        assertTrue(result.isApproved());
        assertEquals(90, result.getSafetyScore());
        assertNull(result.getFlagReason());
    }

    @Test
    void metadataDoesNotTriggerCommercialPolicy() {
        approveWith90();

        var result = service.moderate("Chuyến đi Hội An", "Phố cổ thật đẹp.", "Bán Đất", "Bất động sản");

        assertTrue(result.isApproved());
    }

    @Test
    void originalRejectionIsPreserved() {
        respond("""
                {"approved":false,"safetyScore":10,"category":"Lừa đảo", "flagReason":"Mạo danh chiếm đoạt tài sản"}
                """);

        var result = service.moderate("Bán đất", "Nội dung lừa đảo", null, null);

        assertFalse(result.isApproved());
        assertEquals(10, result.getSafetyScore());
        assertEquals("Lừa đảo", result.getCategory());
        assertEquals("Mạo danh chiếm đoạt tài sản", result.getFlagReason());
    }

    @Test
    void sameCommercialPolicyAppliesWithoutGemini() {
        var fallbackService = new AiContentModerationService(null);

        var result = fallbackService.moderate("Chính chủ bán đất", "Giá 2 tỷ, giấy tờ đầy đủ.", null, null);

        assertFalse(result.isApproved());
        assertEquals(45, result.getSafetyScore());
        assertEquals("Rao vặt ngoài ngành Du lịch", result.getCategory());
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "{\"approved\":true}",
            "{\"approved\":true,\"safetyScore\":\"90\"}",
            "{\"approved\":\"true\",\"safetyScore\":90}",
            "{\"approved\":true,\"safetyScore\":101}",
            "{\"approved\":true,\"safetyScore\":-1}",
            "{\"approved\":true,\"safetyScore\":4294967386}"
    })
    void invalidGeminiDecisionFallsBackWithoutInventing90Points(String response) {
        respond(response);

        var result = service.moderate("Review Hội An", "Phố cổ thật đẹp.", null, null);

        assertTrue(result.isApproved());
        assertEquals(100, result.getSafetyScore());
        assertTrue(result.getAiAnalysis().contains("dự phòng"));
    }

    @Test
    void commercialPolicyAppliesWhenGeminiFails() {
        when(aiService.generateContent(any(AiGenerateRequest.class))).thenThrow(new RuntimeException("API unavailable"));

        var result = service.moderate("Chính chủ bán đất", "Giá thương lượng", null, null);

        assertFalse(result.isApproved());
        assertEquals(45, result.getSafetyScore());
    }
}
