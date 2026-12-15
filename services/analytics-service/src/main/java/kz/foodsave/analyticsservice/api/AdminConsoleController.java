package kz.foodsave.analyticsservice.api;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.analyticsservice.application.AnalyticsService;
import kz.foodsave.analyticsservice.application.AnalyticsWindow;
import kz.foodsave.analyticsservice.domain.AdminInboxItem;
import kz.foodsave.analyticsservice.domain.AdminInboxRepository;
import kz.foodsave.analyticsservice.domain.PlatformStats;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Admin Console")
@PreAuthorize("hasAnyRole('ADMIN', 'SUPER_ADMIN')")
public class AdminConsoleController {

    private final AnalyticsService analytics;
    private final AdminInboxRepository inbox;
    private final ObjectMapper mapper;

    public AdminConsoleController(AnalyticsService analytics,
                                  AdminInboxRepository inbox,
                                  ObjectMapper mapper) {
        this.analytics = analytics;
        this.inbox = inbox;
        this.mapper = mapper;
    }

    // ─────────────────────── DTOs ───────────────────────

    public record PendingQueue(
            long partnersToModerate,
            long payoutsToApprove,
            long disputes,
            long reviewsToModerate,
            long securityAlerts
    ) {}

    public record DashboardResponse(
            PlatformStats kpi,
            PendingQueue pendingQueue,
            long openInboxItems,
            long criticalAlerts
    ) {}

    public record InboxItemDto(
            UUID id, String eventType, String severity,
            String resourceType, UUID resourceId,
            String title, String body, String status,
            Instant createdAt
    ) {
        static InboxItemDto from(AdminInboxItem i) {
            return new InboxItemDto(i.getId(), i.getEventType(), i.getSeverity().name(),
                    i.getResourceType(), i.getResourceId(), i.getTitle(), i.getBody(),
                    i.getStatus().name(), i.getCreatedAt());
        }
    }

    public enum InboxAction { ACK, RESOLVE, DISMISS }

    public record InboxActionRequest(
            @NotNull InboxAction action,
            @Size(max = 500) String note
    ) {}

    // ─────────────────────── Dashboard ───────────────────────

    @Operation(summary = "Admin dashboard — KPI + pending queue + security counters",
            description = "KPI за period=1d|7d|30d|90d|365d или за from..to (YYYY-MM-DD, дни Алматы включительно).")
    @GetMapping("/dashboard")
    public ResponseEntity<DashboardResponse> dashboard(@RequestParam(defaultValue = "1d") String period,
                                                       @RequestParam(required = false) String from,
                                                       @RequestParam(required = false) String to) {
        PlatformStats kpi = analytics.platformStats(AnalyticsWindow.resolve(from, to, period));
        long open = inbox.countByStatus(AdminInboxItem.Status.OPEN.name());
        long critical = inbox.countByStatusAndSeverity(
                AdminInboxItem.Status.OPEN.name(), AdminInboxItem.Severity.CRITICAL.name());

        PendingQueue queue = new PendingQueue(
                inbox.countByStatusAndEventType(AdminInboxItem.Status.OPEN.name(), "PARTNER_PENDING_MODERATION"),
                inbox.countByStatusAndEventType(AdminInboxItem.Status.OPEN.name(), "PAYOUT_REQUESTED"),
                inbox.countByStatusAndEventType(AdminInboxItem.Status.OPEN.name(), "DISPUTE_OPEN"),
                inbox.countByStatusAndEventType(AdminInboxItem.Status.OPEN.name(), "REVIEW_FLAGGED"),
                inbox.countByStatusAndEventType(AdminInboxItem.Status.OPEN.name(), "SECURITY_ALERT")
        );

        return ResponseEntity.ok(new DashboardResponse(kpi, queue, open, critical));
    }

    // ─────────────────────── Inbox ───────────────────────

    @Operation(summary = "Admin inbox feed")
    @GetMapping("/inbox")
    public ResponseEntity<Page<InboxItemDto>> list(
            @RequestParam(defaultValue = "OPEN") String status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "30") int size) {
        Page<AdminInboxItem> p = inbox.findByStatus(
                status,
                PageRequest.of(page, Math.min(size, 100), Sort.by("createdAt").descending())
        );
        return ResponseEntity.ok(p.map(InboxItemDto::from));
    }

    @Operation(summary = "Quick action on inbox item (Idempotency-Key required)")
    @PostMapping("/inbox/{id}/action")
    @Transactional
    public ResponseEntity<InboxItemDto> action(
            @PathVariable UUID id,
            @RequestHeader(value = "Idempotency-Key", required = true) String idempotencyKey,
            @Valid @RequestBody InboxActionRequest req) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new FoodSaveException("BAD_REQUEST", "Idempotency-Key header is required");
        }
        AdminInboxItem item = inbox.findById(id)
                .orElseThrow(() -> new FoodSaveException("NOT_FOUND", "Inbox item not found"));
        UUID adminId = currentAdminId();
        // Идемпотентность: если уже RESOLVED/DISMISSED — возвращаем текущее состояние
        if (item.getStatus() != AdminInboxItem.Status.OPEN
                && item.getStatus() != AdminInboxItem.Status.ACKED) {
            return ResponseEntity.ok(InboxItemDto.from(item));
        }
        switch (req.action()) {
            case ACK     -> item.ack(adminId, req.note());
            case RESOLVE -> item.resolve(adminId, req.note());
            case DISMISS -> item.dismiss(adminId, req.note());
        }
        inbox.save(item);
        // TODO Phase 5: publish event back в источник (например, partner-service.approve по resourceId)
        return ResponseEntity.ok(InboxItemDto.from(item));
    }

    private static UUID currentAdminId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
