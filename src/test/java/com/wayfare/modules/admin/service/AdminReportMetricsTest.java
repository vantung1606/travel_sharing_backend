package com.wayfare.modules.admin.service;

import com.wayfare.entity.Post;
import com.wayfare.entity.User;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminReportMetricsTest {
    @Mock PostRepository postRepository;
    @Mock ReportRepository reportRepository;
    @Mock PostLikeRepository postLikeRepository;
    @Mock PostBookmarkRepository postBookmarkRepository;
    @Mock PostCommentRepository postCommentRepository;
    @Mock UserRepository userRepository;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @InjectMocks AdminReportService adminReportService;

    @Test
    void zeroPostsTodayStaysZeroAndGrowthUsesActualCounts() {
        when(postRepository.countByCreatedAtAfter(any(LocalDateTime.class))).thenReturn(0L, 4L);
        when(postRepository.findAll()).thenReturn(List.of());
        when(postRepository.countByStatus("HIDDEN")).thenReturn(0L);
        when(postRepository.countByStatus("REMOVED")).thenReturn(0L);
        when(postRepository.count()).thenReturn(10L);
        when(postRepository.searchPosts(null, "ACTIVE")).thenReturn(List.of());

        var metrics = adminReportService.getMetrics();

        assertEquals(0L, metrics.getTotalPostsToday());
        assertEquals(-100, metrics.getGrowthPercent());
    }

    @Test
    void dismissReportsDoesNotRestoreHiddenPost() {
        Post hidden = Post.builder()
                .id(3L)
                .title("hidden")
                .content("c")
                .status("HIDDEN")
                .author(User.builder().id(1L).email("a@example.invalid").fullName("A").roles(Set.of()).build())
                .build();
        when(postRepository.findById(3L)).thenReturn(Optional.of(hidden));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));
        when(reportRepository.findByTargetTypeAndTargetId("POST", 3L)).thenReturn(List.of());

        var dto = adminReportService.dismissReport(3L);
        assertEquals("HIDDEN", dto.getStatus());
        assertEquals("HIDDEN", hidden.getStatus());
    }
}
