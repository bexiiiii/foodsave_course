package kz.foodsave.adminplatform.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.adminplatform.application.ModerationService;
import kz.foodsave.adminplatform.domain.ModerationItem;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/moderation")
@Tag(name = "Moderation Center")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class ModerationController {

    private final ModerationService moderation;

    public ModerationController(ModerationService moderation) {
        this.moderation = moderation;
    }

    public record DecisionRequest(@NotBlank String decision, String comment) {}
    public record NoteRequest(@NotBlank String note) {}
    public record AssignRequest(UUID adminId) {}

    @Operation(summary = "Очередь модерации (фильтр по типу/статусу)")
    @GetMapping
    public Page<ModerationItem> list(@RequestParam(required = false) String objectType,
                                     @RequestParam(required = false) String status,
                                     Pageable pageable) {
        return moderation.list(objectType, status, pageable);
    }

    @Operation(summary = "Счётчики очереди по типам")
    @GetMapping("/counts")
    public Map<String, Long> counts() {
        return moderation.counts();
    }

    @Operation(summary = "Назначить модератора")
    @PostMapping("/{id}/assign")
    public ModerationItem assign(@PathVariable UUID id, @RequestBody AssignRequest req) {
        UUID who = req.adminId() != null ? req.adminId() : currentAdmin();
        return moderation.assign(id, who);
    }

    @Operation(summary = "Решение (APPROVED/REJECTED/CHANGES_REQUESTED)")
    @PostMapping("/{id}/decision")
    public ModerationItem decide(@PathVariable UUID id, @Valid @RequestBody DecisionRequest req) {
        ModerationItem.Status decision;
        try {
            decision = ModerationItem.Status.valueOf(req.decision());
        } catch (IllegalArgumentException e) {
            throw new FoodSaveException("BAD_REQUEST", "Unknown decision: " + req.decision());
        }
        return moderation.decide(id, decision, req.comment(), currentAdmin());
    }

    @Operation(summary = "Внутренняя заметка")
    @PostMapping("/{id}/note")
    public ModerationItem note(@PathVariable UUID id, @Valid @RequestBody NoteRequest req) {
        return moderation.note(id, req.note());
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No admin principal"));
    }
}
