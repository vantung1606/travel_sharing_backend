package com.wayfare.modules.admin.controller;

import com.wayfare.modules.admin.dto.AdminStatsDto;
import com.wayfare.modules.admin.service.AdminStatsService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

@Slf4j
@RestController
@RequestMapping("/api/admin/stats")
@RequiredArgsConstructor
public class AdminStatsController {

    private final AdminStatsService adminStatsService;

    /**
     * GET /api/admin/stats
     * Returns aggregated system statistics for the Admin dashboard.
     * Accessible by both ADMIN and MODERATOR.
     */
    @GetMapping
    @PreAuthorize("hasAnyAuthority('ROLE_ADMIN','DASHBOARD_VIEW','STATISTICS_VIEW')")
    public ResponseEntity<AdminStatsDto> getSystemStats() {
        log.info("Staff member requested system statistics");
        AdminStatsDto stats = adminStatsService.getSystemStats();
        return ResponseEntity.ok(stats);
    }
}
