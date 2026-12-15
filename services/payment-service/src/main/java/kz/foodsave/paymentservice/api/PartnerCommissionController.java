package kz.foodsave.paymentservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.paymentservice.domain.LedgerEntry;
import kz.foodsave.paymentservice.domain.Payment;
import kz.foodsave.paymentservice.domain.Repos;
import kz.foodsave.paymentservice.grpc.PaymentGrpcClients;
import kz.foodsave.proto.commission.CalculateRequest;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Комиссия заведения.
 *
 * <p>При оплате наличными деньги покупателя попадают прямо в кассу заведения,
 * поэтому платформа ничего не удерживает — комиссия накапливается долгом.
 * Партнёру важно видеть свою ставку и сколько он должен перечислить, иначе
 * первая сверка становится неприятным сюрпризом.</p>
 */
@RestController
@RequestMapping("/api/v1/partners/me")
@Tag(name = "Payments")
public class PartnerCommissionController {

    private static final ZoneId ALMATY = ZoneId.of("Asia/Almaty");
    private static final BigDecimal CENTS = new BigDecimal("100");

    /** Счёт за месяц заведение оплачивает до этого числа следующего месяца. */
    private static final int DUE_DAY = 5;

    private final Repos.LedgerRepo ledger;
    private final Repos.PaymentRepo payments;
    private final PaymentGrpcClients grpc;

    public PartnerCommissionController(Repos.LedgerRepo ledger, Repos.PaymentRepo payments,
                                       PaymentGrpcClients grpc) {
        this.ledger = ledger;
        this.payments = payments;
        this.grpc = grpc;
    }

    public record CommissionResponse(
            BigDecimal ratePercent,
            BigDecimal owed,
            BigDecimal accruedThisMonth,
            BigDecimal accruedToday
    ) {}

    @Operation(summary = "Моя ставка комиссии и текущий долг по ней")
    @GetMapping("/commission")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<CommissionResponse> myCommission() {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));

        LocalDate today = LocalDate.now(ALMATY);
        Instant dayStart = today.atStartOfDay(ALMATY).toInstant();
        Instant monthStart = today.withDayOfMonth(1).atStartOfDay(ALMATY).toInstant();

        return ResponseEntity.ok(new CommissionResponse(
                rateOf(partnerId),
                ledger.commissionOwed(partnerId),
                ledger.commissionAccruedSince(partnerId, monthStart),
                ledger.commissionAccruedSince(partnerId, dayStart)));
    }

    public record SettlementMonth(
            String month,
            LocalDate dueDate,
            boolean closed,
            int orders,
            BigDecimal sales,
            BigDecimal commission,
            BigDecimal paid,
            BigDecimal outstanding,
            String status
    ) {}

    public record SettlementPayment(Instant paidAt, BigDecimal amount) {}

    public record SettlementsResponse(
            BigDecimal ratePercent,
            int dueDay,
            BigDecimal totalOwed,
            BigDecimal credit,
            List<SettlementMonth> months,
            List<SettlementPayment> payments
    ) {}

    /**
     * Помесячная сверка по комиссии: продажи через FoodSave, начисленная
     * комиссия за вычетом возвратов и сколько из неё уже оплачено.
     *
     * <p>Строится из тех же проводок, что и {@link Repos.LedgerRepo#commissionOwed}:
     * FEE — начисление по заказу, ADJUSTMENT-кредит с заказом — снятие при
     * возврате (относится к месяцу самого заказа), ADJUSTMENT-кредит без заказа —
     * оплата комиссии из админки. Оплаты к месяцам не привязаны, поэтому
     * гасят самые старые месяцы первыми. Сумма outstanding по месяцам минус
     * credit равна totalOwed.</p>
     *
     * <p>Статус: NOTHING_DUE — начислять нечего, PAID, PARTIAL, UNPAID;
     * closed=false у текущего месяца — он ещё набирается.</p>
     */
    @Operation(summary = "Моя помесячная сверка по комиссии FoodSave")
    @GetMapping("/commission/settlements")
    @PreAuthorize("hasAnyRole('PARTNER', 'PARTNER_OWNER', 'PARTNER_MANAGER')")
    public ResponseEntity<SettlementsResponse> mySettlements() {
        UUID partnerId = SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
        return ResponseEntity.ok(settlementsOf(partnerId));
    }

    /** Помесячная сверка заведения — общая для экрана и акта сверки. */
    SettlementsResponse settlementsOf(UUID partnerId) {
        return settlementsOf(partnerId, true);
    }

    /** withRate = false — без запроса ставки в commission-service (сводка по всем заведениям). */
    SettlementsResponse settlementsOf(UUID partnerId, boolean withRate) {
        YearMonth current = YearMonth.now(ALMATY);

        List<LedgerEntry> entries = ledger.findByPartnerIdOrderByCreatedAtDesc(partnerId);
        Map<UUID, YearMonth> feeMonthByOrder = new HashMap<>();
        Map<UUID, BigDecimal> feeByOrder = new HashMap<>();
        Map<UUID, BigDecimal> reversedByOrder = new HashMap<>();
        Map<UUID, UUID> paymentByOrder = new HashMap<>();
        List<SettlementPayment> paidList = new ArrayList<>();
        BigDecimal paidTotal = BigDecimal.ZERO;

        for (LedgerEntry e : entries) {
            if (e.getEntryType() == LedgerEntry.Type.FEE && e.getRelatedOrderId() != null) {
                feeMonthByOrder.put(e.getRelatedOrderId(), YearMonth.from(e.getCreatedAt().atZone(ALMATY)));
                feeByOrder.merge(e.getRelatedOrderId(), e.getAmount(), BigDecimal::add);
                if (e.getRelatedPaymentId() != null) paymentByOrder.put(e.getRelatedOrderId(), e.getRelatedPaymentId());
            }
        }

        TreeMap<YearMonth, BigDecimal[]> byMonth = new TreeMap<>(); // [commission, sales]
        Map<YearMonth, Set<UUID>> ordersByMonth = new HashMap<>();
        byMonth.put(current, new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});

        for (LedgerEntry e : entries) {
            if (e.getEntryType() == LedgerEntry.Type.FEE) {
                YearMonth m = YearMonth.from(e.getCreatedAt().atZone(ALMATY));
                BigDecimal[] acc = byMonth.computeIfAbsent(m, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                acc[0] = acc[0].add(e.getAmount());
                if (e.getRelatedOrderId() != null) {
                    ordersByMonth.computeIfAbsent(m, k -> new HashSet<>()).add(e.getRelatedOrderId());
                }
            } else if (e.getEntryType() == LedgerEntry.Type.ADJUSTMENT
                    && e.getDirection() == LedgerEntry.Direction.CREDIT) {
                if (e.getRelatedOrderId() == null) {
                    paidTotal = paidTotal.add(e.getAmount());
                    paidList.add(new SettlementPayment(e.getCreatedAt(), e.getAmount()));
                } else {
                    YearMonth m = feeMonthByOrder.getOrDefault(e.getRelatedOrderId(),
                            YearMonth.from(e.getCreatedAt().atZone(ALMATY)));
                    BigDecimal[] acc = byMonth.computeIfAbsent(m, k -> new BigDecimal[]{BigDecimal.ZERO, BigDecimal.ZERO});
                    acc[0] = acc[0].subtract(e.getAmount());
                    reversedByOrder.merge(e.getRelatedOrderId(), e.getAmount(), BigDecimal::add);
                }
            }
        }

        // Продажи: сумма заказа из платежа за вычетом возвращённой доли.
        Map<UUID, Payment> paymentById = new HashMap<>();
        payments.findAllById(new HashSet<>(paymentByOrder.values())).forEach(p -> paymentById.put(p.getId(), p));
        Map<YearMonth, Integer> refundedOrders = new HashMap<>();
        for (Map.Entry<UUID, UUID> link : paymentByOrder.entrySet()) {
            Payment p = paymentById.get(link.getValue());
            if (p == null || p.getAmount() == null) continue;
            UUID orderId = link.getKey();
            YearMonth m = feeMonthByOrder.get(orderId);
            BigDecimal fee = feeByOrder.getOrDefault(orderId, BigDecimal.ZERO);
            BigDecimal reversed = reversedByOrder.getOrDefault(orderId, BigDecimal.ZERO);
            BigDecimal kept = fee.signum() == 0 ? BigDecimal.ONE
                    : fee.subtract(reversed).max(BigDecimal.ZERO).divide(fee, 6, RoundingMode.HALF_UP);
            if (kept.signum() == 0) refundedOrders.merge(m, 1, Integer::sum);
            BigDecimal[] acc = byMonth.get(m);
            acc[1] = acc[1].add(p.getAmount().multiply(kept).setScale(2, RoundingMode.HALF_UP));
        }

        // Оплаты гасят самые старые месяцы первыми.
        BigDecimal pool = paidTotal;
        List<SettlementMonth> months = new ArrayList<>();
        for (Map.Entry<YearMonth, BigDecimal[]> row : byMonth.entrySet()) {
            YearMonth m = row.getKey();
            BigDecimal due = row.getValue()[0].max(BigDecimal.ZERO);
            BigDecimal paid = pool.min(due).max(BigDecimal.ZERO);
            pool = pool.subtract(paid);
            BigDecimal outstanding = due.subtract(paid);
            String status = due.signum() == 0 ? "NOTHING_DUE"
                    : outstanding.signum() == 0 ? "PAID"
                    : paid.signum() > 0 ? "PARTIAL" : "UNPAID";
            int orders = ordersByMonth.getOrDefault(m, Set.of()).size() - refundedOrders.getOrDefault(m, 0);
            months.add(new SettlementMonth(m.toString(), m.plusMonths(1).atDay(DUE_DAY), m.isBefore(current),
                    Math.max(orders, 0), row.getValue()[1], due, paid, outstanding, status));
        }
        months.sort((a, b) -> b.month().compareTo(a.month()));
        paidList.sort((a, b) -> b.paidAt().compareTo(a.paidAt()));

        return new SettlementsResponse(withRate ? rateOf(partnerId) : null, DUE_DAY,
                ledger.commissionOwed(partnerId), pool, months, paidList);
    }

    /**
     * Ставку спрашиваем у commission-service расчётом на условные 100 ₸:
     * отдельного rpc «дай ставку» нет, а поднимать его ради одного экрана
     * дороже, чем посчитать процент из готового ответа.
     */
    BigDecimal rateOf(UUID partnerId) {
        try {
            var resp = grpc.commission().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .calculateCommission(CalculateRequest.newBuilder()
                            .setPartnerId(partnerId.toString())
                            .setOrderAmountCents(10_000)
                            .build());
            return BigDecimal.valueOf(resp.getRateApplied()).setScale(2, RoundingMode.HALF_UP);
        } catch (RuntimeException e) {
            // Ставка — справочная часть экрана: её отсутствие не должно ломать долг.
            return null;
        }
    }
}
