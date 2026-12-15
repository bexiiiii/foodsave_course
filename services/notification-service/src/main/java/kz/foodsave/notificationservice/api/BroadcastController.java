package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.notificationservice.application.BroadcastService;
import kz.foodsave.notificationservice.domain.Broadcast;
import kz.foodsave.notificationservice.domain.NotificationTemplate;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/notifications/broadcasts")
@Tag(name = "Notification Broadcast")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','MARKETING_MANAGER')")
public class BroadcastController {

    private final BroadcastService broadcasts;

    public BroadcastController(BroadcastService broadcasts) {
        this.broadcasts = broadcasts;
    }

    public record CreateBroadcastRequest(
            @NotBlank String templateId,
            @NotBlank String channel,
            String locale,
            String title,
            String body,
            String audience,
            String audienceParam,
            List<UUID> explicitUserIds,
            Instant scheduledAt) {}

    public record TemplateRow(String id, String locale, String channel, String title) {
        static TemplateRow from(NotificationTemplate t) {
            return new TemplateRow(t.getPk().getId(), t.getPk().getLocale(), t.getPk().getChannel(), t.getTitle());
        }
    }

    @Operation(summary = "Шаблоны рассылок для выбранного канала",
            description = "id шаблона раньше вводили руками и легко ошибались в написании. "
                    + "Список даёт готовые варианты: SMS и push заведены отдельно.")
    @GetMapping("/templates")
    public List<TemplateRow> templates(@RequestParam(defaultValue = "PUSH") String channel) {
        return broadcasts.templatesByChannel(channel).stream()
                .filter(t -> "ru".equals(t.getPk().getLocale()))
                .map(TemplateRow::from)
                .toList();
    }

    @Operation(summary = "Создать/запланировать рассылку")
    @PostMapping
    public Broadcast create(@Valid @RequestBody CreateBroadcastRequest req) {
        return broadcasts.create(req.templateId(), req.channel(), req.locale(), req.title(), req.body(),
                req.audience(), req.audienceParam(), req.explicitUserIds(), req.scheduledAt(), currentAdmin());
    }

    @Operation(summary = "История рассылок")
    @GetMapping
    public Page<Broadcast> history(Pageable pageable) {
        return broadcasts.history(pageable);
    }

    @Operation(summary = "Детали рассылки")
    @GetMapping("/{id}")
    public Broadcast get(@PathVariable UUID id) {
        return broadcasts.get(id);
    }

    @Operation(summary = "Отменить запланированную рассылку")
    @PostMapping("/{id}/cancel")
    public Broadcast cancel(@PathVariable UUID id) {
        return broadcasts.cancel(id);
    }

    private static UUID currentAdmin() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
