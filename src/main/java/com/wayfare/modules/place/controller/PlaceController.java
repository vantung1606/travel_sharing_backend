package com.wayfare.modules.place.controller;

import com.wayfare.common.dto.ApiResponse;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.modules.place.dto.CreatePlaceRequest;
import com.wayfare.modules.place.dto.PlaceDto;
import com.wayfare.modules.place.service.PlaceService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/places")
@CrossOrigin(origins = "*")
@Slf4j
public class PlaceController {

    private final PlaceService placeService;

    public PlaceController(PlaceService placeService) {
        this.placeService = placeService;
    }

    private String requireAuthEmail(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated() || "anonymousUser".equals(authentication.getName())) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để thực hiện thao tác");
        }
        return authentication.getName();
    }

    @GetMapping
    public ResponseEntity<ApiResponse<?>> getAllPlaces(
            @RequestParam(required = false) String city,
            @RequestParam(required = false) String category,
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) java.math.BigDecimal minRating,
            @RequestParam(required = false) java.math.BigDecimal minPrice,
            @RequestParam(required = false) java.math.BigDecimal maxPrice,
            Authentication authentication) {
        boolean canReviewNonPublic = authentication != null && authentication.isAuthenticated()
                && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority())
                        || "PLACES_VIEW".equals(authority.getAuthority()));
        String effectiveStatus = canReviewNonPublic ? status : "ACTIVE";

        // Phân trang là opt-in: chỉ khi client gửi page/size mới trả PagedResponse,
        // ngược lại giữ nguyên shape cũ (List) để không phá vỡ các màn hình đang dùng.
        if (page != null || size != null) {
            int safePage = page != null ? Math.max(page, 0) : 0;
            int safeSize = size != null ? size : 24;
            log.info("REST request to get paged places: page={}, size={}, city={}, category={}, status={}, keyword={}, minRating={}, minPrice={}, maxPrice={}",
                    safePage, safeSize, city, category, effectiveStatus, keyword, minRating, minPrice, maxPrice);
            return ResponseEntity.ok(ApiResponse.success("Lấy danh sách địa điểm thành công",
                    placeService.getPlacesPaged(city, category, effectiveStatus, keyword, minRating, minPrice, maxPrice, safePage, safeSize)));
        }

        log.info("REST request to get places: city={}, category={}, status={}, keyword={}, minRating={}, minPrice={}, maxPrice={}",
                city, category, effectiveStatus, keyword, minRating, minPrice, maxPrice);
        List<PlaceDto> places = placeService.getAllPlaces(city, category, effectiveStatus, keyword, minRating, minPrice, maxPrice);
        return ResponseEntity.ok(ApiResponse.success("Lấy danh sách địa điểm thành công", places));
    }

    @GetMapping("/featured")
    public ResponseEntity<ApiResponse<List<PlaceDto>>> getFeaturedPlaces() {
        log.info("REST request to get active featured places");
        List<PlaceDto> list = placeService.getFeaturedPlaces();
        return ResponseEntity.ok(ApiResponse.success("Lấy danh sách điểm đến nổi bật thành công", list));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<PlaceDto>> getPlaceById(@PathVariable Long id, Authentication authentication) {
        log.info("REST request to get place detail: id={}", id);
        String viewerEmail = authentication != null && authentication.isAuthenticated()
                && !"anonymousUser".equals(authentication.getName()) ? authentication.getName() : null;
        boolean canReviewPending = authentication != null && authentication.getAuthorities().stream()
                .anyMatch(authority -> "ROLE_ADMIN".equals(authority.getAuthority())
                        || "PLACES_VIEW".equals(authority.getAuthority()));
        PlaceDto place = placeService.getPlaceById(id, viewerEmail, canReviewPending);
        return ResponseEntity.ok(ApiResponse.success("Lấy chi tiết địa điểm thành công", place));
    }

    @PostMapping
    public ResponseEntity<ApiResponse<PlaceDto>> createPlace(
            @Valid @RequestBody CreatePlaceRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String userEmail = requireAuthEmail(authentication);
        log.info("REST request to create new place '{}' by email: {}", request.getName(), userEmail);
        PlaceDto created = placeService.createPlace(request, userEmail, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Đăng tải địa điểm mới thành công!", created));
    }

    @GetMapping("/my-places")
    public ResponseEntity<ApiResponse<List<PlaceDto>>> getMyPlaces(Authentication authentication) {
        String userEmail = requireAuthEmail(authentication);
        log.info("REST request to get places created by: {}", userEmail);
        List<PlaceDto> myPlaces = placeService.getMyPlaces(userEmail);
        return ResponseEntity.ok(ApiResponse.success("Lấy danh sách địa điểm của bạn thành công", myPlaces));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_VIEW')")
    @GetMapping({"/admin/pending", "/pending"})
    public ResponseEntity<ApiResponse<List<PlaceDto>>> getPendingPlaces() {
        log.info("REST request to get all pending places for admin moderation");
        List<PlaceDto> pending = placeService.getPendingPlaces();
        return ResponseEntity.ok(ApiResponse.success("Lấy danh sách địa điểm chờ duyệt thành công", pending));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_UPDATE')")
    @PostMapping("/admin/geocode-missing")
    public ResponseEntity<ApiResponse<java.util.Map<String, Object>>> geocodeMissingPlaces() {
        log.info("REST request to geocode all places missing GPS coordinates");
        int count = placeService.geocodeAllMissingPlaces();
        return ResponseEntity.ok(ApiResponse.success("Đã đồng bộ tọa độ GPS cho " + count + " địa điểm thành công!", java.util.Map.of("fixedCount", count)));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_APPROVE')")
    @PutMapping("/admin/{id}/approve")
    public ResponseEntity<ApiResponse<PlaceDto>> approvePlace(@PathVariable Long id) {
        log.info("REST request to approve place ID: {}", id);
        PlaceDto approved = placeService.approvePlace(id);
        return ResponseEntity.ok(ApiResponse.success("Phê duyệt địa điểm thành công!", approved));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_REJECT')")
    @PutMapping("/admin/{id}/reject")
    public ResponseEntity<ApiResponse<PlaceDto>> rejectPlace(
            @PathVariable Long id,
            @RequestParam(required = false, defaultValue = "Thông tin chưa đầy đủ hoặc không hợp lệ") String reason) {
        log.info("REST request to reject place ID: {} with reason: {}", id, reason);
        PlaceDto rejected = placeService.rejectPlace(id, reason);
        return ResponseEntity.ok(ApiResponse.success("Từ chối địa điểm thành công!", rejected));
    }

    /**
     * Xác thực / bỏ xác thực địa điểm (quy trình Badge "Đã xác thực" — trước
     * đây cờ này chỉ được set ẩn trong DataInitializer, admin không có công cụ).
     */
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_UPDATE')")
    @PutMapping("/admin/{id}/verified")
    public ResponseEntity<ApiResponse<PlaceDto>> togglePlaceVerified(
            @PathVariable Long id,
            @RequestParam boolean verified,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        log.info("REST request to set verified={} for place ID: {} by {}", verified, id, authentication.getName());
        PlaceDto updated = placeService.setVerified(id, verified, authentication.getName(), httpRequest);
        return ResponseEntity.ok(ApiResponse.success(
                verified ? "Đã cấp badge Xác thực cho địa điểm!" : "Đã gỡ badge Xác thực của địa điểm!", updated));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_UPDATE')")
    @PutMapping({"/admin/{id}", "/{id}"})
    public ResponseEntity<ApiResponse<PlaceDto>> updatePlace(
            @PathVariable Long id,
            @Valid @RequestBody com.wayfare.modules.place.dto.UpdatePlaceRequest request,
            Authentication authentication,
            HttpServletRequest httpRequest) {
        String adminEmail = authentication != null ? authentication.getName() : "ADMIN";
        log.info("REST request to update place ID {} by {}", id, adminEmail);
        PlaceDto updated = placeService.updatePlaceByAdmin(id, request, adminEmail, httpRequest);
        return ResponseEntity.ok(ApiResponse.success("Cập nhật thông tin địa điểm thành công!", updated));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_UPDATE')")
    @PutMapping("/admin/{id}/featured")
    public ResponseEntity<ApiResponse<PlaceDto>> updateFeaturedStatus(
            @PathVariable Long id,
            @RequestBody com.wayfare.modules.place.dto.UpdateFeaturedPlaceRequest request) {
        log.info("REST request to update featured status for place ID {}: isFeatured={}", id, request.getIsFeatured());
        PlaceDto updated = placeService.updateFeaturedStatus(
                id,
                request.getIsFeatured(),
                request.getFeaturedOrder(),
                request.getFeaturedBadge()
        );
        return ResponseEntity.ok(ApiResponse.success("Cập nhật trạng thái nổi bật cho địa điểm thành công!", updated));
    }

    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','PLACES_UPDATE','PLACES_APPROVE','PLACES_REJECT')")
    @PutMapping("/{id}/status")
    public ResponseEntity<ApiResponse<PlaceDto>> updatePlaceStatus(
            @PathVariable Long id,
            @RequestParam String status) {
        log.info("REST request to update place ID {} status to {}", id, status);
        PlaceDto updated = placeService.updatePlaceStatus(id, status);
        return ResponseEntity.ok(ApiResponse.success("Cập nhật trạng thái địa điểm thành công!", updated));
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<ApiResponse<Void>> deletePlace(
            @PathVariable Long id,
            Authentication authentication) {
        String userEmail = requireAuthEmail(authentication);
        log.info("REST request to delete place ID {} by {}", id, userEmail);
        placeService.deletePlace(id, userEmail);
        return ResponseEntity.ok(ApiResponse.success("Xóa địa điểm thành công!", null));
    }
}
