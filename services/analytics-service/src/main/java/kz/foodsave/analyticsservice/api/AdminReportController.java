package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.DailyReportService;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * Ежедневный отчёт команде: превью (цифры + готовый текст) и ручная отправка.
 * По расписанию тот же отчёт отправляет {@code DailyReportJob}.
 */
@RestController
@RequestMapping("/api/v1/admin/reports")
@Tag(name = "Admin Reports")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class AdminReportController {

    private final DailyReportService reports;

    public AdminReportController(DailyReportService reports) {
        this.reports = reports;
    }

    @Operation(summary = "Ежедневный отчёт: цифры и текст (по умолчанию — за вчера по Алматы)")
    @GetMapping("/daily")
    public ResponseEntity<DailyReportService.Preview> daily(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return ResponseEntity.ok(reports.preview(date == null ? DailyReportService.yesterday() : date));
    }

    @Operation(summary = "Отправить ежедневный отчёт сейчас настроенным получателям (Telegram, email)")
    @PostMapping("/daily/send")
    public ResponseEntity<DailyReportService.SendResult> send(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        String actor = SecurityUtils.currentKeycloakId().orElse(null);
        return ResponseEntity.ok(reports.send(date == null ? DailyReportService.yesterday() : date, "MANUAL", actor));
    }
}
