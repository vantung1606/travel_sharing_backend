package com.wayfare.modules.admin.service;

import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.*;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminReportQueueTest {
    @Mock PostRepository postRepository;
    @Mock ReportRepository reportRepository;
    @Mock PostLikeRepository postLikeRepository;
    @Mock PostBookmarkRepository postBookmarkRepository;
    @Mock PostCommentRepository postCommentRepository;
    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;

    @InjectMocks AdminReportService adminReportService;

    @AfterEach
    void clearSecurityContext() {
        SecurityContextHolder.clearContext();
    }

    private Post pendingUserPost() {
        User author = User.builder()
                .id(5L)
                .email("author@example.invalid")
                .fullName("Post Author")
                .roles(Set.of())
                .build();
        return Post.builder()
                .id(12L)
                .author(author)
                .title("Pending share")
                .content("Content")
                .visibility("FRIENDS")
                .status("PENDING_REVIEW")
                .flagSource("USER")
                .createdAt(LocalDateTime.now())
                .build();
    }

    @Test
    void reportsViewerDoesNotSeeUnreportedFriendsPendingPost() {
        Post post = pendingUserPost();
        when(postRepository.findAll()).thenReturn(List.of(post));
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "reviewer@example.invalid", "n/a", List.of(new SimpleGrantedAuthority("REPORTS_VIEW"))));

        var results = adminReportService.getReportedPosts(null);

        assertEquals(0, results.size());
        assertEquals("PENDING_REVIEW", post.getStatus());
        verify(postRepository, never()).save(any(Post.class));
    }

    @Test
    void postApprovalViewerSeesPendingPostWithoutReadMutatingItsStatus() {
        Post post = pendingUserPost();
        when(postRepository.findAll()).thenReturn(List.of(post));
        when(reportRepository.findByTargetTypeAndTargetId("POST", 12L)).thenReturn(List.of());
        SecurityContextHolder.getContext().setAuthentication(new UsernamePasswordAuthenticationToken(
                "reviewer@example.invalid", "n/a", List.of(new SimpleGrantedAuthority("POSTS_APPROVE"))));

        var results = adminReportService.getReportedPosts(null);

        assertEquals(1, results.size());
        assertEquals("PENDING_REVIEW", post.getStatus());
        verify(postRepository, never()).save(any(Post.class));
    }
}
