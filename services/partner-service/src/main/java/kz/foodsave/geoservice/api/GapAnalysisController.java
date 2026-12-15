package kz.foodsave.geoservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.geoservice.application.GapAnalysisService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/geo")
@Tag(name = "Geo Gap Analysis")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
public class GapAnalysisController {

    private final GapAnalysisService gap;

    public GapAnalysisController(GapAnalysisService gap) {
        this.gap = gap;
    }

    @Operation(summary = "Gap-анализ: спрос vs предложение по городам")
    @GetMapping("/gap-analysis")
    public List<GapAnalysisService.CityGap> gapAnalysis() {
        return gap.byCity();
    }

    @Operation(summary = "Точки заведений для карты админки")
    @GetMapping("/partner-locations")
    public List<GapAnalysisService.PartnerPoint> partnerLocations() {
        return gap.partnerPoints();
    }

    @Operation(summary = "Разбор по районам города: заведения, клиенты и спрос")
    @GetMapping("/cities/{cityId}/districts/gap")
    public List<GapAnalysisService.DistrictGap> districtGap(@PathVariable UUID cityId) {
        return gap.byDistrict(cityId);
    }

    @Operation(summary = "Рост спроса по дням (новые notify-подписки)")
    @GetMapping("/demand-trend")
    public List<GapAnalysisService.DayCount> demandTrend(@RequestParam(defaultValue = "30") int days,
                                                         @RequestParam(required = false) UUID cityId) {
        return gap.demandTrend(days, cityId);
    }

    @Operation(summary = "Спрос и предложение по сетке города (квадраты cellM метров)")
    @GetMapping("/cities/{cityId}/grid")
    public List<GapAnalysisService.GridCell> grid(@PathVariable UUID cityId,
                                                 @RequestParam(defaultValue = "1500") int cellM) {
        return gap.grid(cityId, cellM);
    }
}
