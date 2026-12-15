package kz.foodsave.notificationservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.notificationservice.application.DeviceRegistry;
import kz.foodsave.notificationservice.domain.UserDevice;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api/v1/notifications/devices")
@Tag(name = "Push devices", description = "FCM device registration for mobile and web clients")
public class DeviceController {

    private final DeviceRegistry registry;

    public DeviceController(DeviceRegistry registry) {
        this.registry = registry;
    }

    public record RegisterRequest(
            @NotBlank String fcmToken,
            String locale,
            @NotNull String platform,
            String appContext,      // CUSTOMER | PARTNER_PRO | ADMIN (default CUSTOMER)
            // Необязательно, для аналитики установок. installId — постоянный id установки
            // (UUID, созданный приложением при первом запуске и хранимый до удаления):
            // по нему смена токена отличается от второго телефона.
            String installId,      // обрезается до 128
            String appVersion,     // до 32
            String osVersion       // до 32
    ) {}

    public record DeviceResponse(UUID id, String platform, String locale, String appContext) {}

    @Operation(summary = "Register / refresh user FCM device token (with app context routing)",
            description = "Вызывать при каждом запуске приложения под аккаунтом: обновляет last_seen_at "
                    + "(«открывали приложение»). installId/appVersion/osVersion необязательны.")
    @PostMapping
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<DeviceResponse> register(@Valid @RequestBody RegisterRequest req) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
        requireRoleFor(req.appContext());
        UserDevice d = registry.register(userId, req.fcmToken(), req.locale(), req.platform(), req.appContext(),
                new DeviceRegistry.ClientInfo(req.installId(), req.appVersion(), req.osVersion()));
        return ResponseEntity.ok(new DeviceResponse(d.getId(), d.getPlatform(), d.getLocale(), d.getAppContext()));
    }

    /**
     * Контекст устройства решает, какие пуши на него уйдут. Без проверки любой
     * покупатель мог бы назвать свой телефон «ADMIN» и получать оповещения
     * админки с данными других людей — поэтому контекст должен совпадать с ролью.
     */
    private static void requireRoleFor(String appContext) {
        String ctx = appContext == null ? "CUSTOMER" : appContext.trim().toUpperCase(java.util.Locale.ROOT);
        boolean allowed = switch (ctx) {
            case "ADMIN" -> SecurityUtils.hasRole("ADMIN") || SecurityUtils.hasRole("SUPER_ADMIN")
                    || SecurityUtils.hasRole("SUPPORT_MANAGER");
            case "PARTNER_PRO", "PARTNER" -> SecurityUtils.hasRole("PARTNER") || SecurityUtils.hasRole("PARTNER_STAFF")
                    || SecurityUtils.hasRole("PARTNER_OWNER") || SecurityUtils.hasRole("PARTNER_MANAGER");
            default -> true;
        };
        if (!allowed) {
            throw new FoodSaveException("FORBIDDEN", "Нет прав на этот тип устройства");
        }
    }

    public record UnregisterRequest(@NotBlank String fcmToken) {}

    @Operation(summary = "Выход из аккаунта: телефон больше не получает пуши этого пользователя")
    @PostMapping("/unregister")
    @PreAuthorize("isAuthenticated()")
    public ResponseEntity<Void> unregister(@Valid @RequestBody UnregisterRequest req) {
        UUID userId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT principal"));
        registry.unregister(userId, req.fcmToken());
        return ResponseEntity.noContent().build();
    }
}
