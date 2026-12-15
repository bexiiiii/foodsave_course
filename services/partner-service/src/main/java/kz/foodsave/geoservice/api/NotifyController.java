package kz.foodsave.geoservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.geoservice.application.NotifyService;
import kz.foodsave.geoservice.domain.NotifySubscription;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/geo/notify-me")
@Tag(name = "Notify Me (geo subscription)")
@PreAuthorize("hasRole('CUSTOMER')")
public class NotifyController {

    private final NotifyService notify;

    public NotifyController(NotifyService notify) {
        this.notify = notify;
    }

    /**
     * Радиус необязателен. Приложение присылало {@code "radiusM": null} —
     * поле было примитивом {@code int}, JSON не разбирался, и вместо зоны
     * человек видел «Не удалось сохранить уведомление». Теперь пустой радиус
     * значит «2 км», а координаты принимаются и как lat/lng.
     */
    public record SubscribeRequest(
            UUID cityId,
            @NotNull @com.fasterxml.jackson.annotation.JsonAlias({"lat"}) BigDecimal latitude,
            @NotNull @com.fasterxml.jackson.annotation.JsonAlias({"lng", "lon"}) BigDecimal longitude,
            @com.fasterxml.jackson.annotation.JsonAlias({"radius", "radiusMeters"})
            @jakarta.validation.constraints.Min(200) @jakarta.validation.constraints.Max(50000)
            Integer radiusM) {}

    @Operation(summary = "Подписаться на появление боксов в районе",
            description = """
                    Когда заведение внутри зоны выкладывает бокс, приходит пуш «Новый бокс рядом»
                    (если в настройках уведомлений включены пуши и geoPush). Не чаще одного пуша
                    на заведение раз в 3 часа.

                    radiusM — необязателен, по умолчанию 2000 м (200…50000).
                    """)
    @PostMapping
    public NotifySubscription subscribe(@Valid @RequestBody SubscribeRequest req) {
        return notify.subscribe(currentUserId(), req.cityId(), req.latitude(), req.longitude(),
                req.radiusM() == null ? 0 : req.radiusM());
    }

    @Operation(summary = "Мои гео-подписки")
    @GetMapping
    public List<NotifySubscription> mine() {
        return notify.mySubscriptions(currentUserId());
    }

    @Operation(summary = "Отписаться")
    @DeleteMapping("/{id}")
    public ResponseEntity<Void> unsubscribe(@PathVariable UUID id) {
        notify.unsubscribe(currentUserId(), id);
        return ResponseEntity.noContent().build();
    }

    private static UUID currentUserId() {
        return SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
    }
}
