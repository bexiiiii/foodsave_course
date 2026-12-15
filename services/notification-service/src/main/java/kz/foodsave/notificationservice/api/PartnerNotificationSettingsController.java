package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.notificationservice.application.PartnerSettingsService;
import kz.foodsave.notificationservice.domain.PartnerNotificationSetting;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/partners/me/notification-settings")
@Tag(name = "Partner Notification Settings")
@PreAuthorize("hasAnyRole('PARTNER','PARTNER_OWNER','PARTNER_MANAGER')")
public class PartnerNotificationSettingsController {

    private final PartnerSettingsService settings;

    public PartnerNotificationSettingsController(PartnerSettingsService settings) {
        this.settings = settings;
    }

    public record SettingRequest(
            @NotBlank String eventType, @NotBlank String channel, boolean enabled) {}

    @Operation(summary = "Матрица настроек уведомлений партнёра (событие × канал)")
    @GetMapping
    public List<PartnerNotificationSetting> matrix() {
        return settings.matrix(currentPartnerId());
    }

    @Operation(summary = "Включить/выключить уведомление по событию и каналу")
    @PutMapping
    public PartnerNotificationSetting set(@Valid @RequestBody SettingRequest req) {
        return settings.set(currentPartnerId(), req.eventType(), req.channel(), req.enabled());
    }

    private static UUID currentPartnerId() {
        return SecurityUtils.currentPartnerId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No partner_id in JWT"));
    }
}
