package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.api.PartnerCommissionController.SettlementMonth;
import kz.foodsave.paymentservice.api.PartnerCommissionController.SettlementPayment;
import kz.foodsave.paymentservice.api.PartnerCommissionController.SettlementsResponse;
import kz.foodsave.paymentservice.domain.Repos;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Финансы FoodSave при оплате наличными: покупатель платит заведению, FoodSave ничего
 * не удерживает и не выплачивает — заведение должно накопленную комиссию за месяц
 * до {@code DUE_DAY}-го числа следующего. Сводка для страницы «Финансы» админки:
 * KPI месяца, долг по каждому заведению и помесячный ряд.
 *
 * <p>Считается из тех же проводок, что и сверка заведения
 * ({@link PartnerCommissionController#settlementsOf}), поэтому цифры совпадают с актом.</p>
 */
@RestController
@Tag(name = "Payments")
public class AdminCommissionOverviewController {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");

    private final PartnerCommissionController settlements;
    private final Repos.LedgerRepo ledger;

    public AdminCommissionOverviewController(PartnerCommissionController settlements, Repos.LedgerRepo ledger) {
        this.settlements = settlements;
        this.ledger = ledger;
    }

    /**
     * status: OVERDUE — срок по закрытому месяцу прошёл, DUE — месяц закрыт, срок ещё не наступил,
     * ACCRUING — долг только за текущий месяц, PAID — всё оплачено, NOTHING — начислений нет.
     */
    public record VenueDebt(UUID partnerId, BigDecimal accrued, BigDecimal paid, BigDecimal outstanding,
                            BigDecimal accruedThisMonth, BigDecimal salesThisMonth, BigDecimal overdue,
                            LocalDate dueDate, String oldestUnpaidMonth, String status,
                            Instant lastPaymentAt, BigDecimal lastPaymentAmount) {}

    public record MonthPoint(String month, BigDecimal sales, BigDecimal accrued, BigDecimal collected) {}

    public record Overview(String month, int dueDay, LocalDate nextDueDate,
                           BigDecimal gmvThisMonth, BigDecimal accruedThisMonth, BigDecimal collectedThisMonth,
                           BigDecimal outstanding, BigDecimal overdue, int overdueVenues, int owingVenues,
                           List<VenueDebt> venues, List<MonthPoint> months) {}

    @Operation(summary = "Сводка по комиссии FoodSave: KPI месяца, долги заведений, помесячный ряд")
    @GetMapping("/api/v1/admin/commission-debts/overview")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','FINANCE_MANAGER')")
    public Overview overview(@RequestParam(defaultValue = "6") int months) {
        int span = Math.min(Math.max(months, 1), 24);
        YearMonth current = YearMonth.now(ALMATY);
        LocalDate today = LocalDate.now(ALMATY);

        Map<YearMonth, BigDecimal[]> series = new LinkedHashMap<>(); // [sales, accrued, collected]
        for (int i = span - 1; i >= 0; i--) {
            series.put(current.minusMonths(i), new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO});
        }

        List<VenueDebt> venues = new ArrayList<>();
        BigDecimal outstanding = BigDecimal.ZERO;
        BigDecimal overdueSum = BigDecimal.ZERO;
        int overdueVenues = 0;
        int owing = 0;

        for (Object[] row : ledger.commissionOwedByPartner()) {
            UUID partnerId = (UUID) row[0];
            if (partnerId == null) continue;
            SettlementsResponse s = settlements.settlementsOf(partnerId, false);

            BigDecimal accrued = BigDecimal.ZERO;
            BigDecimal paid = BigDecimal.ZERO;
            BigDecimal overdue = BigDecimal.ZERO;
            BigDecimal monthAccrued = BigDecimal.ZERO;
            BigDecimal monthSales = BigDecimal.ZERO;
            boolean closedUnpaid = false;
            String oldest = null;
            LocalDate due = null;
            for (SettlementMonth m : s.months()) {
                accrued = accrued.add(m.commission());
                paid = paid.add(m.paid());
                YearMonth ym = YearMonth.parse(m.month());
                BigDecimal[] acc = series.get(ym);
                if (acc != null) {
                    acc[0] = acc[0].add(m.sales());
                    acc[1] = acc[1].add(m.commission());
                }
                if (ym.equals(current)) {
                    monthAccrued = m.commission();
                    monthSales = m.sales();
                }
                if (m.outstanding().signum() > 0) {
                    // Месяцы отсортированы от новых к старым: последний найденный — самый старый.
                    oldest = m.month();
                    due = m.dueDate();
                    if (m.closed()) {
                        closedUnpaid = true;
                        if (m.dueDate().isBefore(today)) overdue = overdue.add(m.outstanding());
                    }
                }
            }
            for (SettlementPayment p : s.payments()) {
                BigDecimal[] acc = series.get(YearMonth.from(p.paidAt().atZone(ALMATY)));
                if (acc != null) acc[2] = acc[2].add(p.amount());
            }
            BigDecimal owed = s.totalOwed().max(BigDecimal.ZERO);
            String status = overdue.signum() > 0 ? "OVERDUE"
                    : closedUnpaid ? "DUE"
                    : owed.signum() > 0 ? "ACCRUING"
                    : accrued.signum() > 0 ? "PAID" : "NOTHING";
            if (due == null) due = current.plusMonths(1).atDay(s.dueDay());
            SettlementPayment last = s.payments().isEmpty() ? null : s.payments().get(0);
            venues.add(new VenueDebt(partnerId, accrued, paid, owed, monthAccrued, monthSales, overdue, due,
                    oldest, status, last == null ? null : last.paidAt(), last == null ? null : last.amount()));
            outstanding = outstanding.add(owed);
            overdueSum = overdueSum.add(overdue);
            if (overdue.signum() > 0) overdueVenues++;
            if (owed.signum() > 0) owing++;
        }

        venues.sort(Comparator.comparing(VenueDebt::overdue).reversed()
                .thenComparing(Comparator.comparing(VenueDebt::outstanding).reversed()));

        List<MonthPoint> points = series.entrySet().stream()
                .map(e -> new MonthPoint(e.getKey().toString(), e.getValue()[0], e.getValue()[1], e.getValue()[2]))
                .toList();
        BigDecimal[] now = series.get(current);
        return new Overview(current.toString(), 5, current.plusMonths(1).atDay(5),
                now[0], now[1], now[2], outstanding, overdueSum, overdueVenues, owing, venues, points);
    }
}
