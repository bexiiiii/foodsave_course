package kz.foodsave.userservice.api;

import com.fasterxml.jackson.annotation.JsonRawValue;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.shared.domain.audit.AuditLog;
import kz.foodsave.shared.domain.audit.AuditLogRepository;
import kz.foodsave.userservice.application.UserAdminEditService;
import kz.foodsave.userservice.domain.TrustScoreLog;
import kz.foodsave.userservice.domain.TrustScoreLogRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import org.springframework.data.domain.PageRequest;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Admin: правка профиля покупателя, журнал действий над ним и рейтинг доверия.
 * Блокировка — в {@link AdminUsersController} (/block, /unblock).
 */
@RestController
@RequestMapping("/api/v1/admin/users")
@Tag(name = "Users & Sessions (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
@Validated
public class AdminUserEditController {

    private final UserAdminEditService edits;
    private final AuditLogRepository audit;
    private final TrustScoreLogRepository trust;
    private final UserAccountRepository users;

    public AdminUserEditController(UserAdminEditService edits, AuditLogRepository audit,
                                   TrustScoreLogRepository trust, UserAccountRepository users) {
        this.edits = edits;
        this.audit = audit;
        this.trust = trust;
        this.users = users;
    }

    /**
     * Поля null — не менять. Телефон приводится к +7XXXXXXXXXX. reason обязателен.
     */
    public record ProfilePatch(@Size(max = 100) String firstName, @Size(max = 100) String lastName,
                               @Size(max = 32) String phone, @Size(max = 255) String email,
                               UUID cityId, @Size(max = 5) String locale,
                               @NotBlank @Size(min = 3, max = 500) String reason) {}

    public record ProfileResult(UUID id, String foodsaveId, String firstName, String lastName, String phone,
                                String email, UUID lastCityId, String locale, Instant updatedAt) {
        static ProfileResult from(UserAccount u) {
            return new ProfileResult(u.getId(), u.getFoodsaveId(), u.getFirstName(), u.getLastName(), u.getPhone(),
                    u.getEmail(), u.getLastCityId(), u.getLocale(), u.getUpdatedAt());
        }
    }

    @Operation(summary = "Изменить профиль покупателя (имя, телефон, email, город, язык)",
            description = "Имя, телефон и email синхронизируются с Keycloak (логин). Пишется в аудит "
                    + "USER_PROFILE_UPDATE: было/стало и причина. 409 PHONE_TAKEN / EMAIL_TAKEN / ACCOUNT_EXISTS.")
    @PatchMapping("/{id}")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public ProfileResult edit(@PathVariable UUID id, @jakarta.validation.Valid @RequestBody ProfilePatch req) {
        return ProfileResult.from(edits.edit(id, new UserAdminEditService.ProfileEdit(
                req.firstName(), req.lastName(), req.phone(), req.email(), req.cityId(), req.locale(), req.reason())));
    }

    public record TrustReset(@NotBlank @Size(min = 3, max = 500) String reason, Boolean clearRestriction) {}

    public record TrustResult(UUID id, int trustScore, Instant restrictedUntil) {}

    @Operation(summary = "Сбросить рейтинг доверия к 80",
            description = "clearRestriction=true ещё и снимает ограничение броней по сроку. Пишется в историю "
                    + "рейтинга (ADMIN_RESET) и в аудит (USER_TRUST_RESET).")
    @PostMapping("/{id}/trust/reset")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public TrustResult resetTrust(@PathVariable UUID id, @jakarta.validation.Valid @RequestBody TrustReset req) {
        UserAccount u = edits.resetTrust(id, req.reason(), Boolean.TRUE.equals(req.clearRestriction()));
        return new TrustResult(u.getId(), u.getTrustScore(), u.getRestrictedUntil());
    }

    public record TrustEvent(UUID id, UUID orderId, int delta, String reason, int scoreAfter, Instant createdAt) {
        static TrustEvent from(TrustScoreLog l) {
            return new TrustEvent(l.getId(), l.getOrderId(), l.getDelta(), l.getReason(), l.getScoreAfter(), l.getCreatedAt());
        }
    }

    @Operation(summary = "История рейтинга доверия (до 100 последних событий)")
    @GetMapping("/{id}/trust")
    @Transactional(readOnly = true)
    public List<TrustEvent> trustHistory(@PathVariable UUID id) {
        UserAccount u = edits.find(id);
        return trust.findByUserIdOrderByCreatedAtDesc(u.getKeycloakId(), PageRequest.of(0, 100))
                .map(TrustEvent::from).getContent();
    }

    /** before/after — JSON-объекты состояния; actorName — имя, если исполнитель есть в users. */
    public record AuditEntry(UUID id, UUID actorUserId, String actorName, String actorRole, String action,
                             @JsonRawValue String before, @JsonRawValue String after,
                             boolean success, Instant createdAt) {}

    @Operation(summary = "Журнал действий администраторов над покупателем",
            description = "users.audit_log по учётной записи, новые сверху (до 50): блокировки, правки профиля, "
                    + "сброс доверия, заметки.")
    @GetMapping("/{id}/audit")
    @Transactional(readOnly = true)
    public List<AuditEntry> audit(@PathVariable UUID id) {
        UserAccount u = edits.find(id);
        List<AuditLog> rows = new java.util.ArrayList<>(audit.findTop50ByResourceIdOrderByCreatedAtDesc(u.getId()));
        if (!u.getKeycloakId().equals(u.getId())) {
            rows.addAll(audit.findTop50ByResourceIdOrderByCreatedAtDesc(u.getKeycloakId()));
            rows.sort((a, b) -> b.getCreatedAt().compareTo(a.getCreatedAt()));
        }
        Set<UUID> actors = new LinkedHashSet<>();
        for (AuditLog a : rows) if (a.getActorUserId() != null) actors.add(a.getActorUserId());
        Map<UUID, String> names = new HashMap<>();
        if (!actors.isEmpty()) {
            for (UserAccount x : users.findByKeycloakIdIn(actors)) {
                String n = ((x.getFirstName() == null ? "" : x.getFirstName()) + " "
                        + (x.getLastName() == null ? "" : x.getLastName())).trim();
                if (n.isEmpty()) n = x.getEmail();
                if (n != null && !n.isBlank()) names.put(x.getKeycloakId(), n);
            }
        }
        return rows.stream().limit(50).map(a -> new AuditEntry(a.getId(), a.getActorUserId(),
                a.getActorUserId() == null ? null : names.get(a.getActorUserId()), a.getActorRole(), a.getAction(),
                rawJson(a.getBeforeData()), rawJson(a.getAfterData()), a.isSuccess(), a.getCreatedAt())).toList();
    }

    /** В колонке может лежать не JSON-объект — тогда отдаём строкой, чтобы не сломать ответ. */
    private static String rawJson(String v) {
        if (v == null || v.isBlank()) return null;
        String t = v.trim();
        if (t.startsWith("{") || t.startsWith("[")) return t;
        return "{\"value\":" + kz.foodsave.userservice.application.UserAdminEditService.quote(t) + "}";
    }
}
