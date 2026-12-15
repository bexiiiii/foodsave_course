package kz.foodsave.supportservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.supportservice.api.dto.SupportDtos;
import kz.foodsave.supportservice.application.RefundService;
import kz.foodsave.supportservice.application.TicketService;
import kz.foodsave.supportservice.domain.RefundRequestRepository;
import kz.foodsave.supportservice.domain.TicketRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

/** Admin: обращения и возвраты одного покупателя — для его карточки. */
@RestController
@RequestMapping("/api/v1/admin/support/customers")
@Tag(name = "Support (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminCustomerSupportController {

    private final TicketRepository tickets;
    private final TicketService ticketsSvc;
    private final RefundRequestRepository refunds;
    private final RefundService refundsSvc;

    public AdminCustomerSupportController(TicketRepository tickets, TicketService ticketsSvc,
                                          RefundRequestRepository refunds, RefundService refundsSvc) {
        this.tickets = tickets;
        this.ticketsSvc = ticketsSvc;
        this.refunds = refunds;
        this.refundsSvc = refundsSvc;
    }

    @Operation(summary = "Обращения покупателя (userId — Keycloak id), новые сверху")
    @GetMapping("/{userId}/tickets")
    public Page<SupportDtos.AdminTicketResponse> tickets(@PathVariable UUID userId,
                                                         @RequestParam(defaultValue = "0") int page,
                                                         @RequestParam(defaultValue = "50") int size) {
        Instant now = Instant.now();
        return tickets.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size))))
                .map(t -> SupportDtos.AdminTicketResponse.of(t, ticketsSvc.slaBreached(t, now)));
    }

    @Operation(summary = "Запросы на возврат покупателя (userId — Keycloak id), новые сверху")
    @GetMapping("/{userId}/refund-requests")
    public Page<SupportDtos.RefundResponse> refunds(@PathVariable UUID userId,
                                                    @RequestParam(defaultValue = "0") int page,
                                                    @RequestParam(defaultValue = "50") int size) {
        Instant now = Instant.now();
        return refunds.findByUserIdOrderByCreatedAtDesc(userId, PageRequest.of(Math.max(0, page), Math.max(1, Math.min(100, size))))
                .map(r -> SupportDtos.RefundResponse.of(r, refundsSvc.slaBreached(r, now), true));
    }
}
