package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.orderservice.application.PlatformSettingsService;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Админка → «Настройки»: настройки заказов (напоминания заведению и т.п.). */
@RestController
@RequestMapping("/api/v1/admin/orders/settings")
@Tag(name = "Order platform settings (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class AdminOrderSettingsController {

    private final PlatformSettingsService settings;

    public AdminOrderSettingsController(PlatformSettingsService settings) {
        this.settings = settings;
    }

    public record ValueRequest(@NotNull Integer value) {}

    @Operation(summary = "Настройки заказов с границами и значениями по умолчанию")
    @GetMapping
    public List<PlatformSettingsService.Row> list() {
        return settings.list();
    }

    @Operation(summary = "Изменить настройку", description = "Тело: {value}. Действует со следующего прохода планировщика.")
    @PutMapping("/{key}")
    public PlatformSettingsService.Row update(@PathVariable String key, @RequestBody ValueRequest req) {
        UUID by = SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String name = SecurityUtils.currentJwt().map(AdminOrderSettingsController::actorName).orElse(null);
        return settings.update(key, req.value(), by, name);
    }

    static String actorName(Jwt jwt) {
        String name = jwt.getClaimAsString("name");
        if (name != null && !name.isBlank()) return name;
        String email = jwt.getClaimAsString("email");
        if (email != null && !email.isBlank()) return email;
        return jwt.getClaimAsString("preferred_username");
    }
}
