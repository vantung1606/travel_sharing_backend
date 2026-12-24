package com.wayfare.modules.telegram.scheduler;

import com.wayfare.modules.telegram.service.TelegramNotificationService;
import com.wayfare.repository.ItineraryRepository;
import com.wayfare.repository.PlaceRepository;
import com.wayfare.repository.PostRepository;
import com.wayfare.repository.ReportRepository;
import com.wayfare.repository.UserRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.ZoneId;

@Component
@RequiredArgsConstructor
@Slf4j
public class TelegramDailyReportScheduler {

    private static final DateTimeFormatter DATE_FMT = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final TelegramNotificationService telegramService;
    private final UserRepository userRepository;
    private final PlaceRepository placeRepository;
    private final PostRepository postRepository;
    private final ItineraryRepository itineraryRepository;
    private final ReportRepository reportRepository;

    @Scheduled(cron = "0 0 8 * * *", zone = "Asia/Ho_Chi_Minh")
    public void sendDailySummary() {
        if (!telegramService.isConfigured()) {
            return;
        }
        try {
            long users = userRepository.count();
            long activePlaces = placeRepository.countByStatus("ACTIVE");
            long pendingPlaces = placeRepository.countByStatus("PENDING_APPROVAL");
            long posts = postRepository.countByVisibilityAndStatus("PUBLIC", "ACTIVE");
            long pendingPosts = postRepository.countByStatus("PENDING_APPROVAL");
            long itineraries = itineraryRepository.countPublic();
            long pendingReports = reportRepository.countByStatus("PENDING");

            String today = LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).format(DATE_FMT);
            String text = "☀️ <b>BÁO CÁO SÁNG WAYFARE (" + today + ")</b>\n"
                    + "• <b>Người dùng:</b> " + users + "\n"
                    + "• <b>Địa điểm đang hoạt động:</b> " + activePlaces + "\n"
                    + "• <b>Địa điểm chờ duyệt:</b> " + pendingPlaces + "\n"
                    + "• <b>Bài viết công khai:</b> " + posts + "\n"
                    + "• <b>Bài viết chờ kiểm duyệt:</b> " + pendingPosts + "\n"
                    + "• <b>Lịch trình công khai:</b> " + itineraries + "\n"
                    + "• <b>Báo cáo chờ xử lý:</b> " + pendingReports + "\n\n"
                    + "Gõ /pending, /reports hoặc /posts_pending để xử lý nhanh.";

            telegramService.sendToAllAdmins(text, null);
            log.info("Sent daily Telegram morning summary for {}", today);
        } catch (Exception e) {
            log.error("Failed to send daily Telegram summary: {}", e.getMessage(), e);
        }
    }
}

