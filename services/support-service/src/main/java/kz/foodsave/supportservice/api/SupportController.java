package kz.foodsave.supportservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import kz.foodsave.supportservice.api.dto.SupportDtos;
import kz.foodsave.supportservice.application.RefundService;
import kz.foodsave.supportservice.application.TicketService;
import kz.foodsave.supportservice.domain.MessageAuthorType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.Ticket;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@Tag(name = "My requests", description = "Customer support tickets, disputes, and refund requests")
@PreAuthorize("hasRole('CUSTOMER')")
public class SupportController {

    private final TicketService ticketsSvc;
    private final RefundService refundsSvc;
    private final kz.foodsave.proto.order.OrderServiceGrpc.OrderServiceBlockingStub orderStub;

    public SupportController(TicketService ticketsSvc, RefundService refundsSvc,
                             kz.foodsave.proto.order.OrderServiceGrpc.OrderServiceBlockingStub orderStub) {
        this.ticketsSvc = ticketsSvc;
        this.refundsSvc = refundsSvc;
        this.orderStub = orderStub;
    }

    @Operation(summary = "Создать обращение в поддержку")
    @PostMapping("/api/v1/support/tickets")
    public ResponseEntity<SupportDtos.TicketResponse> createTicket(
            @Valid @RequestBody SupportDtos.CreateTicketRequest req) {
        UUID userId = currentUserId();
        Ticket t = ticketsSvc.create(userId, req.subject(), req.category(), req.reason(),
                req.orderId(), req.partnerId(), req.message());
        return ResponseEntity.ok(SupportDtos.TicketResponse.of(t, false));
    }

    @Operation(summary = "Мои обращения")
    @GetMapping("/api/v1/support/tickets")
    public Page<SupportDtos.TicketResponse> myTickets(Pageable pageable) {
        Instant now = Instant.now();
        return ticketsSvc.myTickets(currentUserId(), pageable)
                .map(t -> SupportDtos.TicketResponse.of(t, ticketsSvc.slaBreached(t, now)));
    }

    @Operation(summary = "Детали обращения с перепиской (без internal-сообщений)")
    @GetMapping("/api/v1/support/tickets/{id}")
    public SupportDtos.TicketDetailResponse ticketDetail(@PathVariable UUID id) {
        Ticket t = ticketsSvc.get(id);
        requireOwner(t.getUserId());
        ticketsSvc.markSeenByCustomer(id);
        var msgs = ticketsSvc.messages(id, false).stream()
                .map(SupportDtos.MessageResponse::of).toList();
        return new SupportDtos.TicketDetailResponse(
                SupportDtos.TicketResponse.of(t, ticketsSvc.slaBreached(t, Instant.now())), msgs);
    }

    @Operation(summary = "Ответить в обращение")
    @PostMapping("/api/v1/support/tickets/{id}/messages")
    public SupportDtos.MessageResponse reply(@PathVariable UUID id,
                                             @Valid @RequestBody SupportDtos.AddMessageRequest req) {
        Ticket t = ticketsSvc.get(id);
        requireOwner(t.getUserId());
        // Клиент не может оставлять internal-заметки.
        return SupportDtos.MessageResponse.of(
                ticketsSvc.addMessage(id, MessageAuthorType.USER, t.getUserId(), req.body(), false));
    }

    @Operation(summary = "Открыть спор по заказу")
    @PostMapping("/api/v1/orders/{orderId}/dispute")
    public SupportDtos.TicketResponse openDispute(@PathVariable UUID orderId,
                                                  @Valid @RequestBody SupportDtos.OpenDisputeRequest req) {
        Ticket t = ticketsSvc.openDispute(currentUserId(), orderId, req.reason(), req.description());
        return SupportDtos.TicketResponse.of(t, false);
    }

    @Operation(summary = "Запрос возврата по заказу")
    @PostMapping("/api/v1/orders/{orderId}/refund-request")
    public SupportDtos.RefundResponse requestRefund(@PathVariable UUID orderId,
                                                    @Valid @RequestBody SupportDtos.CreateRefundRequest req) {
        if (req.orderId() != null && !orderId.equals(req.orderId())) {
            throw new FoodSaveException("BAD_REQUEST", "orderId path/body mismatch");
        }
        UUID userId = currentUserId();
        Long amount = req.amountRequestedCents();
        UUID partnerId = req.partnerId();

        if (amount == null || amount <= 0 || partnerId == null) {
            try {
                kz.foodsave.proto.order.OrderResponse o = orderStub
                        .withDeadlineAfter(3, java.util.concurrent.TimeUnit.SECONDS)
                        .getOrder(kz.foodsave.proto.order.GetOrderRequest.newBuilder()
                                .setId(orderId.toString()).build());
                if (amount == null || amount <= 0) {
                    amount = o.getTotalAmountCents();
                }
                if (partnerId == null && o.getPartnerId() != null && !o.getPartnerId().isBlank()) {
                    partnerId = UUID.fromString(o.getPartnerId());
                }
            } catch (Exception e) {
                if (amount == null) {
                    amount = 0L;
                }
            }
        }

        RefundRequest r = refundsSvc.create(userId, orderId, amount,
                req.reason(), req.description(), req.photoKeys(), partnerId);
        return SupportDtos.RefundResponse.of(r, false, false);
    }

    @Operation(summary = "Мои запросы на возврат")
    @GetMapping("/api/v1/support/refund-requests")
    public Page<SupportDtos.RefundResponse> myRefunds(Pageable pageable) {
        Instant now = Instant.now();
        return refundsSvc.myList(currentUserId(), pageable)
                .map(r -> SupportDtos.RefundResponse.of(r, refundsSvc.slaBreached(r, now), false));
    }

    private void requireOwner(UUID ownerId) {
        if (!ownerId.equals(currentUserId())) {
            throw new FoodSaveException("FORBIDDEN", "Not your resource");
        }
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHORIZED", "No subject in token"));
    }
}
