package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import kz.foodsave.partnerservice.api.dto.PartnerDtos;
import kz.foodsave.partnerservice.application.PartnerService;
import kz.foodsave.partnerservice.application.AvailabilityService;
import kz.foodsave.partnerservice.domain.PartnerStatus;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/partners")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
@Tag(name = "Partners (Admin)")
public class PartnerAdminController {

    private final PartnerService partners;
    private final AvailabilityService availability;
    private final UserContacts contacts;

    public PartnerAdminController(PartnerService partners, AvailabilityService availability,
                                  UserContacts contacts) {
        this.partners = partners;
        this.availability = availability;
        this.contacts = contacts;
    }

    private PartnerDtos.AdminPartnerResponse view(kz.foodsave.partnerservice.domain.Partner p) {
        return PartnerDtos.AdminPartnerResponse.from(p, partners.categorySlugOf(p));
    }

    @Operation(summary = "Завести заведение вручную",
            description = "Когда заведение подключают офлайн: менеджер заводит карточку сам, "
                    + "а владельца привязывают позже через Keycloak.")
    @PostMapping
    public ResponseEntity<PartnerDtos.AdminPartnerResponse> create(
            @Valid @RequestBody PartnerDtos.AdminCreateRequest req) {
        if ((req.openingTime() == null) != (req.closingTime() == null)) {
            throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                    "Opening and closing times must be provided together");
        }
        var partner = partners.createByAdmin(req);
        if (req.openingTime() != null) {
            availability.copyToAllDays(partner.getId(), true, req.openingTime(), req.closingTime());
        }
        return ResponseEntity.ok(view(partner));
    }

    @Operation(summary = "Карточка заведения",
            description = "Вместе со slug категории и владельцем: email берётся из карточки, "
                    + "а если его там нет — из user-service.")
    @GetMapping("/{id}")
    public ResponseEntity<PartnerDtos.AdminPartnerResponse> get(@PathVariable UUID id) {
        var partner = partners.byId(id);
        var owner = contacts.byKeycloakIds(java.util.List.of(partner.getKeycloakUserId()))
                .get(String.valueOf(partner.getKeycloakUserId()));
        String email = partner.getOwnerEmail();
        String name = null;
        if (owner != null) {
            if (email == null && !owner.getEmail().isBlank()) email = owner.getEmail();
            String full = (owner.getFirstName() + " " + owner.getLastName()).trim();
            if (!full.isBlank()) name = full;
        }
        return ResponseEntity.ok(PartnerDtos.AdminPartnerResponse.from(
                partner, partners.categorySlugOf(partner), email, name));
    }

    @Operation(summary = "Изменить карточку заведения")
    @PutMapping("/{id}")
    public ResponseEntity<PartnerDtos.AdminPartnerResponse> update(
            @PathVariable UUID id, @Valid @RequestBody PartnerDtos.UpdateRequest req) {
        return ResponseEntity.ok(view(partners.updateById(id, req)));
    }

    @Operation(summary = "Привязать владельца",
            description = "Владелец заводится в auth-service (POST /api/v1/admin/partner-owners "
                    + "с partnerId), потом привязывается здесь. Повтор с тем же аккаунтом безопасен.")
    @PutMapping("/{id}/owner")
    public ResponseEntity<PartnerDtos.AdminPartnerResponse> attachOwner(
            @PathVariable UUID id, @Valid @RequestBody PartnerDtos.AttachOwnerRequest req) {
        return ResponseEntity.ok(view(partners.attachOwner(id, req.keycloakUserId(), req.email())));
    }

    @Operation(summary = "Часы работы по дням недели (1 — пн, 7 — вс)")
    @GetMapping("/{id}/hours")
    public ResponseEntity<java.util.List<PartnerDtos.DayHours>> hours(@PathVariable UUID id) {
        partners.byId(id);
        return ResponseEntity.ok(availability.hoursOf(id).stream().map(PartnerDtos.DayHours::from).toList());
    }

    @Operation(summary = "Задать часы работы",
            description = "Передаются только меняющиеся дни. У рабочего дня обязательны оба времени.")
    @PutMapping("/{id}/hours")
    public ResponseEntity<java.util.List<PartnerDtos.DayHours>> setHours(
            @PathVariable UUID id, @Valid @RequestBody PartnerDtos.HoursUpdateRequest req) {
        partners.byId(id);
        var before = hoursSnapshot(availability.hoursOf(id));
        for (PartnerDtos.DayHours day : req.days()) {
            if (day.working() && (day.openTime() == null || day.closeTime() == null)) {
                throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                        "Working day " + day.dayOfWeek() + " needs opening and closing time");
            }
        }
        for (PartnerDtos.DayHours day : req.days()) {
            availability.setHours(id, day.dayOfWeek(), day.working(),
                    day.working() ? day.openTime() : null, day.working() ? day.closeTime() : null);
        }
        var after = availability.hoursOf(id);
        partners.recordChange("PARTNER_HOURS_UPDATE", id, before, hoursSnapshot(after));
        return ResponseEntity.ok(after.stream().map(PartnerDtos.DayHours::from).toList());
    }

    private static final String[] DAY_KEYS = {"mon", "tue", "wed", "thu", "fri", "sat", "sun"};

    /** Часы для журнала: {"mon": "09:00–21:00", "sun": "выходной"}. */
    private static java.util.Map<String, Object> hoursSnapshot(
            java.util.List<kz.foodsave.partnerservice.domain.PartnerHours> hours) {
        java.util.Map<String, Object> m = new java.util.LinkedHashMap<>();
        for (var h : hours) {
            int d = h.getDayOfWeek();
            if (d < 1 || d > 7) continue;
            m.put(DAY_KEYS[d - 1], !h.isWorking() ? "выходной"
                    : hm(h.getOpenTime()) + "–" + hm(h.getCloseTime()));
        }
        return m;
    }

    private static String hm(java.time.LocalTime t) {
        return t == null ? "—" : String.format("%02d:%02d", t.getHour(), t.getMinute());
    }

    @Operation(summary = "Что делали с заведением",
            description = "История действий администраторов по заведению, новые сверху: одобрения, "
                    + "блокировки, правки карточки и часов, документы. beforeData / afterData — "
                    + "JSON-объекты «было» и «стало» (у правок — только изменившиеся поля) или null. "
                    + "limit — сколько записей, по умолчанию 100, не больше 500.")
    @GetMapping("/{id}/audit")
    public ResponseEntity<java.util.List<PartnerDtos.AuditEntry>> audit(
            @PathVariable UUID id, @RequestParam(defaultValue = "100") int limit) {
        return ResponseEntity.ok(partners.auditEntriesOf(id, limit));
    }

    @Operation(summary = "Список заведений",
            description = "Все фильтры необязательны. status — один статус или несколько через запятую "
                    + "(PENDING,SUSPENDED); без него — все статусы. q ищет по названию, FoodSave ID и адресу "
                    + "без учёта регистра. categorySlug — основная категория или одна из дополнительных. "
                    + "Без sort — сначала новые.")
    @GetMapping
    public ResponseEntity<Page<PartnerDtos.AdminPartnerRow>> list(
            @RequestParam(required = false) String status,
            @RequestParam(required = false) String q,
            @RequestParam(required = false) UUID cityId,
            @RequestParam(required = false) String categorySlug,
            Pageable pageable) {
        var page = partners.searchForAdmin(parseStatuses(status), q, cityId, categorySlug, pageable);
        var categories = partners.categoriesOf(page.getContent());
        var cities = partners.cityNamesOf(page.getContent());
        return ResponseEntity.ok(page.map(p -> PartnerDtos.AdminPartnerRow.from(p,
                p.getCategoryId() == null ? null : categories.get(p.getCategoryId()),
                cities.get(p.getCityId()))));
    }

    static java.util.Set<PartnerStatus> parseStatuses(String raw) {
        java.util.Set<PartnerStatus> out = java.util.EnumSet.noneOf(PartnerStatus.class);
        if (raw == null || raw.isBlank()) return out;
        for (String part : raw.split(",")) {
            String s = part.trim();
            if (s.isEmpty()) continue;
            try {
                out.add(PartnerStatus.valueOf(s.toUpperCase(java.util.Locale.ROOT)));
            } catch (IllegalArgumentException e) {
                throw new kz.foodsave.shared.domain.exception.FoodSaveException("BAD_REQUEST",
                        "Unknown partner status: " + s);
            }
        }
        return out;
    }

    @PutMapping("/{id}/approve")
    public ResponseEntity<PartnerDtos.PartnerResponse> approve(@PathVariable UUID id) {
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(partners.approve(id)));
    }

    @PutMapping("/{id}/reject")
    public ResponseEntity<PartnerDtos.PartnerResponse> reject(
            @PathVariable UUID id, @Valid @RequestBody PartnerDtos.ModerationRequest req) {
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(partners.reject(id, req.reason())));
    }

    @Operation(summary = "Заблокировать заведение",
            description = "Тело необязательно: {\"reason\": \"...\"} — причина сохраняется в аудите.")
    @PutMapping("/{id}/suspend")
    public ResponseEntity<PartnerDtos.PartnerResponse> suspend(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) PartnerDtos.ModerationRequest req) {
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(
                partners.suspend(id, req == null ? null : req.reason())));
    }

    @Operation(summary = "Снять блокировку",
            description = "Только для SUSPENDED: заведение снова ACTIVE. PARTNER_APPROVED повторно не "
                    + "публикуется. Тело необязательно: {\"reason\": \"...\"} — в аудит. "
                    + "Не SUSPENDED — 409.")
    @PutMapping("/{id}/resume")
    public ResponseEntity<PartnerDtos.PartnerResponse> resume(
            @PathVariable UUID id,
            @Valid @RequestBody(required = false) PartnerDtos.ModerationRequest req) {
        return ResponseEntity.ok(PartnerDtos.PartnerResponse.from(
                partners.resume(id, req == null ? null : req.reason())));
    }
}
