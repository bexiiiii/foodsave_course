package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.AnalyticsWindow;
import kz.foodsave.analyticsservice.application.PartnerActivityScoreService;
import kz.foodsave.analyticsservice.application.QualityScoreService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/partner-success")
@Tag(name = "Partner Success (Quality Score)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class PartnerSuccessController {

    private final QualityScoreService quality;
    private final PartnerActivityScoreService activity;

    public PartnerSuccessController(QualityScoreService quality, PartnerActivityScoreService activity) {
        this.quality = quality;
        this.activity = activity;
    }

    // Везде: days=N — последние N суток; from/to (YYYY-MM-DD, дни Алматы) перекрывают days.

    @Operation(summary = "Quality Score всех партнёров (худшие сверху)")
    @GetMapping
    public List<QualityScoreService.Score> ranking(@RequestParam(defaultValue = "30") int days,
                                                   @RequestParam(required = false) String from,
                                                   @RequestParam(required = false) String to) {
        return quality.ranking(AnalyticsWindow.resolve(from, to, days));
    }

    @Operation(summary = "Quality Score конкретного партнёра")
    @GetMapping("/{partnerId}")
    public QualityScoreService.Score forPartner(@PathVariable UUID partnerId,
                                                @RequestParam(defaultValue = "30") int days,
                                                @RequestParam(required = false) String from,
                                                @RequestParam(required = false) String to) {
        return quality.forPartner(partnerId, AnalyticsWindow.resolve(from, to, days));
    }

    @Operation(summary = "SLA отмен партнёра и решение об ограничении выдачи",
            description = "CRITICAL означает >=30% отмен за неделю. restrictExposure=true только при CRITICAL две недели подряд.")
    @GetMapping("/{partnerId}/exposure-policy")
    public QualityScoreService.ExposurePolicy exposurePolicy(@PathVariable UUID partnerId) {
        return quality.exposurePolicy(partnerId);
    }

    @Operation(summary = "Partner Activity Score всех партнёров: Scale/Grow/Low activity/Dead",
            description = "Отдельная ось от Quality Score — не про качество выполнения, "
                    + "а про объём продаж и его динамику к прошлому периоду.")
    @GetMapping("/activity")
    public List<PartnerActivityScoreService.Score> activityRanking(@RequestParam(defaultValue = "30") int days,
                                                                   @RequestParam(required = false) String from,
                                                                   @RequestParam(required = false) String to) {
        return activity.ranking(AnalyticsWindow.resolve(from, to, days));
    }

    @Operation(summary = "Partner Activity Score конкретного партнёра")
    @GetMapping("/activity/{partnerId}")
    public PartnerActivityScoreService.Score activityForPartner(@PathVariable UUID partnerId,
                                                                 @RequestParam(defaultValue = "30") int days,
                                                                 @RequestParam(required = false) String from,
                                                                 @RequestParam(required = false) String to) {
        return activity.forPartner(partnerId, AnalyticsWindow.resolve(from, to, days));
    }
}
