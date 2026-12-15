package kz.foodsave.analyticsservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.analyticsservice.application.BiService;
import kz.foodsave.analyticsservice.application.FunnelMath;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.CohortMatrix;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelSteps;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.LtvRow;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.RetentionCurve;
import kz.foodsave.analyticsservice.domain.bi.BiProjections.UnitEconomics;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

/**
 * Период у всех отчётов: старый days=N (последние N суток до текущего момента)
 * или from=YYYY-MM-DD&amp;to=YYYY-MM-DD — дни Алматы включительно, перекрывают days.
 * from &gt; to или окно длиннее 366 дней — 400 VALIDATION_ERROR.
 */
@RestController
@RequestMapping({"/api/v1/admin/analytics", "/api/v1/admin/bi"})
@Tag(name = "Admin BI")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminBiController {

    private final BiService bi;

    public AdminBiController(BiService bi) {
        this.bi = bi;
    }

    @Operation(summary = "CEO dashboard: один экран вместо десятка вкладок",
            description = "Сегодня, период, новые/вернувшиеся покупатели, активные партнёры, "
                    + "отмены, топ-5 по GMV. partnerId сужает всё до одного заведения (фильтр «филиал»).")
    @GetMapping("/ceo-dashboard")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.CeoDashboard ceoDashboard(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) java.util.UUID partnerId,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.ceoDashboard(BiService.window(from, to, days), partnerId);
    }

    @Operation(summary = "Когортная матрица удержания (помесячно × смещение)")
    @GetMapping("/cohort")
    public CohortMatrix cohort(@RequestParam(defaultValue = "365") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.cohort(BiService.window(from, to, days));
    }

    @Operation(summary = "Кривая удержания D1..D90")
    @GetMapping("/retention")
    public RetentionCurve retention(@RequestParam(defaultValue = "90") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.retention(BiService.window(from, to, days));
    }

    @Operation(summary = "Конверсионная воронка заказов по статусам")
    @GetMapping("/funnel")
    public FunnelSteps funnel(@RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.funnel(BiService.window(from, to, days));
    }

    @Operation(summary = "Воронка с step-to-step / overall конверсиями и drop-off")
    @GetMapping("/funnel/analysis")
    public List<FunnelMath.StepConversion> funnelAnalysis(@RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return List.of(FunnelMath.analyze(bi.funnel(BiService.window(from, to, days))));
    }

    @Operation(summary = "LTV по помесячным когортам")
    @GetMapping("/ltv")
    public List<LtvRow> ltv(@RequestParam(defaultValue = "365") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.ltv(BiService.window(from, to, days));
    }

    @Operation(summary = "Unit-экономика за период")
    @GetMapping("/unit-economics")
    public UnitEconomics unitEconomics(@RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.unitEconomics(BiService.window(from, to, days));
    }

    @Operation(summary = "Ликвидность маркетплейса (создано/продано боксов + sell-through)")
    @GetMapping("/marketplace")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.MarketplaceLiquidity marketplace(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.marketplace(BiService.window(from, to, days));
    }

    @Operation(summary = "Прогноз заказов (moving-average)")
    @GetMapping("/forecast")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.Forecast forecast(
            @RequestParam(defaultValue = "30") int historyDays,
            @RequestParam(defaultValue = "7") int horizon,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.forecast(BiService.window(from, to, historyDays), horizon);
    }

    @Operation(summary = "Финансовая сводка платформы (GMV/Revenue/Net/Refund)")
    @GetMapping("/finance-summary")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.FinanceSummary financeSummary(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.financeSummary(BiService.window(from, to, days));
    }

    @Operation(summary = "Финансовая аналитика по партнёрам")
    @GetMapping("/partner-financials")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.PartnerFinancialRow> partnerFinancials(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.partnerFinancials(BiService.window(from, to, days));
    }

    @Operation(summary = "Product Analytics: DAU/WAU/MAU/Sticky")
    @GetMapping("/product")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ProductMetrics product() {
        return bi.productMetrics();
    }

    @Operation(summary = "Cash Flow по дням (приход/отток/net)")
    @GetMapping("/cash-flow")
    public java.util.List<kz.foodsave.analyticsservice.application.BiRepository.CashFlowPoint> cashFlow(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.cashFlow(BiService.window(from, to, days));
    }

    @Operation(summary = "Финансовая сводка с предыдущим периодом (дельты KPI)")
    @GetMapping("/finance-summary/compared")
    public kz.foodsave.analyticsservice.application.BiService.ComparedSummary financeSummaryCompared(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.financeSummaryCompared(BiService.window(from, to, days));
    }

    @Operation(summary = "Конверсионная воронка (client_events)")
    @GetMapping("/client-funnel")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.FunnelStep> clientFunnel(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.clientFunnel(BiService.window(from, to, days));
    }

    @Operation(summary = "События мобильного приложения (client_events): по типам и по дням",
            description = "type — показать в daily только одно событие, например OFFER_VIEWED.")
    @GetMapping("/events")
    public kz.foodsave.analyticsservice.domain.bi.BiProjections.ClientEvents events(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to,
            @RequestParam(required = false) String type) {
        return bi.clientEvents(BiService.window(from, to, days), type);
    }

    @Operation(summary = "Marketing Attribution по источникам")
    @GetMapping("/attribution")
    public java.util.List<kz.foodsave.analyticsservice.domain.bi.BiProjections.AttributionRow> attribution(
            @RequestParam(defaultValue = "30") int days,
            @RequestParam(required = false) String from,
            @RequestParam(required = false) String to) {
        return bi.attribution(BiService.window(from, to, days));
    }
}
