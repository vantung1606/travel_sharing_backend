package com.wayfare.modules.community.service;

import com.wayfare.entity.Post;
import com.wayfare.entity.PostComment;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.community.dto.CreateCommentRequest;
import com.wayfare.modules.community.dto.CreatePostRequest;
import com.wayfare.modules.community.dto.ReportPostRequest;
import com.wayfare.modules.community.dto.UpdatePostRequest;
import com.wayfare.modules.itinerary.dto.ItineraryDto;
import com.wayfare.modules.itinerary.service.ItineraryService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.*;
import com.wayfare.common.dto.PagedResponse;
import com.wayfare.modules.community.dto.PostDto;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.data.domain.PageImpl;
import org.springframework.data.domain.Pageable;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class PostCommunityRegressionTest {
    @Mock PostRepository postRepository;
    @Mock PostLikeRepository postLikeRepository;
    @Mock PostCommentRepository postCommentRepository;
    @Mock UserRepository userRepository;
    @Mock ItineraryRepository itineraryRepository;
    @Mock ItineraryDetailRepository itineraryDetailRepository;
    @Mock PlaceRepository placeRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @Mock AiContentModerationService aiContentModerationService;
    @Mock ReportRepository reportRepository;
    @Mock PostBookmarkRepository postBookmarkRepository;
    @Mock UserFollowRepository userFollowRepository;
    @Mock ItineraryService itineraryService;
    @Mock com.wayfare.modules.user.service.UserTierSyncService userTierSyncService;

    @InjectMocks PostService postService;

    private User user(long id) {
        return User.builder().id(id).email("user" + id + "@example.invalid").fullName("User " + id).roles(Set.of()).build();
    }

    private Post post(long id, User author, String visibility) {
        return Post.builder().id(id).author(author).title("Post " + id).content("Content " + id)
                .visibility(visibility).status("ACTIVE").createdAt(LocalDateTime.now()).build();
    }

    @Test
    void replyParentMustBelongToSamePost() {
        User author = user(1);
        Post post2 = post(2, author, "PUBLIC");
        PostComment parentOnPost1 = PostComment.builder()
                .id(11L)
                .post(post(1, author, "PUBLIC"))
                .author(author)
                .content("c1")
                .build();
        when(postRepository.findById(2L)).thenReturn(Optional.of(post2));
        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        when(postCommentRepository.findById(11L)).thenReturn(Optional.of(parentOnPost1));

        CreateCommentRequest request = CreateCommentRequest.builder().content("reply").parentId(11L).build();
        assertThrows(IllegalArgumentException.class, () -> postService.addComment(2L, request, author.getEmail()));
        verify(postCommentRepository, never()).save(any());
    }

    @Test
    void updateDoesNotUnhideModeratorHiddenPost() {
        User author = user(1);
        Post hidden = post(5, author, "PUBLIC");
        hidden.setStatus("HIDDEN");
        when(postRepository.findById(5L)).thenReturn(Optional.of(hidden));
        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        when(aiContentModerationService.moderate(any(), any(), any(), any(), anyBoolean())).thenReturn(
                AiContentModerationService.ModerationResult.builder()
                        .isApproved(true).safetyScore(99).flagReason("ok").aiAnalysis("ok")
                        .flaggedViolations(List.of()).category("Chia sẻ").badgeText("ok").build());
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        UpdatePostRequest req = UpdatePostRequest.builder().content("clean rewrite").title("t").build();
        var dto = postService.updatePost(5L, req, author.getEmail(), null);
        assertEquals("HIDDEN", dto.getStatus());
        assertEquals("HIDDEN", hidden.getStatus());
    }

    @Test
    void reportPostKeepsActiveAndBlocksSelfAndDuplicate() {
        User author = user(1);
        User reporter = user(2);
        Post target = post(8, author, "PUBLIC");
        when(postRepository.findById(8L)).thenReturn(Optional.of(target));
        when(userRepository.findByEmail(reporter.getEmail())).thenReturn(Optional.of(reporter));
        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(2L, "POST", 8L, "PENDING")).thenReturn(false);
        when(reportRepository.save(any())).thenAnswer(inv -> inv.getArgument(0));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        var result = postService.reportPost(8L, ReportPostRequest.builder().reason("spam").category("Spam").build(), reporter.getEmail());
        assertEquals(true, result.get("success"));
        assertEquals("ACTIVE", target.getStatus());

        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        assertThrows(IllegalArgumentException.class, () ->
                postService.reportPost(8L, ReportPostRequest.builder().reason("self").build(), author.getEmail()));

        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(2L, "POST", 8L, "PENDING")).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () ->
                postService.reportPost(8L, ReportPostRequest.builder().reason("again").build(), reporter.getEmail()));
    }

    @Test
    void createPostPersistsTaggedUserIdsAndNotifies() {
        User author = user(1);
        User tagged = user(9);
        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        when(userRepository.findById(9L)).thenReturn(Optional.of(tagged));
        when(aiContentModerationService.moderate(any(), any(), any(), any(), anyBoolean(), anyBoolean())).thenReturn(
                AiContentModerationService.ModerationResult.builder()
                        .isApproved(true).safetyScore(99).flagReason("ok").aiAnalysis("ok")
                        .flaggedViolations(List.of()).category("Chia sẻ").badgeText("ok").build());
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> {
            Post p = inv.getArgument(0);
            p.setId(44L);
            return p;
        });
        when(postLikeRepository.existsByUserIdAndPostId(any(), any())).thenReturn(false);
        when(postBookmarkRepository.existsByUserIdAndPostId(any(), any())).thenReturn(false);

        CreatePostRequest request = CreatePostRequest.builder()
                .content("hello")
                .title("t")
                .taggedUserIds(List.of(9L))
                .build();
        PostDto dto = postService.createPost(request, author.getEmail(), null);
        assertEquals(List.of(9L), dto.getTaggedUserIds());
        verify(notificationService).sendNotification(eq(tagged), eq(author), eq("TAG"), anyString(), anyString());
    }

    @Test
    void commercialPostIsSavedPendingReviewWithAuthorAndAdminNotifications() {
        User author = user(1);
        String title = "Chính chủ bán đất";
        String content = "Lô đất 100 m², giá 2 tỷ, liên hệ xem đất.";
        var moderation = new AiContentModerationService(null).moderate(title, content, null, null);
        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        when(aiContentModerationService.moderate(any(), any(), any(), any(), anyBoolean(), anyBoolean()))
                .thenReturn(moderation);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> {
            Post saved = inv.getArgument(0);
            saved.setId(44L);
            return saved;
        });

        PostDto dto = postService.createPost(CreatePostRequest.builder().title(title).content(content).build(),
                author.getEmail(), null);

        assertEquals("PENDING_REVIEW", dto.getStatus());
        assertEquals(45, dto.getAiSafetyScore());
        assertEquals(moderation.getFlagReason(), dto.getAiFlagReason());
        verify(reportRepository).save(any(com.wayfare.entity.Report.class));
        verify(notificationService).sendNotification(eq(author), isNull(), eq("SYSTEM"), anyString(), anyString());
        verify(notificationService).notifyAdmins(eq("POST_MODERATION"), anyString(), eq("/admin/reports"));
    }

    @Test
    void editingActivePostIntoCommercialAdMovesItToPendingReview() {
        User author = user(1);
        Post active = post(5, author, "PUBLIC");
        String title = "Chính chủ bán đất";
        String content = "Lô đất 100 m², giá thương lượng.";
        var moderation = new AiContentModerationService(null).moderate(title, content, null, null);
        when(postRepository.findById(5L)).thenReturn(Optional.of(active));
        when(userRepository.findByEmail(author.getEmail())).thenReturn(Optional.of(author));
        when(aiContentModerationService.moderate(any(), any(), any(), any(), anyBoolean())).thenReturn(moderation);
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        PostDto dto = postService.updatePost(5L, UpdatePostRequest.builder().title(title).content(content).build(),
                author.getEmail(), null);

        assertEquals("PENDING_REVIEW", dto.getStatus());
        assertEquals(45, dto.getAiSafetyScore());
        verify(notificationService).notifyAdmins(eq("POST_MODERATION"), anyString(), eq("/admin/reports"));
    }

    @Test
    void cloneFromPostDelegatesToItineraryService() {
        User author = user(1);
        User cloner = user(2);
        Post p = post(3, author, "PUBLIC");
        com.wayfare.entity.Itinerary itin = com.wayfare.entity.Itinerary.builder().id(77L).title("trip").destination("HN").creator(author).build();
        p.setItinerary(itin);
        when(postRepository.findById(3L)).thenReturn(Optional.of(p));
        when(userRepository.findByEmail(cloner.getEmail())).thenReturn(Optional.of(cloner));
        when(itineraryService.cloneItineraryContent(itin, cloner))
                .thenReturn(ItineraryDto.builder().id(88L).title("[Sao chép] trip").build());

        ItineraryDto cloned = postService.cloneItineraryFromPost(3L, cloner.getEmail());
        assertEquals(88L, cloned.getId());
        verify(itineraryService).cloneItineraryContent(itin, cloner);
        verify(itineraryRepository, never()).save(any());
    }

    @Test
    void pagedFeedUsesRepositoryVisibilityFilter() {
        User author = user(1);
        Post publicPost = post(1, author, "PUBLIC");
        when(postRepository.findVisibleCommunityFeed(isNull(), isNull(), isNull(), isNull(), any(Pageable.class)))
                .thenReturn(new PageImpl<>(List.of(publicPost), org.springframework.data.domain.PageRequest.of(0, 10), 1));

        PagedResponse<PostDto> page = postService.getCommunityPostsPaged(null, null, null, 0, 10);
        assertEquals(1, page.getTotalElements());
        assertEquals(1, page.getItems().size());
        verify(postRepository).findVisibleCommunityFeed(isNull(), isNull(), isNull(), isNull(), any(Pageable.class));
        verify(postRepository, never()).findByStatusOrderByCreatedAtDesc("ACTIVE");
    }
}
