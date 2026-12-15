package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.BiService;
import kz.foodsave.analyticsservice.application.GeoAnalyticsService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/** Гео-аналитика админки: заказы, GMV, боксы и покупатели по городам и заведениям. */
@RestController
@RequestMapping("/api/v1/admin/analytics")
@Tag(name = "Admin BI")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminGeoAnalyticsController {

    private final GeoAnalyticsService geo;

    public AdminGeoAnalyticsController(GeoAnalyticsService geo) {
        this.geo = geo;
    }

    @Operation(summary = "Гео-аналитика: города и заведения за период и за такой же период до него",
            description = "days=N или from/to (дни Алматы включительно). Ряды по дням — по каждому городу.")
    @GetMapping("/geo")
    public GeoAnalyticsService.GeoAnalytics geo(@RequestParam(defaultValue = "30") int days,
                                                @RequestParam(required = false) String from,
                                                @RequestParam(required = false) String to) {
        return geo.build(BiService.window(from, to, Math.min(Math.max(days, 1), 366)));
    }
}
