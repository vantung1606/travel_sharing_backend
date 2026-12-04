package com.wayfare.modules.admin.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.wayfare.common.service.FileUploadService;
import com.wayfare.entity.AuditLog;
import com.wayfare.entity.AuditLogArchive;
import com.wayfare.repository.AuditLogArchiveRepository;
import com.wayfare.repository.AuditLogRepository;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPOutputStream;

@Service
@RequiredArgsConstructor
@Slf4j
public class AuditLogArchiveService {

    private final AuditLogRepository auditLogRepository;
    private final AuditLogArchiveRepository auditLogArchiveRepository;
    private final FileUploadService fileUploadService;

    @Value("${wayfare.audit.retention-days:30}")
    private int retentionDays;

    private final ObjectMapper objectMapper = new ObjectMapper()
            .registerModule(new JavaTimeModule())
            .disable(SerializationFeature.WRITE_DATES_AS_TIMESTAMPS);

    /**
     * Tự động chạy mỗi ngày lúc 02:15 (giờ Việt Nam):
     * Đẩy toàn bộ audit log quá 30 ngày lên Cloudinary (.jsonl.gz) rồi xóa khỏi CSDL.
     */
    @Scheduled(cron = "0 15 2 * * *", zone = "Asia/Ho_Chi_Minh")
    public void scheduledArchiveExpiredLogs() {
        log.info("[AuditArchive] Running scheduled 30-day audit log archive job...");
        try {
            AuditLogArchive archive = archiveExpiredLogs("SYSTEM_SCHEDULER");
            if (archive != null) {
                log.info("[AuditArchive] Scheduled job archived {} logs to {}", archive.getRecordCount(), archive.getCloudUrl());
            } else {
                log.info("[AuditArchive] Scheduled job found no logs older than {} days.", retentionDays);
            }
        } catch (Exception e) {
            log.error("[AuditArchive] Scheduled job failed (database rows preserved): {}", e.getMessage(), e);
        }
    }

    @Transactional
    public AuditLogArchive archiveExpiredLogs(String triggeredBy) {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);
        List<AuditLog> expired = auditLogRepository.findByCreatedAtBeforeOrderByCreatedAtAsc(cutoff);
        if (expired.isEmpty()) {
            log.info("[AuditArchive] No audit logs older than {} days (cutoff={}).", retentionDays, cutoff);
            return null;
        }

        if (!fileUploadService.isCloudinaryActive()) {
            throw new IllegalStateException("Cloudinary chưa được cấu hình, không thể đẩy log lên đám mây.");
        }

        byte[] gzBytes = compressLogsToJsonlGz(expired);
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"));
        String fileName = "wayfare-audit-archive-" + stamp + ".jsonl.gz";

        Map<String, String> uploaded = fileUploadService.uploadRawBytes(gzBytes, fileName, "wayfare/audit-archives");

        AuditLogArchive archive = AuditLogArchive.builder()
                .fileName(fileName)
                .cloudUrl(uploaded.get("secureUrl"))
                .cloudinaryPublicId(uploaded.get("publicId"))
                .recordCount((long) expired.size())
                .fileSizeBytes((long) gzBytes.length)
                .fromDate(expired.get(0).getCreatedAt())
                .toDate(expired.get(expired.size() - 1).getCreatedAt())
                .triggeredBy(triggeredBy != null ? triggeredBy : "ADMIN")
                .build();

        AuditLogArchive saved = auditLogArchiveRepository.save(archive);

        // Xóa theo batch đúng các bản ghi đã nén và đẩy lên Cloud thành công
        int batchSize = 500;
        for (int i = 0; i < expired.size(); i += batchSize) {
            int end = Math.min(i + batchSize, expired.size());
            auditLogRepository.deleteAllInBatch(expired.subList(i, end));
        }

        log.info("[AuditArchive] Archived and purged {} audit logs older than {} days -> {}",
                expired.size(), retentionDays, saved.getCloudUrl());
        return saved;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> getArchiveSummary() {
        LocalDateTime cutoff = LocalDateTime.now().minusDays(retentionDays);
        long pendingCount = auditLogRepository.countByCreatedAtBefore(cutoff);
        List<AuditLogArchive> archives = auditLogArchiveRepository.findAllByOrderByArchivedAtDesc();

        Map<String, Object> result = new HashMap<>();
        result.put("retentionDays", retentionDays);
        result.put("pendingArchiveCount", pendingCount);
        result.put("cloudinaryActive", fileUploadService.isCloudinaryActive());
        result.put("archives", archives);
        return result;
    }

    private byte[] compressLogsToJsonlGz(List<AuditLog> logs) {
        try (ByteArrayOutputStream baos = new ByteArrayOutputStream();
             GZIPOutputStream gzip = new GZIPOutputStream(baos)) {
            for (AuditLog entry : logs) {
                String line = objectMapper.writeValueAsString(entry) + "\n";
                gzip.write(line.getBytes(StandardCharsets.UTF_8));
            }
            gzip.finish();
            return baos.toByteArray();
        } catch (Exception e) {
            throw new RuntimeException("Không thể nén dữ liệu audit log: " + e.getMessage(), e);
        }
    }
}

