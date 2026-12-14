package com.wayfare.modules.place.service;

import com.wayfare.modules.admin.service.PermissionService;
import com.wayfare.modules.place.dto.CreateReviewRequest;
import com.wayfare.modules.place.dto.ReviewDto;
import com.wayfare.entity.Place;
import com.wayfare.entity.Review;
import com.wayfare.entity.User;
import com.wayfare.exception.ResourceNotFoundException;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.ReviewRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import java.util.stream.Collectors;

@Service
@RequiredArgsConstructor
@Slf4j
public class ReviewService {

    private final ReviewRepository reviewRepository;
    private final PlaceRepository placeRepository;
    private final UserRepository userRepository;
    private final PermissionService permissionService;

    @Transactional(readOnly = true)
    public List<ReviewDto> getReviewsByPlaceId(Long placeId) {
        log.info("Fetching reviews for place ID: {}", placeId);
        Place place = placeRepository.findById(placeId)
                .orElseThrow(() -> new ResourceNotFoundException("Địa điểm không tồn tại với ID: " + placeId));
        if (!"ACTIVE".equalsIgnoreCase(place.getStatus())) {
            throw new ResourceNotFoundException("Địa điểm không tồn tại với ID: " + placeId);
        }
        return reviewRepository.findByPlaceIdOrderByCreatedAtDesc(placeId)
                .stream()
                .map(this::toDto)
                .collect(Collectors.toList());
    }

    @Transactional
    public ReviewDto addReview(Long placeId, CreateReviewRequest request, String userEmail) {
        log.info("User '{}' is submitting a review for place ID: {}", userEmail, placeId);

        Place place = placeRepository.findById(placeId)
                .orElseThrow(() -> new ResourceNotFoundException("Địa điểm không tồn tại với ID: " + placeId));

        if (!"ACTIVE".equalsIgnoreCase(place.getStatus())) {
            throw new org.springframework.security.access.AccessDeniedException(
                    "Chỉ được đánh giá địa điểm đã được công khai.");
        }

        if (userEmail == null || userEmail.isBlank()) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để đánh giá địa điểm");
        }
        User author = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Người dùng không tồn tại với email: " + userEmail));

        // Mỗi tài khoản chỉ được đánh giá 1 lần duy nhất cho mỗi địa điểm
        boolean alreadyReviewed = reviewRepository.existsByPlaceIdAndAuthorId(placeId, author.getId());
        if (alreadyReviewed) {
            log.warn("User '{}' (ID: {}) already reviewed place ID: {}. Rejecting duplicate review.", userEmail, author.getId(), placeId);
            throw new IllegalArgumentException("Mỗi tài khoản chỉ được đánh giá 1 lần duy nhất cho mỗi địa điểm. Bạn có thể chỉnh sửa đánh giá hiện có của mình.");
        }

        Review review = Review.builder()
                .place(place)
                .author(author)
                .rating(request.getRating())
                .comment(request.getComment().trim())
                .build();

        Review savedReview = reviewRepository.save(review);
        log.info("Saved review ID: {} for place ID: {}", savedReview.getId(), placeId);

        // Recalculate average rating and review count
        recalculatePlaceRating(place);

        return toDto(savedReview);
    }

    @Transactional
    public ReviewDto updateReview(Long reviewId, com.wayfare.modules.place.dto.UpdateReviewRequest request, String userEmail) {
        log.info("Request to update review ID: {} by user: {}", reviewId, userEmail);

        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Đánh giá không tồn tại với ID: " + reviewId));

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Người dùng không tồn tại"));

        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName().equalsIgnoreCase("ROLE_ADMIN"));
        boolean canModerateReviews = permissionService.hasPermission(userEmail, "REVIEWS_HIDE")
                || permissionService.hasPermission(userEmail, "REVIEWS_RESTORE");

        boolean isAuthor = review.getAuthor() != null && review.getAuthor().getId().equals(user.getId());

        if (!isAdmin && !canModerateReviews && !isAuthor) {
            throw new IllegalArgumentException("Bạn chỉ có quyền chỉnh sửa đánh giá do chính mình tạo ra!");
        }

        if (request.getRating() != null) {
            review.setRating(request.getRating());
        }
        if (request.getComment() != null && !request.getComment().trim().isEmpty()) {
            review.setComment(request.getComment().trim());
        }

        Review updated = reviewRepository.save(review);
        log.info("Successfully updated review ID: {}", reviewId);

        if (review.getPlace() != null) {
            recalculatePlaceRating(review.getPlace());
        }

        return toDto(updated);
    }

    @Transactional
    public void deleteReview(Long reviewId, String userEmail) {
        log.info("Request to delete review ID: {} by user: {}", reviewId, userEmail);

        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Đánh giá không tồn tại với ID: " + reviewId));

        User user = userRepository.findByEmail(userEmail)
                .orElseThrow(() -> new ResourceNotFoundException("Người dùng không tồn tại"));

        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName().equalsIgnoreCase("ROLE_ADMIN"));
        boolean hasDeletePermission = permissionService.hasPermission(userEmail, "REVIEWS_DELETE");

        boolean isAuthor = review.getAuthor() != null && review.getAuthor().getId().equals(user.getId());

        if (!isAdmin && !hasDeletePermission && !isAuthor) {
            throw new IllegalArgumentException("Bạn không có quyền xóa đánh giá này");
        }

        Place place = review.getPlace();
        reviewRepository.delete(review);
        log.info("Deleted review ID: {}", reviewId);

        if (place != null) {
            recalculatePlaceRating(place);
        }
    }

    private void recalculatePlaceRating(Place place) {
        Double avg = reviewRepository.calculateAverageRating(place.getId());
        Long count = reviewRepository.countByPlaceId(place.getId());

        if (avg != null && count != null && count > 0) {
            BigDecimal roundedAvg = BigDecimal.valueOf(avg).setScale(1, RoundingMode.HALF_UP);
            place.setAverageRating(roundedAvg);
            place.setReviewCount(count.intValue());
        } else {
            place.setAverageRating(BigDecimal.ZERO);
            place.setReviewCount(0);
        }

        placeRepository.save(place);
        log.info("Recalculated place ID: {} -> averageRating: {}, reviewCount: {}",
                place.getId(), place.getAverageRating(), place.getReviewCount());
    }

    /**
     * Kiểm duyệt: ẩn/hiện review. Số điểm trung bình & lượt đánh giá của địa
     * điểm được tính lại ngay (review ẩn không được tính — số liệu luôn thật).
     */
    @Transactional
    public ReviewDto setReviewHidden(Long reviewId, boolean hidden) {
        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Đánh giá không tồn tại với ID: " + reviewId));
        review.setIsHidden(hidden);
        Review saved = reviewRepository.save(review);
        log.info("Review ID: {} hidden={} (moderation)", reviewId, hidden);

        Place place = saved.getPlace();
        if (place != null) {
            recalculatePlaceRating(place);
        }
        return toDto(saved);
    }

    /** Xóa vĩnh viễn review bởi ADMIN/MODERATOR (không cần là tác giả). */
    @Transactional
    public void deleteReviewByModerator(Long reviewId) {
        Review review = reviewRepository.findById(reviewId)
                .orElseThrow(() -> new ResourceNotFoundException("Đánh giá không tồn tại với ID: " + reviewId));
        Place place = review.getPlace();
        reviewRepository.delete(review);
        log.info("Review ID: {} permanently deleted by moderator", reviewId);
        if (place != null) {
            recalculatePlaceRating(place);
        }
    }

    public ReviewDto toDto(Review review) {
        if (review == null) return null;

        User author = review.getAuthor();
        Place place = review.getPlace();

        boolean isAuthorAdmin = author != null && author.getRoles() != null && author.getRoles().stream()
                .anyMatch(r -> r.getName() != null && r.getName().toUpperCase().contains("ADMIN"));
        String authorTier = author != null && author.getTier() != null && !author.getTier().isBlank()
                ? author.getTier().toLowerCase() : "bronze";
        if (isAuthorAdmin) {
            authorTier = "diamond";
        }
        String authorRole = isAuthorAdmin ? "Quản trị viên" : "Thành viên";

        return ReviewDto.builder()
                .id(review.getId())
                .placeId(place != null ? place.getId() : null)
                .placeName(place != null ? place.getName() : null)
                .placeCity(place != null ? place.getCity() : null)
                .authorId(author != null ? author.getId() : null)
                .authorName(author != null ? author.getFullName() : "Du khách Wayfare")
                .authorHandle(author != null ? author.getHandle() : "@traveler")
                .authorEmail(author != null ? author.getEmail() : null)
                .authorAvatar(author != null ? author.getAvatarUrl() : null)
                .authorTier(authorTier)
                .authorRole(authorRole)
                .rating(review.getRating())
                .comment(review.getComment())
                .isHidden(Boolean.TRUE.equals(review.getIsHidden()))
                .createdAt(review.getCreatedAt())
                .build();
    }
}


