package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Жалоба покупателя на бокс. Раньше такой ручки не было, и кнопка
 * «Пожаловаться» в карточке бокса всегда заканчивалась ошибкой.
 */
@RestController
@Tag(name = "Box reports", description = "Жалобы покупателей на бокс")
public class BoxReportController {

    /** Причины и их подписи для экрана выбора. */
    private static final Map<String, String> REASONS = new java.util.LinkedHashMap<>();
    static {
        REASONS.put("NOT_AS_DESCRIBED", "Состав не совпадает с описанием");
        REASONS.put("SPOILED", "Продукты испорчены");
        REASONS.put("TOO_SMALL", "Слишком мало за эту цену");
        REASONS.put("NOT_GIVEN", "Заказ не выдали");
        REASONS.put("WRONG_PHOTO", "Фото не соответствует");
        REASONS.put("RUDE_STAFF", "Грубость персонала");
        REASONS.put("OTHER", "Другое");
    }

    @PersistenceContext
    private EntityManager em;

    public record ReportRequest(
            /** Код причины из GET /api/v1/boxes/report-reasons. */
            @NotBlank @Size(max = 32) String reason,
            @Size(max = 2000) String comment,
            UUID orderId) {}

    public record ReportResponse(UUID id, UUID boxId, String reason, String reasonText,
                                 String status, Instant createdAt, String message) {}

    public record Reason(String code, String title) {}

    @Operation(summary = "Причины жалобы на бокс — для экрана выбора")
    @GetMapping("/api/v1/boxes/report-reasons")
    public List<Reason> reasons() {
        return REASONS.entrySet().stream().map(e -> new Reason(e.getKey(), e.getValue())).toList();
    }

    @Operation(summary = "Пожаловаться на бокс",
            description = """
                    reason — код из GET /api/v1/boxes/report-reasons, comment — необязательно,
                    orderId — если жалоба на полученный заказ. Повторная жалоба того же человека
                    на тот же бокс обновляет текст, а не создаёт новую.
                    """)
    @PostMapping("/api/v1/boxes/{id}/report")
    @PreAuthorize("isAuthenticated()")
    @Transactional
    public ResponseEntity<ReportResponse> report(@PathVariable UUID id, @Valid @RequestBody ReportRequest req) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "Нужно войти в аккаунт"));
        String reason = req.reason().trim().toUpperCase();
        if (!REASONS.containsKey(reason)) reason = "OTHER";
        Object partner = em.createNativeQuery("SELECT partner_id FROM boxes.boxes WHERE id = :id")
                .setParameter("id", id).getResultStream().findFirst().orElse(null);
        if (partner == null) throw new NotFoundException("Box", id.toString());

        UUID reportId = UUID.randomUUID();
        Object saved = em.createNativeQuery("""
                        INSERT INTO boxes.box_reports (id, box_id, partner_id, user_id, order_id, reason, comment)
                        VALUES (:rid, :box, :partner, :user, :order, :reason, :comment)
                        ON CONFLICT (box_id, user_id) DO UPDATE
                           SET reason = EXCLUDED.reason, comment = EXCLUDED.comment,
                               order_id = COALESCE(EXCLUDED.order_id, boxes.box_reports.order_id),
                               status = 'NEW', updated_at = now()
                        RETURNING id
                        """)
                .setParameter("rid", reportId)
                .setParameter("box", id)
                .setParameter("partner", partner instanceof UUID u ? u : UUID.fromString(partner.toString()))
                .setParameter("user", userId)
                .setParameter("order", req.orderId())
                .setParameter("reason", reason)
                .setParameter("comment", req.comment() == null || req.comment().isBlank() ? null : req.comment().trim())
                .getSingleResult();
        UUID savedId = saved instanceof UUID u ? u : UUID.fromString(saved.toString());
        return ResponseEntity.ok(new ReportResponse(savedId, id, reason, REASONS.get(reason), "NEW",
                Instant.now(), "Спасибо! Жалоба отправлена, мы разберёмся в течение суток"));
    }

    public record AdminReportRow(UUID id, UUID boxId, String boxTitle, UUID partnerId, UUID userId,
                                 UUID orderId, String reason, String reasonText, String comment,
                                 String status, Instant createdAt) {}

    @Operation(summary = "Admin: жалобы на боксы, свежие сверху")
    @GetMapping("/api/v1/admin/box-reports")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    @Transactional(readOnly = true)
    public List<AdminReportRow> adminList(@RequestParam(required = false) String status,
                                          @RequestParam(required = false) Integer limit,
                                          @RequestParam(required = false) Integer size) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("""
                        SELECT r.id, r.box_id, b.title, r.partner_id, r.user_id, r.order_id,
                               r.reason, r.comment, r.status, r.created_at
                        FROM boxes.box_reports r LEFT JOIN boxes.boxes b ON b.id = r.box_id
                        WHERE (CAST(:status AS text) IS NULL OR r.status = CAST(:status AS text))
                        ORDER BY r.created_at DESC LIMIT :limit
                        """)
                .setParameter("status", status == null || status.isBlank() ? null : status.toUpperCase())
                .setParameter("limit", Math.max(1, Math.min(limit != null ? limit : size != null ? size : 100, 500)))
                .getResultList();
        return rows.stream().map(r -> new AdminReportRow(
                uuid(r[0]), uuid(r[1]), (String) r[2], uuid(r[3]), uuid(r[4]), uuid(r[5]),
                (String) r[6], REASONS.getOrDefault((String) r[6], (String) r[6]), (String) r[7],
                (String) r[8], toInstant(r[9]))).toList();
    }

    private static UUID uuid(Object o) {
        return o == null ? null : o instanceof UUID u ? u : UUID.fromString(o.toString());
    }

    private static Instant toInstant(Object o) {
        if (o instanceof Instant i) return i;
        if (o instanceof java.time.OffsetDateTime odt) return odt.toInstant();
        if (o instanceof java.sql.Timestamp ts) return ts.toInstant();
        return null;
    }
}
