package kz.foodsave.supportservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.proto.order.GetOrderRequest;
import kz.foodsave.proto.order.OrderResponse;
import kz.foodsave.proto.order.OrderServiceGrpc;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.supportservice.api.dto.SupportDtos;
import kz.foodsave.supportservice.application.RefundService;
import kz.foodsave.supportservice.application.TicketService;
import kz.foodsave.supportservice.domain.MessageAuthorType;
import kz.foodsave.supportservice.domain.RefundDecisionType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.RefundStatus;
import kz.foodsave.supportservice.domain.Ticket;
import kz.foodsave.supportservice.domain.TicketStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@Tag(name = "Support (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminSupportController {

    private final TicketService ticketsSvc;
    private final RefundService refundsSvc;
    private final OrderServiceGrpc.OrderServiceBlockingStub orderStub;

    public AdminSupportController(TicketService ticketsSvc, RefundService refundsSvc,
                                  OrderServiceGrpc.OrderServiceBlockingStub orderStub) {
        this.ticketsSvc = ticketsSvc;
        this.refundsSvc = refundsSvc;
        this.orderStub = orderStub;
    }

    // ---------- Refund requests (screens 59-60) ----------

    @Operation(summary = "Список запросов на возврат (фильтр по статусу)")
    @GetMapping("/api/v1/admin/refund-requests")
    public Page<SupportDtos.RefundResponse> refunds(
            @RequestParam(required = false) RefundStatus status, Pageable pageable) {
        Instant now = Instant.now();
        return refundsSvc.adminList(status, pageable)
                .map(r -> SupportDtos.RefundResponse.of(r, refundsSvc.slaBreached(r, now), true));
    }

    @Operation(summary = "Детали запроса на возврат")
    @GetMapping("/api/v1/admin/refund-requests/{id}")
    public SupportDtos.RefundResponse refund(@PathVariable UUID id) {
        RefundRequest r = refundsSvc.get(id);
        return SupportDtos.RefundResponse.of(r, refundsSvc.slaBreached(r, Instant.now()), true);
    }

    @Operation(summary = "Взять возврат в работу")
    @PostMapping("/api/v1/admin/refund-requests/{id}/review")
    public SupportDtos.RefundResponse review(@PathVariable UUID id) {
        return SupportDtos.RefundResponse.of(
                refundsSvc.moveToReview(id, currentAdminId(), role()), false, true);
    }

    @Operation(summary = "Запросить доп. информацию")
    @PostMapping("/api/v1/admin/refund-requests/{id}/needs-info")
    public SupportDtos.RefundResponse needsInfo(@PathVariable UUID id,
                                                @Valid @RequestBody SupportDtos.AddMessageRequest req) {
        return SupportDtos.RefundResponse.of(
                refundsSvc.requestMoreInfo(id, req.body(), currentAdminId(), role()), false, true);
    }

    @Operation(summary = "Принять решение по возврату (full/partial/reject). Approved → исполняется платежом.")
    @PostMapping("/api/v1/admin/refund-requests/{id}/decision")
    public SupportDtos.RefundResponse decide(@PathVariable UUID id,
                                             @Valid @RequestBody SupportDtos.RefundDecisionRequest req) {
        RefundRequest r = refundsSvc.decide(id, req.decisionType(), req.approvedAmountCents(),
                req.returnBonuses(), req.comment(), req.internal(), currentAdminId(), role());
        return SupportDtos.RefundResponse.of(r, false, true);
    }

    @Operation(summary = "Отметить возврат как исполненный (после перевода средств)")
    @PostMapping("/api/v1/admin/refund-requests/{id}/mark-refunded")
    public SupportDtos.RefundResponse markRefunded(@PathVariable UUID id) {
        return SupportDtos.RefundResponse.of(refundsSvc.markRefunded(id), false, true);
    }

    // ---------- Tickets / disputes (screens 61-62) ----------

    @Operation(summary = "Список тикетов (фильтр статус / назначенный админ)")
    @GetMapping("/api/v1/admin/tickets")
    public Page<SupportDtos.AdminTicketResponse> tickets(
            @RequestParam(required = false) TicketStatus status,
            @RequestParam(required = false) UUID assignedAdminId,
            Pageable pageable) {
        Instant now = Instant.now();
        return ticketsSvc.adminList(status, assignedAdminId, pageable)
                .map(t -> SupportDtos.AdminTicketResponse.of(t, ticketsSvc.slaBreached(t, now)));
    }

    @Operation(summary = "Детали тикета с полной перепиской (включая internal)")
    @GetMapping("/api/v1/admin/tickets/{id}")
    public SupportDtos.AdminTicketDetailResponse ticket(@PathVariable UUID id) {
        return detail(ticketsSvc.get(id));
    }

    @Operation(summary = "Написать покупателю: новое обращение от поддержки",
            description = "Владелец — покупатель (userId = Keycloak id), первое сообщение от поддержки, "
                    + "статус WAITING_USER. Покупатель получает сообщение во входящие приложения и пушем.")
    @PostMapping("/api/v1/admin/tickets")
    public SupportDtos.AdminTicketDetailResponse createTicket(
            @Valid @RequestBody SupportDtos.AdminCreateTicketRequest req) {
        Ticket t = ticketsSvc.createBySupport(req.userId(), req.subject().trim(), req.message().trim(),
                req.orderId(), currentAdminId(), role());
        return detail(t);
    }

    private SupportDtos.AdminTicketDetailResponse detail(Ticket t) {
        var msgs = ticketsSvc.messages(t.getId(), true).stream()
                .map(SupportDtos.MessageResponse::of).toList();
        return new SupportDtos.AdminTicketDetailResponse(
                SupportDtos.AdminTicketResponse.of(t, ticketsSvc.slaBreached(t, Instant.now())), msgs);
    }

    @Operation(summary = "Ответ поддержки / internal-заметка")
    @PostMapping("/api/v1/admin/tickets/{id}/messages")
    public SupportDtos.MessageResponse reply(@PathVariable UUID id,
                                             @Valid @RequestBody SupportDtos.AddMessageRequest req) {
        return SupportDtos.MessageResponse.of(
                ticketsSvc.addMessage(id, MessageAuthorType.SUPPORT, currentAdminId(),
                        req.body(), req.internal()));
    }

    @Operation(summary = "Сменить статус тикета")
    @PostMapping("/api/v1/admin/tickets/{id}/status")
    public SupportDtos.AdminTicketResponse changeStatus(@PathVariable UUID id,
                                                   @Valid @RequestBody SupportDtos.ChangeStatusRequest req) {
        TicketStatus next;
        try {
            next = TicketStatus.valueOf(req.status());
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("BAD_REQUEST", "Unknown status: " + req.status());
        }
        Ticket t = ticketsSvc.changeStatus(id, next, currentAdminId(), role());
        return SupportDtos.AdminTicketResponse.of(t, ticketsSvc.slaBreached(t, Instant.now()));
    }

    @Operation(summary = "Назначить тикет администратору")
    @PostMapping("/api/v1/admin/tickets/{id}/assign")
    public SupportDtos.AdminTicketResponse assign(@PathVariable UUID id,
                                             @Valid @RequestBody SupportDtos.AssignRequest req) {
        Ticket t = ticketsSvc.assign(id, req.adminId(), currentAdminId(), role());
        return SupportDtos.AdminTicketResponse.of(t, ticketsSvc.slaBreached(t, Instant.now()));
    }

    @Operation(summary = "Возврат по заказу из тикета",
            description = "Поддержка оформляет запрос на возврат от имени покупателя тикета "
                    + "(reason SUPPORT_INITIATED) и сразу принимает решение: amountCents пусто или равно "
                    + "сумме заказа — FULL, меньше — PARTIAL. Сумма заказа берётся из order-service; "
                    + "больше неё — 400. Дальше как обычное одобрение: refund.approved → payment-service. "
                    + "В тикет пишется internal-заметка.")
    @PostMapping("/api/v1/admin/tickets/{id}/refund")
    public SupportDtos.RefundResponse refundFromTicket(@PathVariable UUID id,
                                                       @Valid @RequestBody SupportDtos.AdminTicketRefundRequest req) {
        Ticket t = ticketsSvc.get(id);
        if (t.getOrderId() == null) {
            throw new FoodSaveException("BAD_REQUEST", "Ticket has no order");
        }
        long orderTotal = 0L;
        UUID partnerId = t.getPartnerId();
        try {
            OrderResponse o = orderStub.withDeadlineAfter(3, TimeUnit.SECONDS)
                    .getOrder(GetOrderRequest.newBuilder().setId(t.getOrderId().toString()).build());
            orderTotal = o.getTotalAmountCents();
            if (partnerId == null && !o.getPartnerId().isBlank()) {
                partnerId = UUID.fromString(o.getPartnerId());
            }
        } catch (Exception e) {
            // order-service недоступен — тогда сумма должна прийти явно (проверит сервис)
        }
        UUID adminId = currentAdminId();
        String comment = req.comment() == null ? null : req.comment().trim();
        RefundRequest r = refundsSvc.refundBySupport(t.getUserId(), t.getOrderId(), partnerId, orderTotal,
                req.amountCents(), comment, req.returnBonuses(), adminId, role());
        String note = (r.getDecisionType() == RefundDecisionType.PARTIAL
                ? "Оформлен частичный возврат " : "Оформлен полный возврат ")
                + money(r.getApprovedAmountCents() == null ? 0L : r.getApprovedAmountCents())
                + (Boolean.TRUE.equals(req.returnBonuses()) ? ", бонусы возвращаются" : "")
                + (comment == null || comment.isBlank() ? "" : ". Комментарий: " + comment);
        ticketsSvc.addMessage(id, MessageAuthorType.SUPPORT, adminId, note, true);
        return SupportDtos.RefundResponse.of(r, false, true);
    }

    private static String money(long cents) {
        return (cents % 100 == 0 ? String.valueOf(cents / 100)
                : String.format(java.util.Locale.ROOT, "%.2f", cents / 100.0)) + " ₸";
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject in token"));
    }

    private static String role() {
        return SecurityUtils.hasRole("SUPER_ADMIN") ? "SUPER_ADMIN" : "ADMIN";
    }
}
