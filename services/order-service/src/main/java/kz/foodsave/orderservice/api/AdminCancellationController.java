package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.orderservice.application.AdminOrderLabels;
import kz.foodsave.orderservice.application.CancellationAnalyticsService;
import kz.foodsave.orderservice.application.CancellationAnalyticsService.Actor;
import kz.foodsave.orderservice.domain.Order;
import kz.foodsave.orderservice.domain.OrderInsightsRepository;
import kz.foodsave.orderservice.grpc.GrpcClients;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Admin: почему отменяют заказы — сводка за период и все свои тексты причин. */
@RestController
@RequestMapping("/api/v1/admin/orders")
@Tag(name = "Orders (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminCancellationController {

    private static final Logger log = LoggerFactory.getLogger(AdminCancellationController.class);

    private final CancellationAnalyticsService analytics;
    private final OrderInsightsRepository repo;
    private final AdminOrderLabels labels;
    private final GrpcClients grpc;

    public AdminCancellationController(CancellationAnalyticsService analytics, OrderInsightsRepository repo,
                                       AdminOrderLabels labels, GrpcClients grpc) {
        this.analytics = analytics;
        this.repo = repo;
        this.labels = labels;
        this.grpc = grpc;
    }

    @Operation(summary = "Аналитика отмен за период",
            description = "from/to — календарные дни (yyyy-MM-dd, Алматы, обе границы включительно; по умолчанию "
                    + "последние 30 дней, не больше 366). Считается по заказам, созданным в периоде; previous — "
                    + "такой же отрезок перед ним. actor: CUSTOMER | PARTNER | ADMIN | NO_SHOW | EXPIRED. Отдаёт "
                    + "итоги, ряды по дням, причины (с рядом по дням и счётом прошлого периода), заведения "
                    + "(худшие сверху), города, категории заведений, матрицу день недели × час, частых отменяющих.")
    @GetMapping("/cancellation-analytics")
    public CancellationAnalyticsService.Analytics cancellationAnalytics(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return analytics.analytics(from, to);
    }

    /** Отмена со своим текстом: кто, где, что и почему. */
    public record CancellationComment(UUID orderId, String orderNumber, Instant createdAt, Instant cancelledAt,
                                      String status, Actor actor, String reasonCode, String comment,
                                      UUID customerId, UUID partnerId, String partnerName,
                                      UUID boxId, String boxTitle, String boxImageUrl, BigDecimal totalAmount) {}

    @Operation(summary = "Тексты причин отмен",
            description = "Отмены, где причину написали своими словами: «Другое» покупателя и отмена "
                    + "администратором (у заведений своего текста нет). Период как у cancellation-analytics, "
                    + "q — поиск по тексту (от 2 символов), новые сверху, size до 100.")
    @GetMapping("/cancellation-comments")
    @Transactional(readOnly = true)
    public Page<CancellationComment> cancellationComments(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "50") int size) {
        Instant[] p = CancellationAnalyticsService.period(from, to);
        String needle = q == null ? "" : q.trim().toLowerCase(Locale.ROOT);
        boolean noQuery = needle.length() < 2;
        String pattern = noQuery ? "%" : "%" + needle.replace("\\", "").replace("%", "").replace("_", "") + "%";
        Page<Order> rows = repo.cancellationComments(CancellationAnalyticsService.CANCELLED, p[0], p[1],
                noQuery, pattern, PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size))));
        Map<UUID, String> partners = labels.partnerNames(rows.getContent().stream().map(Order::getPartnerId).toList());
        Map<UUID, kz.foodsave.proto.box.BoxTitle> boxes = boxTitles(rows.getContent());
        return rows.map(o -> {
            var box = boxes.get(o.getBoxId());
            return new CancellationComment(o.getId(), o.getId().toString().substring(0, 8).toUpperCase(Locale.ROOT),
                    o.getCreatedAt(), o.getCancelledAt(), o.getStatus().name(),
                    CancellationAnalyticsService.actorOf(o.getStatus(), o.getCancellationReasonCode()),
                    o.getCancellationReasonCode(), o.getCancellationComment(),
                    o.getCustomerId(), o.getPartnerId(), partners.get(o.getPartnerId()),
                    o.getBoxId(), box == null || box.getTitle().isBlank() ? null : box.getTitle(),
                    box == null || box.getImageUrl().isBlank() ? null : box.getImageUrl(),
                    o.getTotalAmount());
        });
    }

    private Map<UUID, kz.foodsave.proto.box.BoxTitle> boxTitles(List<Order> orders) {
        List<String> ids = orders.stream().map(o -> o.getBoxId().toString()).distinct().toList();
        if (ids.isEmpty()) return Map.of();
        try {
            var response = grpc.box().withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getBoxTitles(kz.foodsave.proto.box.BoxTitlesRequest.newBuilder().addAllBoxIds(ids).build());
            Map<UUID, kz.foodsave.proto.box.BoxTitle> out = new HashMap<>();
            for (var t : response.getTitlesList()) out.put(UUID.fromString(t.getBoxId()), t);
            return out;
        } catch (Exception e) {
            log.warn("cannot resolve boxes for cancellation comments: {}", e.getMessage());
            return Map.of();
        }
    }
}
