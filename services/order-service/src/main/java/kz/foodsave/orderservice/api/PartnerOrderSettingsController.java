package kz.foodsave.orderservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.orderservice.application.PlatformSettingsService;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/** Кабинет заведения показывает актуальные значения из админки (например, «Скоро выдача — за 2 часа»). */
@RestController
@RequestMapping("/api/v1/orders/settings")
@Tag(name = "Order settings (Partner)")
public class PartnerOrderSettingsController {

    private final PlatformSettingsService settings;

    public PartnerOrderSettingsController(PlatformSettingsService settings) {
        this.settings = settings;
    }

    public record PartnerSettings(int pickupSoonMinutes) {}

    @Operation(summary = "Настройки заказов, которые видит заведение")
    @GetMapping("/partner")
    @PreAuthorize("isAuthenticated()")
    public PartnerSettings partner() {
        return new PartnerSettings(settings.partnerPickupSoonMinutes());
    }
}
