package com.wayfare.modules.community.service;

import com.wayfare.common.dto.PagedResponse;
import com.wayfare.modules.community.dto.CommentDto;
import com.wayfare.modules.itinerary.dto.ItineraryDto;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.community.dto.PostDto;
import com.wayfare.modules.community.dto.UpdatePostRequest;
import com.wayfare.modules.community.dto.ReportPostRequest;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.community.dto.CreatePostRequest;
import com.wayfare.modules.community.dto.CreateCommentRequest;
import com.wayfare.modules.community.dto.PostLikerDto;

import com.wayfare.entity.*;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.PostLikeRepository;
import com.wayfare.repository.PostCommentRepository;
import com.wayfare.repository.UserRepository;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.ItineraryDetailRepository;
import com.wayfare.repository.ReportRepository;
import com.wayfare.repository.PostBookmarkRepository;
import com.wayfare.repository.UserFollowRepository;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;
import com.wayfare.exception.ResourceNotFoundException;

@Service
@Slf4j
public class PostService {

    private final PostRepository postRepository;
    private final PostLikeRepository postLikeRepository;
    private final PostCommentRepository postCommentRepository;
    private final UserRepository userRepository;
    private final ItineraryRepository itineraryRepository;
    private final ItineraryDetailRepository itineraryDetailRepository;
    private final PlaceRepository placeRepository;
    private final NotificationService notificationService;
    private final ActivityLogService activityLogService;
    private final AiContentModerationService aiContentModerationService;
    private final ReportRepository reportRepository;
    private final PostBookmarkRepository postBookmarkRepository;
    private final UserFollowRepository userFollowRepository;
    private final com.wayfare.modules.user.service.UserTierSyncService userTierSyncService;
    private final com.wayfare.modules.itinerary.service.ItineraryService itineraryService;

    public PostService(PostRepository postRepository,
                       PostLikeRepository postLikeRepository,
                       PostCommentRepository postCommentRepository,
                       UserRepository userRepository,
                       ItineraryRepository itineraryRepository,
                       ItineraryDetailRepository itineraryDetailRepository,
                       PlaceRepository placeRepository,
                       NotificationService notificationService,
                       ActivityLogService activityLogService,
                       AiContentModerationService aiContentModerationService,
                       ReportRepository reportRepository,
                       PostBookmarkRepository postBookmarkRepository,
                       UserFollowRepository userFollowRepository,
                       com.wayfare.modules.user.service.UserTierSyncService userTierSyncService,
                       com.wayfare.modules.itinerary.service.ItineraryService itineraryService) {
        this.postRepository = postRepository;
        this.postLikeRepository = postLikeRepository;
        this.postCommentRepository = postCommentRepository;
        this.userRepository = userRepository;
        this.itineraryRepository = itineraryRepository;
        this.itineraryDetailRepository = itineraryDetailRepository;
        this.placeRepository = placeRepository;
        this.notificationService = notificationService;
        this.activityLogService = activityLogService;
        this.aiContentModerationService = aiContentModerationService;
        this.reportRepository = reportRepository;
        this.postBookmarkRepository = postBookmarkRepository;
        this.userFollowRepository = userFollowRepository;
        this.userTierSyncService = userTierSyncService;
        this.itineraryService = itineraryService;
    }

    private String resolveAuthorTier(User author) {
        return userTierSyncService.computeEffectiveTier(author);
    }

    private boolean isModerationLocked(String status) {
        if (status == null) return false;
        String s = status.trim().toUpperCase();
        return "HIDDEN".equals(s) || "REMOVED".equals(s) || "PENDING_REPORT".equals(s) || "PENDING_REVIEW".equals(s);
    }

    private String serializeTaggedUserIds(List<Long> ids) {
        if (ids == null || ids.isEmpty()) return null;
        return ids.stream()
                .filter(Objects::nonNull)
                .distinct()
                .map(String::valueOf)
                .collect(Collectors.joining(","));
    }

    private List<Long> parseTaggedUserIds(String raw) {
        if (raw == null || raw.isBlank()) return List.of();
        List<Long> ids = new ArrayList<>();
        for (String part : raw.split(",")) {
            String t = part.trim();
            if (t.isEmpty()) continue;
            try {
                ids.add(Long.parseLong(t));
            } catch (NumberFormatException ignored) {
            }
        }
        return ids;
    }

    private void notifyTaggedUsers(List<Long> taggedIds, User author, Post post) {
        if (taggedIds == null || taggedIds.isEmpty() || author == null || post == null) return;
        for (Long taggedId : taggedIds) {
            if (taggedId == null || taggedId.equals(author.getId())) continue;
            userRepository.findById(taggedId).ifPresent(tagged -> {
                try {
                    notificationService.sendNotification(
                            tagged,
                            author,
                            "TAG",
                            author.getFullName() + " đã gắn thẻ bạn trong một bài viết mới: '" + post.getTitle() + "'",
                            "/community?postId=" + post.getId()
                    );
                } catch (Exception e) {
                    log.warn("Failed to notify tagged user {}: {}", taggedId, e.getMessage());
                }
            });
        }
    }

    private String clampString(String value, int maxLength) {
        if (value == null) return null;
        String trimmed = value.trim();
        return trimmed.length() > maxLength ? trimmed.substring(0, maxLength) : trimmed;
    }

    @Transactional(readOnly = true)
    public List<PostDto> getCommunityPosts(String category, String keyword, String currentUserEmail) {
        return getCommunityPosts(category, keyword, currentUserEmail, null);
    }

    @Transactional(readOnly = true)
    public List<PostDto> getCommunityPosts(String category, String keyword, String currentUserEmail, Long placeId) {
        log.info("Fetching community posts with category='{}', keyword='{}', user='{}', placeId='{}'", category, keyword, currentUserEmail, placeId);

        final User currentUser = resolveViewer(currentUserEmail);
        List<Post> posts = loadVisiblePosts(category, keyword, currentUser, placeId);
        return posts.stream().map(p -> mapToDto(p, currentUser)).collect(Collectors.toList());
    }

    /**
     * Danh sách bài viết cộng đồng có phân trang (opt-in qua query param page/size).
     * Việc lọc visibility/category/pending/placeId vẫn giữ nguyên; chỉ map DTO cho đúng trang
     * để giảm payload và giảm số câu query N+1 khi danh sách lớn.
     */
    @Transactional(readOnly = true)
    public PagedResponse<PostDto> getCommunityPostsPaged(String category, String keyword,
                                                         String currentUserEmail, int page, int size) {
        return getCommunityPostsPaged(category, keyword, currentUserEmail, null, page, size);
    }

    @Transactional(readOnly = true)
    public PagedResponse<PostDto> getCommunityPostsPaged(String category, String keyword,
                                                         String currentUserEmail, Long placeId, int page, int size) {
        int safePage = Math.max(page, 0);
        int safeSize = Math.min(Math.max(size, 1), 50);
        log.info("Fetching paged community posts - page: {}, size: {}, category='{}', keyword='{}', user='{}', placeId='{}'",
                safePage, safeSize, category, keyword, currentUserEmail, placeId);

        final User currentUser = resolveViewer(currentUserEmail);
        org.springframework.data.domain.Page<Post> resultPage = loadVisiblePostsPage(
                category, keyword, currentUser, placeId,
                org.springframework.data.domain.PageRequest.of(safePage, safeSize));
        List<PostDto> items = resultPage.getContent().stream()
                .map(p -> mapToDto(p, currentUser))
                .collect(Collectors.toList());

        return PagedResponse.<PostDto>builder()
                .items(items)
                .page(safePage)
                .size(safeSize)
                .totalElements(resultPage.getTotalElements())
                .totalPages(resultPage.getTotalPages())
                .hasNext(resultPage.hasNext())
                .build();
    }

    private User resolveViewer(String email) {
        return (email != null && !email.isBlank()) ? resolveUser(email) : null;
    }

    /**
     * Lọc bài viết hiển thị theo visibility, pending review, category và placeId.
     * Tách riêng để tái sử dụng cho cả API phân trang và không phân trang.
     */
    private List<Post> loadVisiblePosts(String category, String keyword, User currentUser, Long placeId) {
        return loadVisiblePostsPage(category, keyword, currentUser, placeId,
                org.springframework.data.domain.Pageable.unpaged()).getContent();
    }

    private org.springframework.data.domain.Page<Post> loadVisiblePostsPage(
            String category, String keyword, User currentUser, Long placeId,
            org.springframework.data.domain.Pageable pageable) {
        String kw = (keyword != null && !keyword.isBlank()) ? keyword.trim() : null;
        String cat = (category != null && !category.isBlank()
                && !category.equalsIgnoreCase("ALL") && !category.equalsIgnoreCase("Tất cả"))
                ? category.trim() : null;
        Long viewerId = currentUser != null ? currentUser.getId() : null;
        return postRepository.findVisibleCommunityFeed(viewerId, kw, cat, placeId, pageable);
    }

    public User resolveUser(String email) {
        if (email != null && !email.trim().isEmpty()) {
            return userRepository.findByEmail(email.trim()).orElse(null);
        }
        return null;
    }

    public User requireUser(String email) {
        User user = resolveUser(email);
        if (user == null) {
            throw new ResourceNotFoundException("Vui lòng đăng nhập để thực hiện thao tác này!");
        }
        return user;
    }

    @Transactional(readOnly = true)
    public PostDto getPostById(Long id, String currentUserEmail) {
        return getPostById(id, currentUserEmail, false);
    }

    @Transactional(readOnly = true)
    public PostDto getPostById(Long id, String currentUserEmail, boolean canReviewPending) {
        Post post = postRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + id));
        User currentUser = resolveUser(currentUserEmail);
        boolean isOwner = currentUser != null && post.getAuthor() != null
                && currentUser.getId().equals(post.getAuthor().getId());
        if (!"ACTIVE".equalsIgnoreCase(post.getStatus())
                && !("PENDING_REVIEW".equalsIgnoreCase(post.getStatus()) && isOwner)
                && !("PENDING_REVIEW".equalsIgnoreCase(post.getStatus()) && canReviewPending)) {
            throw new ResourceNotFoundException("Bài viết không tồn tại với ID: " + id);
        }
        if (!canViewPostAudience(post, currentUser)) {
            throw new ResourceNotFoundException("Bài viết không tồn tại với ID: " + id);
        }
        return mapToDto(post, currentUser);
    }

    private boolean canViewPostAudience(Post post, User viewer) {
        String visibility = post.getVisibility() != null ? post.getVisibility().trim().toUpperCase() : "PUBLIC";
        if ("PUBLIC".equals(visibility)) return true;

        User author = post.getAuthor();
        if (viewer == null || author == null) return false;
        if (viewer.getId().equals(author.getId())) return true;
        if ("FRIENDS".equals(visibility)) {
            return userFollowRepository.existsByFollowerIdAndFollowingId(viewer.getId(), author.getId())
                    && userFollowRepository.existsByFollowerIdAndFollowingId(author.getId(), viewer.getId());
        }
        return false;
    }

    private void requirePostVisible(Post post, User viewer) {
        if (!canViewPostContent(post, viewer)) {
            throw new ResourceNotFoundException("Bài viết không tồn tại hoặc bạn không có quyền xem.");
        }
    }

    private boolean canViewPostContent(Post post, User viewer) {
        boolean isOwner = viewer != null && post.getAuthor() != null
                && viewer.getId().equals(post.getAuthor().getId());
        boolean canSeeStatus = "ACTIVE".equalsIgnoreCase(post.getStatus())
                || ("PENDING_REVIEW".equalsIgnoreCase(post.getStatus()) && isOwner);
        return canSeeStatus && canViewPostAudience(post, viewer);
    }

    @Transactional
    public PostDto createPost(CreatePostRequest request, String currentUserEmail, HttpServletRequest httpRequest) {
        log.info("Creating new community post by user '{}': {}", currentUserEmail, request.getTitle());

        User author = requireUser(currentUserEmail);

        Itinerary attachedItinerary = null;
        if (request.getItineraryId() != null) {
            attachedItinerary = itineraryRepository.findById(request.getItineraryId()).orElse(null);
        }

        Place attachedPlace = null;
        if (request.getPlaceId() != null) {
            attachedPlace = placeRepository.findById(request.getPlaceId()).orElse(null);
        }

        Post sharedOriginalPost = null;
        boolean sharesRestrictedPost = false;
        if (request.getSharedPostId() != null) {
            sharedOriginalPost = postRepository.findById(request.getSharedPostId()).orElse(null);
            if (sharedOriginalPost == null) {
                throw new ResourceNotFoundException("Bài viết gốc không tồn tại.");
            }
            Set<Long> visitedShares = new java.util.HashSet<>();
            Post source = sharedOriginalPost;
            while (source != null) {
                if (source.getId() != null && !visitedShares.add(source.getId())) {
                    throw new IllegalArgumentException("Chuỗi chia sẻ bài viết không hợp lệ.");
                }
                requirePostVisible(source, author);
                String sourceVisibility = source.getVisibility() != null
                        ? source.getVisibility().trim().toUpperCase() : "PUBLIC";
                sharesRestrictedPost |= !"PUBLIC".equals(sourceVisibility);
                if (source.getSharedPost() == null) {
                    sharedOriginalPost = source;
                }
                source = source.getSharedPost();
            }
            String shareVisibility = request.getVisibility() != null
                    ? request.getVisibility().trim().toUpperCase() : "PUBLIC";
            if (sharesRestrictedPost && !"PRIVATE".equals(shareVisibility)) {
                throw new org.springframework.security.access.AccessDeniedException(
                        "Bài viết giới hạn Bạn bè/riêng tư chỉ có thể được chia sẻ lại ở chế độ Chỉ mình tôi."
                );
            }
        }

        String title = request.getTitle();
        if (title == null || title.isBlank()) {
            if (sharedOriginalPost != null) {
                String origAuthor = sharedOriginalPost.getAuthor() != null ? sharedOriginalPost.getAuthor().getFullName() : "thành viên";
                title = "Chia sẻ bài viết của " + origAuthor;
            } else if (attachedPlace != null) {
                title = "Check-in tại " + attachedPlace.getName();
            } else {
                title = request.getContent() != null && request.getContent().length() > 50
                        ? request.getContent().substring(0, 47) + "..."
                        : (request.getContent() != null && !request.getContent().isBlank() ? request.getContent() : "Bài viết chia sẻ");
            }
        }

        List<String> imgList = new ArrayList<>();
        if (request.getImages() != null && !request.getImages().isEmpty()) {
            for (String img : request.getImages()) {
                if (img != null && !img.isBlank()) imgList.add(img.trim());
            }
        } else if (request.getImageUrl() != null && !request.getImageUrl().isBlank()) {
            imgList.add(request.getImageUrl().trim());
        }

        // 1. Run WanderAI Content Moderation & Safety Inspection
        String textToScan = (request.getContent() != null && !request.getContent().isBlank())
                ? request.getContent()
                : (sharedOriginalPost != null ? sharedOriginalPost.getContent() : "Bài viết chia sẻ");

        boolean isSharedPost = sharedOriginalPost != null;
        boolean hasItinerary = attachedItinerary != null || (sharedOriginalPost != null && sharedOriginalPost.getItinerary() != null);

        AiContentModerationService.ModerationResult aiResult =
                aiContentModerationService.moderate(title, textToScan, request.getLocationTag(), request.getCategory(), hasItinerary, isSharedPost);

        boolean isAdmin = author.getRoles() != null && author.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        boolean requiresManualReview = !isAdmin && !aiResult.isApproved();
        String initialStatus = requiresManualReview ? "PENDING_REVIEW" : "ACTIVE";
        String postCategory = aiResult.isApproved()
                ? (request.getCategory() != null && !request.getCategory().isBlank() ? request.getCategory() : (sharedOriginalPost != null && sharedOriginalPost.getCategory() != null ? sharedOriginalPost.getCategory() : "Chia sẻ hành trình"))
                : aiResult.getCategory();

        String imagesStr = imgList.isEmpty() ? null : String.join(";;;", imgList);

        String defaultLocation = attachedItinerary != null ? attachedItinerary.getDestination()
                : (attachedPlace != null ? (attachedPlace.getCity() != null ? attachedPlace.getName() + ", " + attachedPlace.getCity() : attachedPlace.getName())
                : (sharedOriginalPost != null ? sharedOriginalPost.getLocationTag() : "Việt Nam"));

        String resolvedLocationTag = request.getLocationTag() != null && !request.getLocationTag().isBlank() ? request.getLocationTag() : defaultLocation;
        Post newPost = Post.builder()
                .author(author)
                .title(clampString(title, 200))
                .content(request.getContent() != null ? request.getContent() : "")
                .locationTag(clampString(resolvedLocationTag, 150))
                .images(imagesStr)
                .videoUrl(clampString(request.getVideoUrl(), 500))
                .visibility(clampString(request.getVisibility() != null && !request.getVisibility().isBlank() ? request.getVisibility() : "PUBLIC", 20))
                .category(clampString(postCategory, 100))
                .badgeText(clampString(aiResult.getBadgeText(), 100))
                .itinerary(attachedItinerary)
                .place(attachedPlace)
                .sharedPost(sharedOriginalPost)
                .likeCount(0)
                .commentCount(0)
                .commentLocked(Boolean.TRUE.equals(request.getCommentLocked()))
                .reportsCount(0)
                .reportReason(null)
                .flagSource(aiResult.isApproved() ? null : "AI")
                .status(initialStatus)
                .aiSafetyScore(aiResult.getSafetyScore())
                .aiFlagReason(aiResult.getFlagReason() != null ? aiResult.getFlagReason() : aiResult.getAiAnalysis())
                .taggedUserIds(serializeTaggedUserIds(request.getTaggedUserIds()))
                .createdAt(java.time.LocalDateTime.now(java.time.ZoneId.of("Asia/Ho_Chi_Minh")))
                .build();

        Post saved = postRepository.save(newPost);
        log.info("Community post saved successfully with ID: {}, Status: {}, AI Score: {}", saved.getId(), saved.getStatus(), saved.getAiSafetyScore());
        userTierSyncService.syncUserTier(author);

        // Audit log & Notifications
        if (!requiresManualReview) {
            activityLogService.recordLog(author, "CREATE_POST",
                    (isAdmin ? "Quản trị viên đăng bài viết: '" : "AI duyệt tự động bài viết: '") + saved.getTitle() + "'",
                    httpRequest);

            // Send success notification to author
            try {
                notificationService.sendNotification(
                        author,
                        null,
                        "AI_READY",
                        "Chúc mừng! Bài viết '" + saved.getTitle() + "' của bạn đã vượt qua thẩm định AI an toàn (Điểm an toàn: " + aiResult.getSafetyScore() + "/100) và đã được đăng công khai!",
                        "/community"
                );
            } catch (Exception e) {
                log.warn("Failed to send post success notification: {}", e.getMessage());
            }

            // If this is a shared post, notify the original post's author
            if (sharedOriginalPost != null && sharedOriginalPost.getAuthor() != null) {
                User originalAuthor = sharedOriginalPost.getAuthor();
                if (!originalAuthor.getId().equals(author.getId())) {
                    try {
                        String origTitle = sharedOriginalPost.getTitle() != null && !sharedOriginalPost.getTitle().isBlank()
                                ? (sharedOriginalPost.getTitle().length() > 50
                                    ? sharedOriginalPost.getTitle().substring(0, 47) + "..."
                                    : sharedOriginalPost.getTitle())
                                : "bài viết";
                        String shareMessage = author.getFullName() + " đã chia sẻ bài viết '" + origTitle + "' của bạn lên Bảng tin cộng đồng.";
                        notificationService.sendNotification(
                                originalAuthor,
                                author,
                                "SHARE",
                                shareMessage,
                                "/community?post=" + saved.getId()
                        );
                        log.info("Sent SHARE notification to post owner id={}, email={} by actor id={}",
                                originalAuthor.getId(), originalAuthor.getEmail(), author.getId());
                    } catch (Exception e) {
                        log.warn("Failed to send SHARE notification to original post author: {}", e.getMessage());
                    }
                }
            }

            // Send mention notifications to followed users tagged in post content
            checkAndNotifyTaggedFollowedUsers(saved.getContent(), author, saved, "POST");
            notifyTaggedUsers(request.getTaggedUserIds(), author, saved);
        } else {
            activityLogService.recordLog(author,
                    aiResult.isApproved() ? "POST_PENDING_REVIEW" : "AI_FLAG_POST",
                    (aiResult.isApproved() ? "Bài viết mới chờ duyệt thủ công: '" : "AI gắn cờ bài viết, chuyển hàng đợi duyệt: '") + saved.getTitle() + "'",
                    httpRequest);

            if (!aiResult.isApproved()) {
                try {
                    com.wayfare.entity.Report report = com.wayfare.entity.Report.builder()
                            .targetType("POST")
                            .targetId(saved.getId())
                            .targetTitle(saved.getTitle())
                            .reporter(author)
                            .category(aiResult.getCategory() != null ? aiResult.getCategory() : "Nguy cơ an toàn & Pháp luật")
                            .reason(aiResult.getFlagReason())
                            .aiAnalysisSnippet("WanderAI Shield: Điểm an toàn " + aiResult.getSafetyScore() + "/100. Các vi phạm: " + String.join("; ", aiResult.getFlaggedViolations()))
                            .status("PENDING")
                            .build();
                    reportRepository.save(report);
                } catch (Exception e) {
                    log.warn("Failed to save automated post report: {}", e.getMessage());
                }
            }

            try {
                notificationService.sendNotification(
                        author,
                        null,
                        "SYSTEM",
                        "Bài viết '" + saved.getTitle() + "' đã được nhận và đang chờ Quản trị viên phê duyệt.",
                        "/community?postId=" + saved.getId()
                );
            } catch (Exception e) {
                log.warn("Failed to notify post author about moderation status: {}", e.getMessage());
            }

            try {
                notificationService.notifyAdmins(
                        "POST_MODERATION",
                        "Bài viết mới từ " + author.getFullName() + ": '" + saved.getTitle() + "' (#" + saved.getId() + ") đang chờ duyệt.",
                        "/admin/reports"
                );
            } catch (Exception e) {
                log.warn("Failed to notify admins about pending post {}: {}", saved.getId(), e.getMessage());
            }
        }

        return mapToDto(saved, author);
    }

    @Transactional
    public Map<String, Object> toggleLikePost(Long postId, String currentUserEmail) {
        log.info("Toggle like for post {} by {}", postId, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));

        User user = requireUser(currentUserEmail);
        requirePostVisible(post, user);

        Optional<PostLike> existingLike = postLikeRepository.findByUserIdAndPostId(user.getId(), postId);
        boolean isLiked;

        if (existingLike.isPresent()) {
            postLikeRepository.delete(existingLike.get());
            postRepository.updateLikeCount(postId, -1);
            isLiked = false;
        } else {
            PostLike newLike = PostLike.builder()
                    .user(user)
                    .post(post)
                    .build();
            postLikeRepository.save(newLike);
            postRepository.updateLikeCount(postId, 1);
            isLiked = true;

            // Send notification to author if not liking own post
            if (post.getAuthor() != null && !post.getAuthor().getId().equals(user.getId())) {
                try {
                    notificationService.sendNotification(
                            post.getAuthor(),
                            user,
                            "LIKE",
                            user.getFullName() + " đã thích bài viết '" + post.getTitle() + "' của bạn.",
                            "/community?postId=" + post.getId()
                    );
                } catch (Exception e) {
                    log.warn("Failed to send LIKE notification: {}", e.getMessage());
                }
            }
        }

        int accurateLikeCount = (int) postLikeRepository.countByPostId(postId);
        return Map.of("isLiked", isLiked, "likeCount", accurateLikeCount);
    }

    @Transactional(readOnly = true)
    public List<PostLikerDto> getPostLikers(Long postId, String currentUserEmail) {
        log.info("Fetching likers for post {}: viewer={}", postId, currentUserEmail);
        if (!postRepository.existsById(postId)) {
            throw new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId);
        }

        User viewer = null;
        if (currentUserEmail != null && !currentUserEmail.isBlank()) {
            viewer = userRepository.findByEmail(currentUserEmail).orElse(null);
        }
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));
        requirePostVisible(post, viewer);

        List<PostLike> likes = postLikeRepository.findByPostIdWithUserOrderByCreatedAtDesc(postId);
        final User currentViewer = viewer;

        return likes.stream().map(like -> {
            User u = like.getUser();
            boolean isFollowing = false;
            boolean isMe = false;
            if (currentViewer != null) {
                isMe = currentViewer.getId().equals(u.getId());
                if (!isMe) {
                    isFollowing = userFollowRepository.existsByFollowerIdAndFollowingId(currentViewer.getId(), u.getId());
                }
            }

            String roleName = (u.getRoles() != null && u.getRoles().stream().anyMatch(r -> r.getName().contains("ADMIN")))
                    ? "Quản trị viên"
                    : "Thành viên";

            return PostLikerDto.builder()
                    .id(u.getId())
                    .fullName(u.getFullName())
                    .handle(u.getHandle() != null ? u.getHandle() : ("@" + (u.getEmail() != null ? u.getEmail().split("@")[0] : "user")))
                    .avatarUrl(u.getAvatarUrl())
                    .bio(u.getBio())
                    .role(roleName)
                    .isFollowing(isFollowing)
                    .isMe(isMe)
                    .likedAt(like.getCreatedAt())
                    .build();
        }).collect(Collectors.toList());
    }

    @Transactional
    public Map<String, Object> toggleBookmarkPost(Long postId, String currentUserEmail) {
        log.info("Toggling bookmark on post {} by user {}", postId, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));

        User user = requireUser(currentUserEmail);
        requirePostVisible(post, user);

        Optional<PostBookmark> existingBookmark = postBookmarkRepository.findByUserIdAndPostId(user.getId(), postId);
        boolean isBookmarked;

        if (existingBookmark.isPresent()) {
            postBookmarkRepository.delete(existingBookmark.get());
            isBookmarked = false;
            log.info("User {} removed bookmark on post {}", user.getEmail(), postId);
        } else {
            PostBookmark newBookmark = PostBookmark.builder()
                    .user(user)
                    .post(post)
                    .build();
            postBookmarkRepository.save(newBookmark);
            isBookmarked = true;
            log.info("User {} saved bookmark on post {}", user.getEmail(), postId);
        }

        return Map.of("isBookmarked", isBookmarked, "postId", postId);
    }

    @Transactional(readOnly = true)
    public List<Long> getBookmarkedPostIds(String currentUserEmail) {
        User user = requireUser(currentUserEmail);
        return postBookmarkRepository.findByUserIdOrderByCreatedAtDesc(user.getId()).stream()
                .map(PostBookmark::getPost)
                .filter(post -> post != null && canViewPostAudience(post, user)
                        && ("ACTIVE".equalsIgnoreCase(post.getStatus())
                        || ("PENDING_REVIEW".equalsIgnoreCase(post.getStatus())
                        && post.getAuthor() != null && user.getId().equals(post.getAuthor().getId()))))
                .map(Post::getId)
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<PostDto> getMyPosts(String currentUserEmail) {
        User user = requireUser(currentUserEmail);
        return postRepository.findByAuthorOrderByCreatedAtDesc(user).stream()
                .filter(p -> !"DELETED".equalsIgnoreCase(p.getStatus()))
                .map(p -> mapToDto(p, user))
                .collect(Collectors.toList());
    }

    @Transactional(readOnly = true)
    public List<PostDto> getBookmarkedPosts(String currentUserEmail) {
        User user = requireUser(currentUserEmail);
        List<PostBookmark> bookmarks = postBookmarkRepository.findByUserIdOrderByCreatedAtDesc(user.getId());
        return bookmarks.stream()
                .map(PostBookmark::getPost)
                .filter(p -> p != null && canViewPostAudience(p, user)
                        && ("ACTIVE".equalsIgnoreCase(p.getStatus())
                        || ("PENDING_REVIEW".equalsIgnoreCase(p.getStatus())
                        && p.getAuthor() != null && user.getId().equals(p.getAuthor().getId()))))
                .map(p -> mapToDto(p, user))
                .collect(Collectors.toList());
    }

    @Transactional
    public PostDto toggleCommentLock(Long postId, String currentUserEmail) {
        log.info("Toggle comment lock for post {} by {}", postId, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));

        User currentUser = requireUser(currentUserEmail);
        boolean isAdmin = currentUser.getRoles() != null && currentUser.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        var authToggle = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean canModeratePosts = authToggle != null && authToggle.getAuthorities() != null && authToggle.getAuthorities().stream()
                .anyMatch(a -> "POSTS_HIDE".equals(a.getAuthority()) || "POSTS_RESTORE".equals(a.getAuthority()) || "POSTS_APPROVE".equals(a.getAuthority()));

        if (!post.getAuthor().getId().equals(currentUser.getId()) && !isAdmin && !canModeratePosts) {
            throw new RuntimeException("Bạn không có quyền bật/tắt bình luận cho bài viết này!");
        }

        boolean currentLocked = post.isCommentLocked();
        post.setCommentLocked(!currentLocked);
        Post saved = postRepository.save(post);
        log.info("Post {} comment lock changed to: {}", postId, saved.isCommentLocked());

        return mapToDto(saved, currentUser);
    }

    @Transactional(readOnly = true)
    public List<CommentDto> getPostComments(Long postId) {
        return getPostComments(postId, null);
    }

    @Transactional(readOnly = true)
    public List<CommentDto> getPostComments(Long postId, String currentUserEmail) {
        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));
        requirePostVisible(post, resolveViewer(currentUserEmail));
        List<PostComment> allComments = postCommentRepository.findByPostIdOrderByCreatedAtAsc(postId);
        Map<Long, CommentDto> dtoMap = new LinkedHashMap<>();
        List<CommentDto> rootComments = new ArrayList<>();

        for (PostComment c : allComments) {
            CommentDto dto = mapCommentToDto(c);
            dtoMap.put(c.getId(), dto);
        }

        for (PostComment c : allComments) {
            CommentDto dto = dtoMap.get(c.getId());
            if (c.getParent() != null && dtoMap.containsKey(c.getParent().getId())) {
                CommentDto parentDto = dtoMap.get(c.getParent().getId());
                if (parentDto.getReplies() == null) {
                    parentDto.setReplies(new ArrayList<>());
                }
                parentDto.getReplies().add(dto);
            } else {
                rootComments.add(dto);
            }
        }

        return rootComments;
    }

    @Transactional(readOnly = true)
    public long getCommentCount(Long postId) {
        return postCommentRepository.countByPostId(postId);
    }

    @Transactional
    public CommentDto addComment(Long postId, CreateCommentRequest request, String currentUserEmail) {
        log.info("Adding comment to post {} by user {}: parentId={}, replyToUserId={}, content={}",
                postId, currentUserEmail, request.getParentId(), request.getReplyToUserId(), request.getContent());

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new RuntimeException("Bài viết không tồn tại: " + postId));

        if (post.isCommentLocked()) {
            log.warn("Blocked comment attempt on locked post {} by user {}", postId, currentUserEmail);
            throw new RuntimeException("Tác giả đã tắt tính năng bình luận cho bài viết này.");
        }

        User user = requireUser(currentUserEmail);
        requirePostVisible(post, user);

        PostComment parent = null;
        if (request.getParentId() != null) {
            parent = postCommentRepository.findById(request.getParentId()).orElse(null);
            if (parent == null || parent.getPost() == null || !postId.equals(parent.getPost().getId())) {
                throw new IllegalArgumentException("Bình luận cha không thuộc bài viết này.");
            }
            // If replying to a reply, flatten to root parent to maintain clean 1-level thread hierarchy
            if (parent.getParent() != null) {
                parent = parent.getParent();
            }
        }

        User replyToUser = null;
        if (request.getReplyToUserId() != null) {
            replyToUser = userRepository.findById(request.getReplyToUserId()).orElse(null);
        } else if (parent != null) {
            replyToUser = parent.getAuthor();
        }

        PostComment comment = PostComment.builder()
                .post(post)
                .author(user)
                .parent(parent)
                .replyToUser(replyToUser)
                .content(request.getContent())
                .build();

        PostComment saved = postCommentRepository.save(comment);

        long totalComments = postCommentRepository.countByPostId(postId);
        post.setCommentCount((int) totalComments);
        postRepository.save(post);

        // Send notification to author or parent comment author
        try {
            if (replyToUser != null && !replyToUser.getId().equals(user.getId())) {
                notificationService.sendNotification(
                        replyToUser,
                        user,
                        "COMMENT_REPLY",
                        user.getFullName() + " đã trả lời bình luận của bạn trong bài viết '" + post.getTitle() + "'.",
                        "/community?postId=" + post.getId()
                );
            } else if (!post.getAuthor().getId().equals(user.getId())) {
                notificationService.sendNotification(
                        post.getAuthor(),
                        user,
                        "COMMENT",
                        user.getFullName() + " đã bình luận về bài viết của bạn: '" + (request.getContent().length() > 40 ? request.getContent().substring(0, 37) + "..." : request.getContent()) + "'",
                        "/community?postId=" + post.getId()
                );
            }
        } catch (Exception e) {
            log.warn("Failed to send notification for comment: {}", e.getMessage());
        }

        // Send mention notifications to followed users tagged in comment
        checkAndNotifyTaggedFollowedUsers(request.getContent(), user, post, "COMMENT");

        return mapCommentToDto(saved);
    }

    @Transactional
    public void deleteComment(Long postId, Long commentId, String currentUserEmail) {
        log.info("Deleting comment {} on post {} by user {}", commentId, postId, currentUserEmail);

        PostComment comment = postCommentRepository.findById(commentId)
                .orElseThrow(() -> new RuntimeException("Không tìm thấy bình luận với ID: " + commentId));

        if (!comment.getPost().getId().equals(postId)) {
            throw new RuntimeException("Bình luận này không thuộc về bài viết #" + postId);
        }

        User user = requireUser(currentUserEmail);
        requirePostVisible(comment.getPost(), user);

        boolean isCommentAuthor = comment.getAuthor() != null && comment.getAuthor().getId().equals(user.getId());
        boolean isPostAuthor = comment.getPost().getAuthor() != null && comment.getPost().getAuthor().getId().equals(user.getId());
        boolean isAdmin = user.getRoles() != null && user.getRoles().stream()
                .anyMatch(r -> r.getName().contains("ADMIN") || r.getName().contains("MODERATOR"));

        if (!isCommentAuthor && !isPostAuthor && !isAdmin) {
            throw new RuntimeException("Bạn không có quyền xóa bình luận này!");
        }

        // Delete any child replies
        List<PostComment> replies = postCommentRepository.findByParentIdOrderByCreatedAtAsc(commentId);
        if (replies != null && !replies.isEmpty()) {
            postCommentRepository.deleteAll(replies);
        }

        postCommentRepository.delete(comment);

        Post post = comment.getPost();
        long totalRemaining = postCommentRepository.countByPostId(postId);
        post.setCommentCount((int) Math.max(0, totalRemaining));
        postRepository.save(post);

        log.info("Successfully deleted comment {}. Remaining comments on post {}: {}", commentId, postId, totalRemaining);
    }

    @Transactional
    public Map<String, Object> reportPost(Long postId, ReportPostRequest request, String currentUserEmail) {
        log.info("Reporting post {} by user {}: category={}, reason={}", postId, currentUserEmail, request.getCategory(), request.getReason());

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new RuntimeException("Bài viết không tồn tại với ID: " + postId));

        User reporter = requireUser(currentUserEmail);
        requirePostVisible(post, reporter);
        if (post.getAuthor() != null && post.getAuthor().getId().equals(reporter.getId())) {
            throw new IllegalArgumentException("Bạn không thể tự báo cáo bài viết của chính mình.");
        }
        if (reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(
                reporter.getId(), "POST", post.getId(), "PENDING")) {
            throw new IllegalArgumentException("Bạn đã gửi báo cáo cho nội dung này rồi và đang chờ quản trị viên xem xét.");
        }

        String fullReason = request.getReason();
        if (request.getDetails() != null && !request.getDetails().isBlank()) {
            fullReason += " (Chi tiết: " + request.getDetails().trim() + ")";
        }

        String reportCategory = (request.getCategory() != null && !request.getCategory().isBlank())
                ? request.getCategory().trim()
                : (request.getReason() != null ? request.getReason() : "Báo cáo từ thành viên");

        com.wayfare.entity.Report report = com.wayfare.entity.Report.builder()
                .targetType("POST")
                .targetId(post.getId())
                .targetTitle(clampString(post.getTitle(), 255))
                .reporter(reporter)
                .category(clampString(reportCategory, 150))
                .reason(fullReason)
                .description(request.getDetails() != null ? request.getDetails().trim() : null)
                .status("PENDING")
                .build();

        try {
            reportRepository.save(report);
        } catch (org.springframework.dao.DataIntegrityViolationException dup) {
            throw new IllegalArgumentException("Bạn đã gửi báo cáo cho nội dung này rồi và đang chờ quản trị viên xem xét.");
        }

        int currentCount = post.getReportsCount() != null ? post.getReportsCount() : 0;
        post.setReportsCount(currentCount + 1);
        post.setReportReason(fullReason);
        post.setBadgeText((currentCount + 1) + " Lượt báo cáo");
        post.setFlagSource("USER");
        post.setUpdatedAt(LocalDateTime.now());

        postRepository.save(post);

        // Notify ONLY Admins (Never broadcast to regular users)
        try {
            notificationService.cleanupNonAdminReportAlerts();
            notificationService.notifyAdmins(
                    "REPORT_ALERT",
                    "Bài viết #" + postId + " ('" + post.getTitle() + "') nhận báo cáo vi phạm [" + reportCategory + "]: " + fullReason,
                    "/admin/reports"
            );
        } catch (Exception e) {
            log.warn("Failed to notify admins of report on post {}: {}", postId, e.getMessage());
        }

        log.info("Successfully recorded report on post {} by user {}. Publication status unchanged ({}). Total reports: {}",
                postId, currentUserEmail, post.getStatus(), post.getReportsCount());

        // Record Audit Log for Moderation Audit Trail
        try {
            jakarta.servlet.http.HttpServletRequest currentReq = null;
            org.springframework.web.context.request.RequestAttributes attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes) {
                currentReq = ((org.springframework.web.context.request.ServletRequestAttributes) attrs).getRequest();
            }
            activityLogService.recordLog(
                    reporter,
                    "USER_REPORT_POST",
                    "Thành viên " + reporter.getFullName() + " báo cáo bài viết #" + postId + " ('" + post.getTitle() + "') vi phạm [" + reportCategory + "]: " + fullReason,
                    currentReq
            );
        } catch (Exception logEx) {
            log.warn("Failed to record audit log for reportPost {}: {}", postId, logEx.getMessage());
        }

        return Map.of(
                "success", true,
                "message", "Cảm ơn bạn đã gửi báo cáo. Ban Quản Trị Wayfare sẽ xem xét bài viết này trong thời gian sớm nhất!",
                "reportsCount", post.getReportsCount()
        );
    }

    @Transactional
    public ItineraryDto cloneItineraryFromPost(Long postId, String currentUserEmail) {
        log.info("Cloning itinerary from post {} for user {}", postId, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new RuntimeException("Bài viết không tồn tại: " + postId));

        if (post.getItinerary() == null) {
            throw new RuntimeException("Bài viết này không có lộ trình đính kèm!");
        }

        User user = requireUser(currentUserEmail);
        requirePostVisible(post, user);

        Itinerary original = post.getItinerary();

        // Chặn chính chủ tự sao chép lịch trình của chính mình
        if (original.getCreator() != null && original.getCreator().getId().equals(user.getId())) {
            log.warn("User {} attempted to clone their own itinerary from post {}", currentUserEmail, postId);
            throw new RuntimeException("Bạn là tác giả của lịch trình này nên không thể tự sao chép!");
        }

        ItineraryDto cloned = itineraryService.cloneItineraryContent(original, user);
        if (post.getAuthor() != null && !post.getAuthor().getId().equals(user.getId())) {
            try {
                notificationService.sendNotification(
                        post.getAuthor(),
                        user,
                        "ITINERARY_SHARED",
                        user.getFullName() + " đã lưu bản sao chuyến đi '" + original.getTitle() + "' từ bài viết của bạn vào Lịch trình cá nhân.",
                        "/itineraries?itineraryId=" + original.getId()
                );
            } catch (Exception e) {
                log.warn("Failed to send clone notification to original author: {}", e.getMessage());
            }
        }
        return cloned;
    }

    @Transactional
    public PostDto updatePost(Long postId, UpdatePostRequest request, String currentUserEmail, HttpServletRequest httpRequest) {
        log.info("Updating post ID {} by user '{}': {}", postId, currentUserEmail, request.getTitle());

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại với ID: " + postId));

        User currentUser = requireUser(currentUserEmail);
        boolean isAdmin = currentUser.getRoles() != null && currentUser.getRoles().stream()
                .anyMatch(role -> "ROLE_ADMIN".equalsIgnoreCase(role.getName()));
        var authUpdate = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean canModeratePosts = authUpdate != null && authUpdate.getAuthorities() != null && authUpdate.getAuthorities().stream()
                .anyMatch(a -> "POSTS_HIDE".equals(a.getAuthority()) || "POSTS_RESTORE".equals(a.getAuthority()) || "POSTS_APPROVE".equals(a.getAuthority()));

        if (!post.getAuthor().getId().equals(currentUser.getId()) && !isAdmin && !canModeratePosts) {
            throw new RuntimeException("Bạn không có quyền chỉnh sửa bài viết của người khác!");
        }

        String title = request.getTitle();
        if (title == null || title.isBlank()) {
            title = request.getContent().length() > 50 ? request.getContent().substring(0, 47) + "..." : request.getContent();
        }

        // Re-evaluate with WanderAI Safety Shield
        AiContentModerationService.ModerationResult aiResult =
                aiContentModerationService.moderate(title, request.getContent(), request.getLocationTag(), request.getCategory(), post.getItinerary() != null);

        boolean requiresManualReview = !isAdmin && !aiResult.isApproved();
        String existingStatus = post.getStatus() != null ? post.getStatus() : "ACTIVE";
        String status;
        if (isModerationLocked(existingStatus)) {
            status = existingStatus;
        } else {
            status = requiresManualReview ? "PENDING_REVIEW" : "ACTIVE";
        }
        String postCategory = aiResult.isApproved()
                ? (request.getCategory() != null && !request.getCategory().isBlank() ? request.getCategory() : post.getCategory())
                : aiResult.getCategory();

        List<String> imgList = new ArrayList<>();
        if (request.getImages() != null && !request.getImages().isEmpty()) {
            for (String img : request.getImages()) {
                if (img != null && !img.isBlank()) imgList.add(img.trim());
            }
        } else if (request.getImageUrl() != null && !request.getImageUrl().isBlank()) {
            imgList.add(request.getImageUrl().trim());
        }

        String imagesStr;
        if (!imgList.isEmpty()) {
            imagesStr = String.join(";;;", imgList);
        } else {
            imagesStr = post.getImages();
        }

        post.setTitle(clampString(title, 200));
        post.setContent(request.getContent());
        if (request.getLocationTag() != null) post.setLocationTag(clampString(request.getLocationTag(), 150));
        post.setImages(imagesStr);
        if (request.getVideoUrl() != null) post.setVideoUrl(clampString(request.getVideoUrl(), 500));
        if (request.getVisibility() != null && !request.getVisibility().isBlank()) post.setVisibility(clampString(request.getVisibility(), 20));
        if (request.getCommentLocked() != null) post.setCommentLocked(request.getCommentLocked());
        post.setCategory(clampString(postCategory, 100));
        post.setStatus(status);
        post.setAiSafetyScore(aiResult.getSafetyScore());
        post.setAiFlagReason(aiResult.getFlagReason() != null ? aiResult.getFlagReason() : aiResult.getAiAnalysis());
        post.setBadgeText(clampString(aiResult.getBadgeText(), 100));

        if (request.getPlaceId() != null) {
            if (request.getPlaceId() <= 0) {
                post.setPlace(null);
            } else {
                Place attachedPlace = placeRepository.findById(request.getPlaceId()).orElse(null);
                post.setPlace(attachedPlace);
            }
        }

        Post saved = postRepository.save(post);

        // Audit log
        activityLogService.recordLog(currentUser, "UPDATE_POST",
                "Chỉnh sửa bài viết ID #" + saved.getId() + ": '" + saved.getTitle() + "' (Trạng thái: " + status + ")", httpRequest);

        if (requiresManualReview) {
            try {
                notificationService.sendNotification(
                        post.getAuthor(),
                        null,
                        "SYSTEM",
                        "Bài viết '" + saved.getTitle() + "' sau khi chỉnh sửa đang chờ Quản trị viên phê duyệt.",
                        "/community?postId=" + saved.getId()
                );
            } catch (Exception e) {
                log.warn("Failed to send re-moderation notice: {}", e.getMessage());
            }
            try {
                notificationService.notifyAdmins("POST_MODERATION",
                        "Bài viết đã chỉnh sửa từ " + currentUser.getFullName() + ": '" + saved.getTitle() + "' (#" + saved.getId() + ") đang chờ duyệt.",
                        "/admin/reports");
            } catch (Exception e) {
                log.warn("Failed to notify admins about edited post {}: {}", saved.getId(), e.getMessage());
            }
        }

        return mapToDto(saved, currentUser);
    }

    @Transactional
    public PostDto updateVisibility(Long postId, String visibility, String currentUserEmail) {
        log.info("Updating visibility for post ID {} to '{}' by {}", postId, visibility, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại: " + postId));

        User currentUser = requireUser(currentUserEmail);
        boolean isAdmin = currentUser.getRoles() != null && currentUser.getRoles().stream().anyMatch(r -> r.getName().contains("ADMIN"));

        if (!post.getAuthor().getId().equals(currentUser.getId()) && !isAdmin) {
            throw new RuntimeException("Bạn không có quyền thay đổi chế độ bài viết này!");
        }

        post.setVisibility(visibility != null && !visibility.isBlank() ? visibility.toUpperCase() : "PUBLIC");
        Post saved = postRepository.save(post);
        return mapToDto(saved, currentUser);
    }

    @Transactional
    public void deletePost(Long postId, String currentUserEmail) {
        log.info("Deleting post ID {} by user {}", postId, currentUserEmail);

        Post post = postRepository.findById(postId)
                .orElseThrow(() -> new ResourceNotFoundException("Bài viết không tồn tại: " + postId));

        User currentUser = requireUser(currentUserEmail);
        boolean isAdmin = currentUser.getRoles() != null && currentUser.getRoles().stream().anyMatch(r -> r.getName().contains("ADMIN"));
        var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
        boolean hasDeletePermission = auth != null && auth.getAuthorities() != null && auth.getAuthorities().stream()
                .anyMatch(a -> "POSTS_DELETE".equals(a.getAuthority()));

        if (!post.getAuthor().getId().equals(currentUser.getId()) && !isAdmin && !hasDeletePermission) {
            throw new RuntimeException("Bạn không có quyền xóa bài viết này!");
        }

        // Unlink any shared posts that reference this post to prevent FK constraint failure
        postRepository.unlinkSharedPost(postId);

        postLikeRepository.deleteByPostId(postId);
        postBookmarkRepository.deleteByPostId(postId);
        postCommentRepository.deleteByPostId(postId);
        reportRepository.deleteByTargetTypeAndTargetId("POST", postId);
        postRepository.delete(post);
    }

    public PostDto mapToDto(Post p, User currentUser) {
        return mapToDtoInternal(p, currentUser, true);
    }

    private PostDto mapToDtoInternal(Post p, User currentUser, boolean includeShared) {
        if (p == null) return null;

        boolean liked = false;
        boolean bookmarked = false;
        if (currentUser != null) {
            liked = postLikeRepository.existsByUserIdAndPostId(currentUser.getId(), p.getId());
            bookmarked = postBookmarkRepository.existsByUserIdAndPostId(currentUser.getId(), p.getId());
        }

        Itinerary itin = p.getItinerary();
        List<String> images = new ArrayList<>();
        if (p.getImages() != null && !p.getImages().isBlank()) {
            for (String img : p.getImages().split(";;;")) {
                if (!img.isBlank()) images.add(sanitizeMediaUrl(img.trim()));
            }
        }
        String firstImage = images.isEmpty() ? null : images.get(0);

        String formattedDate = p.getCreatedAt() != null
                ? p.getCreatedAt().format(DateTimeFormatter.ofPattern("HH:mm - dd/MM/yyyy"))
                : "Vừa xong";

        boolean isOwner = currentUser != null && p.getAuthor() != null && currentUser.getId().equals(p.getAuthor().getId());

        PostDto sharedPostDto = null;
        if (includeShared && p.getSharedPost() != null && canViewPostContent(p.getSharedPost(), currentUser)) {
            sharedPostDto = mapToDtoInternal(p.getSharedPost(), currentUser, false);
        }

        String itinDuration = null;
        Integer itinPlacesCount = null;
        if (itin != null) {
            if (itin.getStartDate() != null && itin.getEndDate() != null) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(itin.getStartDate(), itin.getEndDate()) + 1;
                itinDuration = days + "N" + Math.max(1, days - 1) + "Đ";
            }
            if (itin.getId() != null) {
                try {
                    itinPlacesCount = itineraryDetailRepository.findByItineraryIdOrderByDayNumberAscVisitOrderAsc(itin.getId()).size();
                } catch (Exception e) {
                    log.warn("Could not fetch itinerary places count for itinerary {}: {}", itin.getId(), e.getMessage());
                }
            }
        }

        return PostDto.builder()
                .id(p.getId())
                .title(p.getTitle())
                .content(p.getContent())
                .locationTag(p.getLocationTag())
                .imageUrl(firstImage)
                .images(images)
                .videoUrl(sanitizeMediaUrl(p.getVideoUrl()))
                .visibility(p.getVisibility() != null ? p.getVisibility() : "PUBLIC")
                .formattedDate(formattedDate)
                .isOwner(isOwner)
                .likeCount(p.getLikeCount() != null ? p.getLikeCount() : 0)
                .commentCount(p.getCommentCount() != null ? p.getCommentCount() : 0)
                .commentLocked(p.isCommentLocked())
                .isLiked(liked)
                .isBookmarked(bookmarked)
                .category(p.getCategory())
                .status(p.getStatus())
                .aiSafetyScore(p.getAiSafetyScore())
                .aiFlagReason(p.getAiFlagReason())
                .badgeText(p.getBadgeText())
                .createdAt(com.wayfare.common.util.VietnamTimeUtils.toVietnamZonedDateTime(p.getCreatedAt()))
                .timeAgo(com.wayfare.common.util.VietnamTimeUtils.formatTimeAgo(p.getCreatedAt()))
                .formattedDate(com.wayfare.common.util.VietnamTimeUtils.format24hNoSeconds(p.getCreatedAt()))
                .authorId(p.getAuthor() != null ? p.getAuthor().getId() : null)
                .authorName(p.getAuthor() != null ? p.getAuthor().getFullName() : "Du khách Wayfare")
                .authorEmail(p.getAuthor() != null ? p.getAuthor().getEmail() : null)
                .authorHandle(p.getAuthor() != null ? p.getAuthor().getHandle() : "@wayfarer")
                .authorAvatar(sanitizeMediaUrl(p.getAuthor() != null ? p.getAuthor().getAvatarUrl() : null))
                .authorRole(p.getAuthor() != null && p.getAuthor().getRoles() != null && p.getAuthor().getRoles().stream().anyMatch(r -> r.getName().contains("ADMIN")) ? "Quản trị viên" : "Phượt thủ tự do")
                .authorTier(resolveAuthorTier(p.getAuthor()))
                // Attached Itinerary
                .itineraryId(itin != null ? itin.getId() : null)
                .itineraryTitle(itin != null ? itin.getTitle() : null)
                .itineraryDestination(itin != null ? itin.getDestination() : null)
                .itineraryDuration(itinDuration)
                .itineraryBudget(itin != null && itin.getBudgetTotal() != null ? itin.getBudgetTotal().longValue() : null)
                .itineraryPlacesCount(itinPlacesCount)
                .itineraryIsAi(itin != null ? itin.getIsAiGenerated() : false)
                .itineraryCoverImageUrl(itin != null ? sanitizeMediaUrl(itin.getCoverImageUrl()) : null)
                // Attached Place Check-in
                .placeId(p.getPlace() != null ? p.getPlace().getId() : null)
                .placeName(p.getPlace() != null ? p.getPlace().getName() : null)
                .placeAddress(p.getPlace() != null ? p.getPlace().getAddress() : null)
                .placeCity(p.getPlace() != null ? p.getPlace().getCity() : null)
                .placeCoverImageUrl(p.getPlace() != null ? sanitizeMediaUrl(p.getPlace().getCoverImageUrl()) : null)
                .placeAverageRating(p.getPlace() != null && p.getPlace().getAverageRating() != null ? p.getPlace().getAverageRating().doubleValue() : null)
                .placeReviewCount(p.getPlace() != null ? p.getPlace().getReviewCount() : null)
                .placeCategoryName(p.getPlace() != null ? p.getPlace().getCategoryName() : null)
                .placeTicketPrice(p.getPlace() != null ? p.getPlace().getTicketPrice() : null)
                .placeOpenHours(p.getPlace() != null ? p.getPlace().getOpenHours() : null)
                // Shared post
                .sharedPostId(p.getSharedPost() != null ? p.getSharedPost().getId() : null)
                .sharedPost(sharedPostDto)
                .taggedUserIds(parseTaggedUserIds(p.getTaggedUserIds()))
                .taggedUsers(resolveTaggedUsers(p.getTaggedUserIds()))
                .build();
    }

    private List<Map<String, Object>> resolveTaggedUsers(String rawIds) {
        List<Long> ids = parseTaggedUserIds(rawIds);
        if (ids.isEmpty()) return List.of();
        List<Map<String, Object>> users = new ArrayList<>();
        for (Long id : ids) {
            userRepository.findById(id).ifPresent(u -> {
                Map<String, Object> m = new LinkedHashMap<>();
                m.put("id", u.getId());
                m.put("fullName", u.getFullName());
                m.put("handle", u.getHandle());
                m.put("avatar", sanitizeMediaUrl(u.getAvatarUrl()));
                users.add(m);
            });
        }
        return users;
    }

    public String sanitizeMediaUrl(String url) {
        if (url == null || url.isBlank()) return url;

        String baseUrl = null;
        try {
            org.springframework.web.context.request.RequestAttributes attrs = org.springframework.web.context.request.RequestContextHolder.getRequestAttributes();
            if (attrs instanceof org.springframework.web.context.request.ServletRequestAttributes) {
                HttpServletRequest req = ((org.springframework.web.context.request.ServletRequestAttributes) attrs).getRequest();
                String proto = req.getHeader("X-Forwarded-Proto");
                String host = req.getHeader("X-Forwarded-Host");
                if (host == null || host.isBlank()) {
                    host = req.getHeader("Host");
                }
                if (host != null && !host.isBlank() && !host.contains("localhost")) {
                    String scheme = (proto != null && !proto.isBlank()) ? proto : req.getScheme();
                    baseUrl = scheme + "://" + host;
                }
            }
        } catch (Exception ignored) {}

        if (baseUrl == null) {
            String railwayDomain = System.getenv("RAILWAY_PUBLIC_DOMAIN");
            if (railwayDomain == null || railwayDomain.isBlank()) {
                railwayDomain = System.getenv("RAILWAY_STATIC_URL");
            }
            if (railwayDomain != null && !railwayDomain.isBlank()) {
                baseUrl = railwayDomain.startsWith("http") ? railwayDomain : "https://" + railwayDomain;
            }
        }

        if (baseUrl != null && !baseUrl.contains("localhost")) {
            if (url.startsWith("http://localhost:8081")) {
                return url.replace("http://localhost:8081", baseUrl);
            }
            if (url.startsWith("http://localhost:")) {
                return url.replaceFirst("^http://localhost:\\d+", baseUrl);
            }
        }
        return url;
    }

    private CommentDto mapCommentToDto(PostComment c) {
        return CommentDto.builder()
                .id(c.getId())
                .postId(c.getPost().getId())
                .authorId(c.getAuthor().getId())
                .authorName(c.getAuthor().getFullName())
                .authorHandle(c.getAuthor().getHandle())
                .authorAvatar(sanitizeMediaUrl(c.getAuthor() != null ? c.getAuthor().getAvatarUrl() : null))
                .content(c.getContent())
                .parentId(c.getParent() != null ? c.getParent().getId() : null)
                .replyToUserId(c.getReplyToUser() != null ? c.getReplyToUser().getId() : null)
                .replyToUserName(c.getReplyToUser() != null ? c.getReplyToUser().getFullName() : null)
                .replyToUserHandle(c.getReplyToUser() != null ? c.getReplyToUser().getHandle() : null)
                .replies(new ArrayList<>())
                .createdAt(com.wayfare.common.util.VietnamTimeUtils.toVietnamZonedDateTime(c.getCreatedAt()))
                .timeAgo(com.wayfare.common.util.VietnamTimeUtils.formatTimeAgo(c.getCreatedAt()))
                .build();
    }

    private String formatTimeAgo(LocalDateTime dateTime) {
        return com.wayfare.common.util.VietnamTimeUtils.formatTimeAgo(dateTime);
    }

    /**
     * Check if post or comment content contains tags (@) of users followed by the author,
     * and dispatch real-time notifications to those tagged followed users.
     */
    private void checkAndNotifyTaggedFollowedUsers(String content, User author, Post post, String type) {
        if (content == null || !content.contains("@") || author == null || post == null) {
            return;
        }
        try {
            java.util.List<com.wayfare.entity.UserFollow> follows = userFollowRepository.findByFollowerId(author.getId());
            for (com.wayfare.entity.UserFollow uf : follows) {
                User followed = uf.getFollowing();
                if (followed == null || followed.getId().equals(author.getId())) continue;

                boolean taggedByName = followed.getFullName() != null && content.contains("@" + followed.getFullName());
                boolean taggedByHandle = followed.getHandle() != null && content.contains(followed.getHandle());

                if (taggedByName || taggedByHandle) {
                    log.info("Sending mention notification to followed user {} (id={}) tagged by {}", followed.getEmail(), followed.getId(), author.getEmail());
                    String msg = "POST".equalsIgnoreCase(type)
                            ? author.getFullName() + " đã gắn thẻ bạn trong một bài viết mới: '" + post.getTitle() + "'"
                            : author.getFullName() + " đã nhắc đến bạn trong một bình luận bài viết '" + post.getTitle() + "'";
                    notificationService.sendNotification(
                            followed,
                            author,
                            "TAG",
                            msg,
                            "/community?postId=" + post.getId()
                    );
                }
            }
        } catch (Exception e) {
            log.warn("Failed to send mention notification for post {}: {}", post.getId(), e.getMessage());
        }
    }

    @Transactional(readOnly = true)
    public List<Map<String, Object>> getTopLocations(int limit) {
        log.info("Aggregating all-time system-wide top post locations, limit={}", limit);
        List<Object[]> rows = postRepository.findTopLocationsAllTime(org.springframework.data.domain.PageRequest.of(0, limit));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object[] row : rows) {
            String location = row[0] != null ? String.valueOf(row[0]).trim() : "";
            if (location.isEmpty()) continue;
            long count = row[1] instanceof Number ? ((Number) row[1]).longValue() : 0L;
            String rawImages = row[2] != null ? String.valueOf(row[2]) : "";
            String firstImage = null;
            if (!rawImages.isBlank()) {
                for (String part : rawImages.split(";;;")) {
                    if (part == null || part.trim().isEmpty()) continue;
                    String cleaned = sanitizeMediaUrl(part.trim());
                    if (cleaned == null || cleaned.isBlank()) continue;
                    String lower = cleaned.toLowerCase();
                    boolean isVideo = lower.contains("/video/upload/")
                            || lower.matches(".*\\.(mp4|webm|mov|mkv)(\\?.*)?$");
                    if (isVideo) {
                        // Convert Cloudinary video URL to a valid JPG poster thumbnail if possible
                        if (lower.contains("res.cloudinary.com") && lower.contains("/video/upload/")) {
                            String poster = cleaned.replaceFirst("\\.(mp4|webm|mov|mkv)(\\?.*)?$", ".jpg");
                            if (!poster.equals(cleaned)) {
                                firstImage = poster;
                                break;
                            }
                        }
                        continue;
                    }
                    firstImage = cleaned;
                    break;
                }
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", location);
            item.put("location", location);
            item.put("count", count);
            item.put("image", firstImage);
            result.add(item);
        }
        return result;
    }

    public List<Map<String, Object>> getTopCreators(int limit) {
        log.info("Aggregating system-wide top community creators, limit={}", limit);
        List<Object[]> rows = postRepository.findTopCreatorsAllTime(org.springframework.data.domain.PageRequest.of(0, limit));
        List<Map<String, Object>> result = new ArrayList<>();
        for (Object[] row : rows) {
            Long authorId = row[0] instanceof Number ? ((Number) row[0]).longValue() : null;
            if (authorId == null) continue;
            String fullName = row[1] != null ? String.valueOf(row[1]).trim() : "Du khách Wayfare";
            String handle = row[2] != null ? String.valueOf(row[2]).trim() : "";
            String avatar = sanitizeMediaUrl(row[3] != null ? String.valueOf(row[3]).trim() : null);
            long count = row[4] instanceof Number ? ((Number) row[4]).longValue() : 0L;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", authorId);
            item.put("fullName", fullName.isEmpty() ? "Du khách Wayfare" : fullName);
            item.put("handle", handle);
            item.put("avatar", avatar);
            item.put("count", count);
            result.add(item);
        }
        return result;
    }
}


