package com.wayfare.modules.report.service;

import com.wayfare.entity.Post;
import com.wayfare.entity.Report;
import com.wayfare.entity.User;
import com.wayfare.modules.admin.service.ActivityLogService;
import com.wayfare.modules.notification.service.NotificationService;
import com.wayfare.modules.place.service.ReviewService;
import com.wayfare.modules.report.dto.CreateReportRequest;
import com.wayfare.repository.*;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.util.Optional;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class ReportServiceRegressionTest {
    @Mock ReportRepository reportRepository;
    @Mock UserRepository userRepository;
    @Mock PostRepository postRepository;
    @Mock PlaceRepository placeRepository;
    @Mock ReviewRepository reviewRepository;
    @Mock ReviewService reviewService;
    @Mock NotificationService notificationService;
    @Mock ActivityLogService activityLogService;
    @InjectMocks ReportService reportService;

    @Test
    void submitReportDoesNotChangePublicationStatus() {
        User reporter = User.builder().id(2L).email("r@example.invalid").fullName("R").roles(Set.of()).build();
        User author = User.builder().id(1L).email("a@example.invalid").fullName("A").roles(Set.of()).build();
        Post post = Post.builder().id(9L).author(author).title("t").content("c").status("ACTIVE").reportsCount(0).build();
        when(userRepository.findByEmail(reporter.getEmail())).thenReturn(Optional.of(reporter));
        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(2L, "POST", 9L, "PENDING")).thenReturn(false);
        when(postRepository.findById(9L)).thenReturn(Optional.of(post));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));

        reportService.submitReport(CreateReportRequest.builder()
                .targetType("POST").targetId(9L).category("Spam").reason("spam").build(), reporter.getEmail());
        assertEquals("ACTIVE", post.getStatus());
        assertEquals(1, post.getReportsCount());
    }

    @Test
    void dismissDoesNotRestoreHiddenPostEvenIfPendingReportStatus() {
        User admin = User.builder().id(99L).email("admin@example.invalid").fullName("Admin").build();
        Report report = Report.builder().id(4L).targetType("POST").targetId(9L).status("PENDING").reason("x").category("c").build();
        Post hidden = Post.builder().id(9L).status("HIDDEN").title("t").content("c").build();
        when(reportRepository.findById(4L)).thenReturn(Optional.of(report));
        when(userRepository.findByEmail(admin.getEmail())).thenReturn(Optional.of(admin));
        when(postRepository.findById(9L)).thenReturn(Optional.of(hidden));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> inv.getArgument(0));

        reportService.resolveReport(4L, "DISMISS", "no", admin.getEmail());
        assertEquals("HIDDEN", hidden.getStatus());
        assertEquals("DISMISSED", report.getStatus());
    }

    @Test
    void reReportAfterDismissThenDismissAgainSucceeds() {
        User reporter = User.builder().id(2L).email("r@example.invalid").fullName("R").roles(Set.of()).build();
        User author = User.builder().id(1L).email("a@example.invalid").fullName("A").roles(Set.of()).build();
        User admin = User.builder().id(99L).email("admin@example.invalid").fullName("Admin").build();
        Post post = Post.builder().id(9L).author(author).title("t").content("c").status("ACTIVE").reportsCount(0).build();
        when(userRepository.findByEmail(reporter.getEmail())).thenReturn(Optional.of(reporter));
        when(userRepository.findByEmail(admin.getEmail())).thenReturn(Optional.of(admin));
        when(postRepository.findById(9L)).thenReturn(Optional.of(post));
        when(postRepository.save(any(Post.class))).thenAnswer(inv -> inv.getArgument(0));
        when(reportRepository.save(any(Report.class))).thenAnswer(inv -> {
            Report r = inv.getArgument(0);
            if (r.getId() == null) {
                r.setId(r.getStatus() != null && r.getStatus().equals("PENDING") ? 11L : r.getId());
                if (r.getId() == null) r.setId(11L);
            }
            return r;
        });
        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(2L, "POST", 9L, "PENDING"))
                .thenReturn(false, false);
        when(reportRepository.countByTargetTypeAndTargetIdAndStatus("POST", 9L, "PENDING")).thenReturn(0L);

        reportService.submitReport(CreateReportRequest.builder()
                .targetType("POST").targetId(9L).category("Spam").reason("first").build(), reporter.getEmail());
        Report first = Report.builder().id(11L).targetType("POST").targetId(9L).status("PENDING").reason("first").category("Spam").reporter(reporter).build();
        when(reportRepository.findById(11L)).thenReturn(Optional.of(first));
        reportService.resolveReport(11L, "DISMISS", "ok", admin.getEmail());
        assertEquals("DISMISSED", first.getStatus());
        assertEquals("ACTIVE", post.getStatus());

        reportService.submitReport(CreateReportRequest.builder()
                .targetType("POST").targetId(9L).category("Spam").reason("second").build(), reporter.getEmail());
        Report second = Report.builder().id(12L).targetType("POST").targetId(9L).status("PENDING").reason("second").category("Spam").reporter(reporter).build();
        when(reportRepository.findById(12L)).thenReturn(Optional.of(second));
        reportService.resolveReport(12L, "DISMISS", "ok again", admin.getEmail());
        assertEquals("DISMISSED", second.getStatus());
        assertEquals("ACTIVE", post.getStatus());
    }

    @Test
    void duplicatePendingReportIsRejected() {
        User reporter = User.builder().id(2L).email("r@example.invalid").fullName("R").build();
        when(userRepository.findByEmail(reporter.getEmail())).thenReturn(Optional.of(reporter));
        when(reportRepository.existsByReporterIdAndTargetTypeAndTargetIdAndStatus(2L, "POST", 9L, "PENDING")).thenReturn(true);
        assertThrows(IllegalArgumentException.class, () -> reportService.submitReport(
                CreateReportRequest.builder().targetType("POST").targetId(9L).category("Spam").reason("spam").build(),
                reporter.getEmail()));
    }
}
