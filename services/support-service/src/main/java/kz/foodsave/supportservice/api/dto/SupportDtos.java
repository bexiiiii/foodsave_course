package kz.foodsave.supportservice.api.dto;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import kz.foodsave.supportservice.domain.RefundDecisionType;
import kz.foodsave.supportservice.domain.RefundRequest;
import kz.foodsave.supportservice.domain.SupportMacro;
import kz.foodsave.supportservice.domain.Ticket;
import kz.foodsave.supportservice.domain.TicketMessage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class SupportDtos {

    private SupportDtos() {}

    // ---------- Tickets ----------

    public record CreateTicketRequest(
            @NotBlank @Size(max = 255) String subject,
            @Size(max = 24) String category,
            @Size(max = 48) String reason,
            UUID orderId,
            UUID partnerId,
            String message) {}

    public record OpenDisputeRequest(
            @NotBlank @Size(max = 48) String reason,
            String description) {}

    public record AddMessageRequest(
            @NotBlank String body,
            Boolean internal) {
        public AddMessageRequest {
            if (internal == null) internal = false;
        }
    }

    public record TicketResponse(
            UUID id, UUID userId, UUID partnerId, UUID orderId,
            String category, String reason, String subject, String status,
            UUID assignedAdminId, Instant slaDueAt, boolean slaBreached,
            Instant createdAt, Instant updatedAt, Instant lastReplyAt) {

        public static TicketResponse of(Ticket t, boolean slaBreached) {
            return new TicketResponse(t.getId(), t.getUserId(), t.getPartnerId(), t.getOrderId(),
                    t.getCategory(), t.getReason(), t.getSubject(), t.getStatus().name(),
                    t.getAssignedAdminId(), t.getSlaDueAt(), slaBreached,
                    t.getCreatedAt(), t.getUpdatedAt(), t.getLastReplyAt());
        }
    }

    public record MessageResponse(
            UUID id, UUID ticketId, String authorType, UUID authorId,
            String body, boolean internal, Instant createdAt) {

        public static MessageResponse of(TicketMessage m) {
            return new MessageResponse(m.getId(), m.getTicketId(), m.getAuthorType().name(),
                    m.getAuthorId(), m.getBody(), m.isInternal(), m.getCreatedAt());
        }
    }

    public record TicketDetailResponse(TicketResponse ticket, List<MessageResponse> messages) {}

    /** Обращение от имени поддержки: команда первой пишет покупателю. */
    public record AdminCreateTicketRequest(
            @NotNull UUID userId,
            @NotBlank @Size(max = 255) String subject,
            @NotBlank @Size(max = 4000) String message,
            UUID orderId) {}

    /**
     * Тикет для админки: поля покупателя плюс отметки прочтения. В ответы
     * покупателю они не попадают.
     */
    public record AdminTicketResponse(
            UUID id, UUID userId, UUID partnerId, UUID orderId,
            String category, String reason, String subject, String status,
            UUID assignedAdminId, Instant slaDueAt, boolean slaBreached,
            Instant createdAt, Instant updatedAt, Instant lastReplyAt,
            Instant customerLastSeenAt, UUID lastSupportMessageId, Instant lastSupportMessageAt,
            boolean seenByCustomer) {

        public static AdminTicketResponse of(Ticket t, boolean slaBreached) {
            boolean seen = t.getLastSupportMessageAt() != null && t.getCustomerLastSeenAt() != null
                    && !t.getCustomerLastSeenAt().isBefore(t.getLastSupportMessageAt());
            return new AdminTicketResponse(t.getId(), t.getUserId(), t.getPartnerId(), t.getOrderId(),
                    t.getCategory(), t.getReason(), t.getSubject(), t.getStatus().name(),
                    t.getAssignedAdminId(), t.getSlaDueAt(), slaBreached,
                    t.getCreatedAt(), t.getUpdatedAt(), t.getLastReplyAt(),
                    t.getCustomerLastSeenAt(), t.getLastSupportMessageId(), t.getLastSupportMessageAt(),
                    seen);
        }
    }

    public record AdminTicketDetailResponse(AdminTicketResponse ticket, List<MessageResponse> messages) {}

    public record ChangeStatusRequest(@NotBlank String status) {}

    public record AssignRequest(@NotNull UUID adminId) {}

    // ---------- Refund requests ----------

    public record CreateRefundRequest(
            @com.fasterxml.jackson.annotation.JsonAlias({"order_id"})
            UUID orderId,
            @com.fasterxml.jackson.annotation.JsonAlias({"amount", "amountCents", "refundAmount", "amount_requested_cents"})
            Long amountRequestedCents,
            @NotBlank @Size(max = 48)
            String reason,
            String description,
            @com.fasterxml.jackson.annotation.JsonAlias({"photos", "photoUrls", "images", "photo_keys"})
            @Size(max = 3)
            List<@NotBlank String> photoKeys,
            @com.fasterxml.jackson.annotation.JsonAlias({"partner_id"})
            UUID partnerId) {}

    public record RefundDecisionRequest(
            @NotNull RefundDecisionType decisionType,
            Long approvedAmountCents,
            Boolean returnBonuses,
            @NotBlank String comment,
            Boolean internal) {
        public RefundDecisionRequest {
            if (returnBonuses == null) returnBonuses = false;
            if (internal == null) internal = false;
        }
    }

    /**
     * Возврат из тикета: поддержка оформляет запрос от имени покупателя и сразу
     * принимает решение. amountCents == null или ≥ суммы заказа — полный возврат.
     */
    public record AdminTicketRefundRequest(
            @Min(1) Long amountCents,
            @Size(max = 2000) String comment,
            Boolean returnBonuses) {
        public AdminTicketRefundRequest {
            if (returnBonuses == null) returnBonuses = false;
        }
    }

    // ---------- Macros (шаблоны ответов) ----------

    public record MacroRequest(
            @NotBlank @Size(max = 120) String title,
            @NotBlank @Size(max = 4000) String body,
            @Size(max = 48) String category) {}

    public record MacroResponse(UUID id, String title, String body, String category,
                                UUID createdBy, Instant createdAt, Instant updatedAt) {
        public static MacroResponse of(SupportMacro m) {
            return new MacroResponse(m.getId(), m.getTitle(), m.getBody(), m.getCategory(),
                    m.getCreatedBy(), m.getCreatedAt(), m.getUpdatedAt());
        }
    }

    public record RefundResponse(
            UUID id, UUID orderId, UUID userId, UUID partnerId,
            long amountRequestedCents, String reason, String description,
            List<String> photoKeys, String status, String decisionType,
            Long approvedAmountCents, boolean returnBonuses, String decisionComment,
            boolean decisionInternal, UUID assignedAdminId, UUID decidedBy,
            Instant decidedAt, Instant slaDueAt, boolean slaBreached,
            Instant createdAt, Instant updatedAt) {

        public static RefundResponse of(RefundRequest r, boolean slaBreached, boolean includeInternal) {
            String comment = (r.isDecisionInternal() && !includeInternal) ? null : r.getDecisionComment();
            List<String> keys = (r.getPhotoKeys() == null || r.getPhotoKeys().isBlank())
                    ? List.of() : List.of(r.getPhotoKeys().split(","));
            return new RefundResponse(r.getId(), r.getOrderId(), r.getUserId(), r.getPartnerId(),
                    r.getAmountRequestedCents(), r.getReason(), r.getDescription(), keys,
                    r.getStatus().name(), r.getDecisionType() == null ? null : r.getDecisionType().name(),
                    r.getApprovedAmountCents(), r.isReturnBonuses(), comment, r.isDecisionInternal(),
                    r.getAssignedAdminId(), r.getDecidedBy(), r.getDecidedAt(), r.getSlaDueAt(),
                    slaBreached, r.getCreatedAt(), r.getUpdatedAt());
        }
    }
}
