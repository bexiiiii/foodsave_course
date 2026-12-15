package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.orderservice.domain.OrderRepository;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Портрет покупателя для админки: что он купил, на сколько и как давно.
 *
 * Заказы лежат здесь, профиль — в user-service, поэтому админка берёт две
 * части и склеивает их на экране. Считать это в user-service значило бы
 * ходить за чужой таблицей, считать на клиенте — тянуть все заказы платформы.
 */
@RestController
@RequestMapping("/api/v1/admin/customers")
@Tag(name = "Customers (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminCustomerController {

    /** Дольше этого без заказа — покупатель считается уснувшим. */
    private static final int SLEEPING_AFTER_DAYS = 45;

    /** С этого числа выданных заказов покупатель считается постоянным. */
    private static final int REGULAR_FROM_ORDERS = 5;

    /** И с этих трат — ценным. */
    private static final long VIP_FROM_SPENT = 50_000L;

    private final OrderRepository repo;

    public AdminCustomerController(OrderRepository repo) {
        this.repo = repo;
    }

    /**
     * Одна строка на покупателя.
     *
     * @param segment  короткий ярлык для списка: новичок, постоянный, спящий, ценный
     * @param avgCheck средний чек по выданным заказам
     * @param everyDays как часто покупает: средний зазор между заказами в днях
     */
    public record CustomerStats(UUID customerId, long orders, long completed, long cancelled,
                                long boxes, BigDecimal spent, BigDecimal avgCheck,
                                Instant firstOrderAt, Instant lastOrderAt,
                                long venues, Long daysSinceLastOrder, Long everyDays,
                                String segment) {

        static CustomerStats of(Object[] row) {
            UUID id = (UUID) row[0];
            long orders = num(row[1]);
            long completed = num(row[2]);
            long cancelled = num(row[3]);
            long boxes = num(row[4]);
            BigDecimal spent = row[5] == null ? BigDecimal.ZERO : (BigDecimal) row[5];
            Instant first = (Instant) row[6];
            Instant last = (Instant) row[7];
            long venues = num(row[8]);

            BigDecimal avg = completed == 0
                    ? BigDecimal.ZERO
                    : spent.divide(BigDecimal.valueOf(completed), 0, RoundingMode.HALF_UP);
            Long sinceLast = last == null ? null : Duration.between(last, Instant.now()).toDays();
            Long every = (first == null || last == null || completed < 2)
                    ? null
                    : Math.max(1, Duration.between(first, last).toDays() / Math.max(1, completed - 1));

            return new CustomerStats(id, orders, completed, cancelled, boxes, spent, avg,
                    first, last, venues, sinceLast, every,
                    segment(completed, spent, sinceLast));
        }

        static CustomerStats empty(UUID id) {
            return new CustomerStats(id, 0, 0, 0, 0, BigDecimal.ZERO, BigDecimal.ZERO,
                    null, null, 0, null, null, "NEW");
        }

        private static String segment(long completed, BigDecimal spent, Long sinceLast) {
            if (completed == 0) return "NEW";
            if (sinceLast != null && sinceLast > SLEEPING_AFTER_DAYS) return "SLEEPING";
            if (spent.longValue() >= VIP_FROM_SPENT && completed >= REGULAR_FROM_ORDERS) return "VIP";
            if (completed >= REGULAR_FROM_ORDERS) return "REGULAR";
            return "NEW";
        }

        private static long num(Object v) {
            return v == null ? 0 : ((Number) v).longValue();
        }
    }

    @Operation(summary = "Портрет покупателей пачкой: заказы, боксы, траты, сегмент",
            description = "Для списка покупателей в админке: одна строка на человека. "
                    + "Идентификаторы передаются через запятую, максимум 200 за раз.")
    @GetMapping("/stats")
    public List<CustomerStats> stats(@RequestParam List<UUID> customerIds) {
        if (customerIds.isEmpty()) return List.of();
        List<UUID> ids = customerIds.size() > 200 ? customerIds.subList(0, 200) : customerIds;
        // SQL возвращает только тех, у кого уже есть хотя бы один заказ.
        // Для списка покупателей нужен портрет каждого переданного человека:
        // новый зарегистрированный пользователь — это валидная строка с
        // нулевыми метриками, а не «пропавшие» данные.
        Map<UUID, CustomerStats> existing = repo.customerStats(ids).stream()
                .map(CustomerStats::of)
                .collect(Collectors.toMap(CustomerStats::customerId, value -> value));
        return ids.stream()
                .map(id -> existing.getOrDefault(id, CustomerStats.empty(id)))
                .toList();
    }

    @Operation(summary = "Портрет одного покупателя")
    @GetMapping("/{customerId}/stats")
    public CustomerStats stats(@PathVariable UUID customerId) {
        return repo.customerStats(List.of(customerId)).stream()
                .findFirst()
                .map(CustomerStats::of)
                .orElseGet(() -> CustomerStats.empty(customerId));
    }

    /** Строка «где покупает»: заведение, сколько заказов, на сколько, когда последний раз. */
    public record CustomerVenue(UUID partnerId, long orders, BigDecimal spent, Instant lastOrderAt) {}

    @Operation(summary = "Где покупатель берёт боксы")
    @GetMapping("/{customerId}/venues")
    public List<CustomerVenue> venues(@PathVariable UUID customerId) {
        return repo.customerPartners(customerId).stream()
                .map(r -> new CustomerVenue((UUID) r[0], ((Number) r[1]).longValue(),
                        r[2] == null ? BigDecimal.ZERO : (BigDecimal) r[2], (Instant) r[3]))
                .toList();
    }

    /** Строка «что покупает»: бокс, сколько раз, сколько штук, на сколько, когда в последний раз. */
    public record CustomerBox(UUID boxId, long orders, long quantity, BigDecimal spent,
                              Instant lastOrderAt) {}

    @Operation(summary = "Какие боксы покупатель берёт")
    @GetMapping("/{customerId}/boxes")
    public List<CustomerBox> boxes(@PathVariable UUID customerId) {
        return repo.customerBoxes(customerId).stream()
                .map(r -> new CustomerBox((UUID) r[0], ((Number) r[1]).longValue(),
                        r[2] == null ? 0 : ((Number) r[2]).longValue(),
                        r[3] == null ? BigDecimal.ZERO : (BigDecimal) r[3], (Instant) r[4]))
                .toList();
    }
}
