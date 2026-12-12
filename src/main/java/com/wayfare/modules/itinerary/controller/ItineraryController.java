package com.wayfare.modules.itinerary.controller;

import com.wayfare.common.dto.ApiResponse;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.modules.itinerary.dto.*;
import com.wayfare.modules.itinerary.service.ItineraryService;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/itineraries")
@CrossOrigin(origins = "*")
@Slf4j
public class ItineraryController {

    private final ItineraryService itineraryService;

    public ItineraryController(ItineraryService itineraryService) {
        this.itineraryService = itineraryService;
    }

    private String extractViewerEmail(Authentication authentication) {
        if (authentication != null && authentication.isAuthenticated() && !"anonymousUser".equals(authentication.getName())) {
            return authentication.getName();
        }
        return null;
    }

    private String requireAuthEmail(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để thực hiện thao tác này!");
        }
        return authentication.getName();
    }

    @GetMapping
    public ResponseEntity<ApiResponse<?>> getMyItineraries(
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        if (page != null || size != null) {
            int safePage = page != null ? Math.max(page, 0) : 0;
            int safeSize = size != null ? size : 20;
            return ResponseEntity.ok(ApiResponse.success("Lấy danh sách lịch trình thành công",
                    itineraryService.getItinerariesForUserPaged(email, safePage, safeSize)));
        }
        List<ItineraryDto> list = itineraryService.getItinerariesForUser(email);
        return ResponseEntity.ok(ApiResponse.success("Lấy danh sách lịch trình thành công", list));
    }

    @GetMapping("/all")
    public ResponseEntity<ApiResponse<?>> getAllItineraries(
            @RequestParam(required = false) Boolean isPublic,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            Authentication authentication) {
        String viewerEmail = extractViewerEmail(authentication);
        if (page != null || size != null) {
            int safePage = page != null ? Math.max(page, 0) : 0;
            int safeSize = size != null ? size : 20;
            return ResponseEntity.ok(ApiResponse.success("Lấy toàn bộ lịch trình hệ thống thành công",
                    itineraryService.getAllItinerariesPaged(isPublic, viewerEmail, safePage, safeSize)));
        }
        List<ItineraryDto> list = itineraryService.getAllItineraries(isPublic, viewerEmail);
        return ResponseEntity.ok(ApiResponse.success("Lấy toàn bộ lịch trình hệ thống thành công", list));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ItineraryDto>> getItineraryById(
            @PathVariable Long id,
            Authentication authentication) {
        String viewerEmail = extractViewerEmail(authentication);
        log.info("REST request to get itinerary id: {} by viewer: {}", id, viewerEmail);
        ItineraryDto dto = itineraryService.getItineraryById(id, viewerEmail);
        return ResponseEntity.ok(ApiResponse.success("Lấy chi tiết lịch trình thành công", dto));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<ItineraryDto>> createItinerary(
            @RequestBody ItineraryDto request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to create itinerary: '{}' for: {}", request.getTitle(), email);
        ItineraryDto created = itineraryService.createItinerary(request, email, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Tạo lịch trình chuyến đi thành công!", created));
    }

    @PutMapping("/{id}")
    public ResponseEntity<ApiResponse<ItineraryDto>> updateItinerary(
            @PathVariable Long id,
            @RequestBody ItineraryDto request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to update itinerary id: {} by: {}", id, email);
        ItineraryDto updated = itineraryService.updateItinerary(id, request, email, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Cập nhật lịch trình thành công!", updated));
    }

    @PutMapping("/{id}/visibility")
    public ResponseEntity<ApiResponse<ItineraryDto>> toggleVisibility(
            @PathVariable Long id,
            @RequestBody(required = false) Map<String, Object> body,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String email = requireAuthEmail(authentication);
        Boolean isPublic = null;
        if (body != null && body.containsKey("isPublic") && body.get("isPublic") != null) {
            isPublic = Boolean.valueOf(body.get("isPublic").toString());
        }
        log.info("REST request to toggle visibility for itinerary id: {} to: {} by: {}", id, isPublic, email);
        ItineraryDto updated = itineraryService.toggleVisibility(id, isPublic, email, httpRequest);
        return ResponseEntity.ok(ApiResponse.success(
                Boolean.TRUE.equals(updated.getIsPublic())
                        ? "Lịch trình đã được chuyển sang chế độ CÔNG KHAI thành công!"
                        : "Lịch trình đã được chuyển sang chế độ RIÊNG TƯ thành công!",
                updated
        ));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deleteItinerary(
            @PathVariable Long id,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to delete itinerary id: {} by: {}", id, email);
        itineraryService.deleteItinerary(id, email);
        return ResponseEntity.ok(ApiResponse.success("Đã xóa lịch trình chuyến đi thành công", null));
    }

    @PostMapping("/{id}/details")
    public ResponseEntity<ApiResponse<ItineraryDetailDto>> addDetail(
            @PathVariable Long id,
            @RequestBody ItineraryDetailDto detailDto,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to add detail to itinerary id: {} by: {}", id, email);
        ItineraryDetailDto created = itineraryService.addDetail(id, detailDto, email);
        return ResponseEntity.ok(ApiResponse.success("Thêm điểm dừng vào lịch trình thành công!", created));
    }

    @PutMapping("/details/{detailId}")
    public ResponseEntity<ApiResponse<ItineraryDetailDto>> updateDetail(
            @PathVariable Long detailId,
            @RequestBody ItineraryDetailDto detailDto,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to update detail id: {} by: {}", detailId, email);
        ItineraryDetailDto updated = itineraryService.updateDetail(detailId, detailDto, email);
        return ResponseEntity.ok(ApiResponse.success("Cập nhật điểm dừng thành công!", updated));
    }

    @DeleteMapping("/details/{detailId}")
    public ResponseEntity<ApiResponse<Void>> deleteDetail(
            @PathVariable Long detailId,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to delete detail id: {} by: {}", detailId, email);
        itineraryService.deleteDetail(detailId, email);
        return ResponseEntity.ok(ApiResponse.success("Đã xóa điểm dừng khỏi lịch trình", null));
    }

    @PutMapping("/{id}/details/reorder")
    public ResponseEntity<ApiResponse<List<ItineraryDetailDto>>> reorderDetails(
            @PathVariable Long id,
            @RequestBody List<ReorderItineraryDetailRequest> request,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to reorder details for itinerary id: {} by: {}", id, email);
        List<ItineraryDetailDto> reordered = itineraryService.reorderDetails(id, request, email);
        return ResponseEntity.ok(ApiResponse.success("Đã sắp xếp lại thứ tự điểm dừng chân!", reordered));
    }

    @PostMapping("/{id}/details/reorder")
    public ResponseEntity<ApiResponse<List<ItineraryDetailDto>>> reorderDetailsPost(
            @PathVariable Long id,
            @RequestBody List<ReorderItineraryDetailRequest> request,
            Authentication authentication) {
        return reorderDetails(id, request, authentication);
    }

    @PostMapping("/{id}/members")
    public ResponseEntity<ApiResponse<ItineraryMemberDto>> addMember(
            @PathVariable Long id,
            @RequestBody Map<String, String> request,
            Authentication authentication) {
        String requesterEmail = requireAuthEmail(authentication);
        String memberEmail = request.get("email");
        String role = request.getOrDefault("role", "VIEWER");
        log.info("REST request to invite member {} with role {} to itinerary {} by {}", memberEmail, role, id, requesterEmail);
        ItineraryMemberDto member = itineraryService.addMember(id, memberEmail, role, requesterEmail);
        return ResponseEntity.ok(ApiResponse.success("Đã thêm thành viên vào chuyến đi!", member));
    }

    @PatchMapping("/{id}/members/{userId}")
    public ResponseEntity<ApiResponse<ItineraryMemberDto>> updateMemberRole(
            @PathVariable Long id,
            @PathVariable Long userId,
            @RequestBody Map<String, String> request,
            Authentication authentication) {
        String requesterEmail = requireAuthEmail(authentication);
        String role = request.getOrDefault("role", "VIEWER");
        log.info("REST request to update member userId {} role to {} in itinerary {} by {}", userId, role, id, requesterEmail);
        ItineraryMemberDto updated = itineraryService.updateMemberRole(id, userId, role, requesterEmail);
        return ResponseEntity.ok(ApiResponse.success("Đã cập nhật quyền thành viên!", updated));
    }

    @DeleteMapping("/{id}/members/{userId}")
    public ResponseEntity<ApiResponse<Void>> removeMember(
            @PathVariable Long id,
            @PathVariable Long userId,
            Authentication authentication) {
        String requesterEmail = requireAuthEmail(authentication);
        log.info("REST request to remove member userId {} from itinerary {} by {}", userId, id, requesterEmail);
        itineraryService.removeMember(id, userId, requesterEmail);
        return ResponseEntity.ok(ApiResponse.success("Đã xóa thành viên khỏi chuyến đi", null));
    }

    @PostMapping("/{id}/expenses")
    public ResponseEntity<ApiResponse<ItineraryExpenseDto>> addExpense(
            @PathVariable Long id,
            @RequestBody ItineraryExpenseDto expenseDto,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to add expense to itinerary id: {} by {}", id, email);
        ItineraryExpenseDto expense = itineraryService.addExpense(id, expenseDto, email);
        return ResponseEntity.ok(ApiResponse.success("Đã ghi nhận khoản chi tiêu!", expense));
    }

    @DeleteMapping("/expenses/{expenseId}")
    public ResponseEntity<ApiResponse<Void>> deleteExpense(
            @PathVariable Long expenseId,
            Authentication authentication) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to delete expense id: {} by {}", expenseId, email);
        itineraryService.deleteExpense(expenseId, email);
        return ResponseEntity.ok(ApiResponse.success("Đã xóa khoản chi tiêu", null));
    }

    @GetMapping("/{id}/budget-summary")
    public ResponseEntity<ApiResponse<BudgetSummaryDto>> getBudgetSummary(
            @PathVariable Long id,
            Authentication authentication) {
        log.info("REST request to get budget summary for itinerary id: {}", id);
        BudgetSummaryDto summary = itineraryService.getBudgetSummary(id, extractViewerEmail(authentication));
        return ResponseEntity.ok(ApiResponse.success("Lấy tổng hợp ngân sách thành công", summary));
    }

    @PostMapping("/{id}/clone")
    public ResponseEntity<ApiResponse<ItineraryDto>> cloneItinerary(
            @PathVariable Long id,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to clone itinerary id: {} by: {}", id, email);
        ItineraryDto cloned = itineraryService.cloneItinerary(id, email, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Sao chép lịch trình thành công!", cloned));
    }

    @PostMapping("/ai-quick-generate")
    public ResponseEntity<ApiResponse<ItineraryDto>> aiQuickGenerate(
            @RequestBody AiTripGenerateRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String email = requireAuthEmail(authentication);
        log.info("REST request to AI quick generate itinerary for: {}", email);
        ItineraryDto generated = itineraryService.aiQuickGenerate(request, email, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Đã khởi tạo lộ trình AI thông minh!", generated));
    }
}
