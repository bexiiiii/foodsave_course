package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.notificationservice.application.InstallAnalytics;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalDate;

/**
 * «Аналитика → Установки и удержание»: сколько людей с установленным
 * приложением, сколько ставят и удаляют, как быстро удаляют.
 * На шлюзе — право analytics.view.
 */
@RestController
@RequestMapping("/api/v1/admin/notifications/installs")
@Tag(name = "Admin install analytics")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER','FINANCE_MANAGER')")
public class AdminInstallAnalyticsController {

    private final InstallAnalytics analytics;

    public AdminInstallAnalyticsController(InstallAnalytics analytics) {
        this.analytics = analytics;
    }

    @Operation(summary = "Установки, удаления и удержание приложения за период",
            description = "from/to — даты по Алматы (по умолчанию последние 30 дней, не больше 366). "
                    + "app — CUSTOMER (по умолчанию) или PARTNER_PRO. Предыдущий период той же длины — "
                    + "для сравнения (prev*).")
    @GetMapping
    public InstallAnalytics.Report report(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(defaultValue = "CUSTOMER") String app) {
        String ctx = "PARTNER_PRO".equalsIgnoreCase(app) ? "PARTNER_PRO" : "CUSTOMER";
        return analytics.report(ctx, from, to);
    }
}
