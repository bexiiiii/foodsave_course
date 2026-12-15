package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import kz.foodsave.userservice.domain.NotificationPreferences;
import kz.foodsave.userservice.domain.NotificationPreferencesRepository;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.domain.UserFavorite;
import kz.foodsave.userservice.domain.UserFavoriteRepository;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.LocalTime;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping({"/api/v1/users/me", "/api/v1/me"})
@Tag(name = "User Preferences & Favorites")
@PreAuthorize("isAuthenticated()")
public class UserPreferencesController {

    private final kz.foodsave.userservice.application.UserService users;
    private final UserFavoriteRepository favorites;
    private final NotificationPreferencesRepository prefs;
    private final kz.foodsave.userservice.application.CityResolver cityResolver;
    private final kz.foodsave.userservice.application.PushUnsubscribePublisher unsubscribes;

    public UserPreferencesController(kz.foodsave.userservice.application.UserService users,
                                     UserFavoriteRepository favorites,
                                     NotificationPreferencesRepository prefs,
                                     kz.foodsave.userservice.application.CityResolver cityResolver,
                                     kz.foodsave.userservice.application.PushUnsubscribePublisher unsubscribes) {
        this.unsubscribes = unsubscribes;
        this.users = users;
        this.favorites = favorites;
        this.prefs = prefs;
        this.cityResolver = cityResolver;
    }

    public record FavoriteRequest(@NotNull UserFavorite.TargetType targetType,
                                  @NotNull UUID targetId) {}

    public record FavoriteResponse(UUID id, UserFavorite.TargetType targetType, UUID targetId) {
        static FavoriteResponse from(UserFavorite f) {
            return new FavoriteResponse(f.getId(), f.getTargetType(), f.getTargetId());
        }
    }

    public record PreferencesRequest(
            Boolean push, Boolean sms, Boolean email,
            Boolean geoPush, Boolean marketing,
            LocalTime quietHoursStart, LocalTime quietHoursEnd,
            Boolean favoritesPush, Boolean promoPush
    ) {}

    public record PreferencesResponse(
            boolean push, boolean sms, boolean email,
            boolean geoPush, boolean marketing,
            LocalTime quietHoursStart, LocalTime quietHoursEnd,
            boolean favoritesPush, boolean promoPush
    ) {
        static PreferencesResponse from(NotificationPreferences p) {
            return new PreferencesResponse(
                    p.isPushEnabled(), p.isSmsEnabled(), p.isEmailEnabled(),
                    p.isGeoPushEnabled(), p.legacyMarketing(),
                    p.getQuietHoursStart(), p.getQuietHoursEnd(),
                    p.isFavoritesPushEnabled(), p.isPromoPushEnabled()
            );
        }
    }

    // ────────────────────────── favorites ──────────────────────────

    // ────────────────────────── местоположение ──────────────────────────

    public record LocationResponse(java.math.BigDecimal latitude, java.math.BigDecimal longitude,
                                   String address, UUID cityId, java.time.Instant updatedAt) {}

    public record LocationRequest(
            @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.DecimalMin("-90") @jakarta.validation.constraints.DecimalMax("90")
            java.math.BigDecimal latitude,
            @jakarta.validation.constraints.NotNull
            @jakarta.validation.constraints.DecimalMin("-180") @jakarta.validation.constraints.DecimalMax("180")
            java.math.BigDecimal longitude,
            @jakarta.validation.constraints.Size(max = 500) String address,
            UUID cityId) {}

    @io.swagger.v3.oas.annotations.Operation(
            summary = "Последнее местоположение пользователя",
            description = """
                    Возвращает координаты, которые приложение сохранило последним вызовом PUT.
                    Нужны, чтобы показать «рядом с вами» сразу после запуска, не дожидаясь
                    системного запроса геолокации.

                    Если местоположение ещё ни разу не сохраняли — все поля null.
                    Координаты присылает устройство; город сервер определяет по ним сам.
                    """)
    @GetMapping("/location")
    public ResponseEntity<LocationResponse> location() {
        var account = users.byKeycloakId(SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT")));
        return ResponseEntity.ok(new LocationResponse(
                account.getLastLatitude(), account.getLastLongitude(),
                account.getLastAddress(), account.getLastCityId(), account.getLocationUpdatedAt()));
    }

    @io.swagger.v3.oas.annotations.Operation(
            summary = "Сохранить местоположение",
            description = """
                    Приложение присылает координаты устройства. Адрес и город необязательны:
                    если их не передать, сохранятся только координаты.

                    Хранится одна последняя точка, история не ведётся.
                    Для поиска заведений поблизости используйте GET /api/v1/geo/partners/nearby.
                    """)
    @PutMapping("/location")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<LocationResponse> saveLocation(
            @jakarta.validation.Valid @org.springframework.web.bind.annotation.RequestBody LocationRequest req) {
        var account = users.byKeycloakId(SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT")));
        UUID cityId = req.cityId() != null ? req.cityId()
                : cityResolver.nearest(req.latitude(), req.longitude()).orElse(null);
        account.updateLocation(req.latitude(), req.longitude(), req.address(), cityId);
        return ResponseEntity.ok(new LocationResponse(
                account.getLastLatitude(), account.getLastLongitude(),
                account.getLastAddress(), account.getLastCityId(), account.getLocationUpdatedAt()));
    }

    /** Пищевые предпочтения и радиус поиска. Экран «Предпочтения» в приложении. */
    public record TastePreferencesResponse(java.util.List<String> dietary,
                                          java.util.List<String> categories,
                                          Integer maxDistanceMeters) {}

    public record TastePreferencesRequest(java.util.List<String> dietary,
                                         java.util.List<String> categories,
                                         Integer maxDistanceMeters) {}

    /** Значения, которые понимает выдача боксов; всё остальное отклоняем. */
    private static final java.util.Set<String> DIETARY =
            java.util.Set.of("vegan", "vegetarian", "halal", "lactose_free", "gluten_free");

    @io.swagger.v3.oas.annotations.Operation(summary = "Мои предпочтения")
    @GetMapping("/preferences")
    public ResponseEntity<TastePreferencesResponse> preferences() {
        var account = users.byKeycloakId(SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT")));
        return ResponseEntity.ok(new TastePreferencesResponse(
                java.util.List.of(account.getDietaryPreferences()),
                java.util.List.of(account.getFavoriteCategories()),
                account.getMaxDistanceMeters()));
    }

    @io.swagger.v3.oas.annotations.Operation(summary = "Сохранить предпочтения")
    @PutMapping("/preferences")
    @org.springframework.transaction.annotation.Transactional
    public ResponseEntity<TastePreferencesResponse> savePreferences(
            @org.springframework.web.bind.annotation.RequestBody TastePreferencesRequest req) {
        var account = users.byKeycloakId(SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT")));
        if (req.dietary() != null) {
            java.util.List<String> unknown = req.dietary().stream()
                    .filter(value -> !DIETARY.contains(value)).toList();
            if (!unknown.isEmpty()) {
                throw new kz.foodsave.shared.domain.exception.FoodSaveException(
                        "BAD_REQUEST", "Неизвестные предпочтения: " + unknown);
            }
            account.setDietaryPreferences(req.dietary().toArray(String[]::new));
        }
        if (req.categories() != null) {
            account.setFavoriteCategories(req.categories().toArray(String[]::new));
        }
        account.setMaxDistanceMeters(req.maxDistanceMeters());
        return ResponseEntity.ok(new TastePreferencesResponse(
                java.util.List.of(account.getDietaryPreferences()),
                java.util.List.of(account.getFavoriteCategories()),
                account.getMaxDistanceMeters()));
    }

    @Operation(summary = "Список избранного")
    @GetMapping("/favorites")
    @Transactional
    public ResponseEntity<List<FavoriteResponse>> listFavorites() {
        UUID userId = currentUserId();
        return ResponseEntity.ok(favorites.findByUserIdOrderByCreatedAtDesc(userId)
                .stream().map(FavoriteResponse::from).toList());
    }

    @Operation(summary = "Добавить в избранное")
    @PostMapping("/favorites")
    @Transactional
    public ResponseEntity<FavoriteResponse> addFavorite(@Valid @RequestBody FavoriteRequest req) {
        UUID userId = currentUserId();
        UserFavorite saved = favorites.findByUserIdAndTargetTypeAndTargetId(userId, req.targetType(), req.targetId())
                .orElseGet(() -> favorites.save(new UserFavorite(userId, req.targetType(), req.targetId())));
        return ResponseEntity.ok(FavoriteResponse.from(saved));
    }

    @Operation(summary = "Удалить из избранного")
    @DeleteMapping("/favorites/{id}")
    @Transactional
    public ResponseEntity<Void> removeFavorite(@PathVariable UUID id) {
        UUID userId = currentUserId();
        UserFavorite f = favorites.findById(id)
                .orElseThrow(() -> new NotFoundException("Favorite", id.toString()));
        if (!f.getUserId().equals(userId)) {
            throw new FoodSaveException("FORBIDDEN", "Not your favorite");
        }
        favorites.delete(f);
        return ResponseEntity.noContent().build();
    }

    // ────────────────────────── notification preferences ──────────────────────────

    @Operation(summary = "Получить notification preferences", tags = "Settings")
    @GetMapping("/notification-preferences")
    @Transactional
    public ResponseEntity<PreferencesResponse> getPrefs() {
        return ResponseEntity.ok(PreferencesResponse.from(loadOrInit()));
    }

    @Operation(summary = "Обновить notification preferences", tags = "Settings",
            description = """
                    Маркетинговые пуши настраиваются по типам: favoritesPush — «Избранное»
                    (любимое заведение выставило боксы), geoPush — «Рядом» (подборка боксов
                    поблизости), promoPush — «Акции» (напоминания, возврат, рассылки). Все три
                    включены по умолчанию. push = false выключает все пуши, кроме пушей о заказе.

                    marketing — старый единый выключатель: true/false включает/выключает
                    favoritesPush и promoPush разом; в ответе он true, пока включён хотя бы один.
                    Передавать нужно только изменённые поля.
                    """)
    @PutMapping("/notification-preferences")
    @Transactional
    public ResponseEntity<PreferencesResponse> updatePrefs(@Valid @RequestBody PreferencesRequest req) {
        NotificationPreferences p = loadOrInit();
        java.util.Set<String> before = p.activeMarketingTypes();
        if (req.push() != null) p.setPushEnabled(req.push());
        if (req.sms() != null) p.setSmsEnabled(req.sms());
        if (req.email() != null) p.setEmailEnabled(req.email());
        if (req.geoPush() != null) p.setGeoPushEnabled(req.geoPush());
        if (req.marketing() != null) p.setLegacyMarketing(req.marketing());
        // Новые поля сильнее старого выключателя, если пришли вместе.
        if (req.favoritesPush() != null) p.setFavoritesPushEnabled(req.favoritesPush());
        if (req.promoPush() != null) p.setPromoPushEnabled(req.promoPush());
        if (req.quietHoursStart() != null) p.setQuietHoursStart(req.quietHoursStart());
        if (req.quietHoursEnd() != null) p.setQuietHoursEnd(req.quietHoursEnd());
        java.util.Set<String> switchedOff = new java.util.TreeSet<>(before);
        switchedOff.removeAll(p.activeMarketingTypes());
        if (!switchedOff.isEmpty()) {
            SecurityUtils.currentKeycloakId().ifPresent(id -> unsubscribes.publish(id, switchedOff));
        }
        return ResponseEntity.ok(PreferencesResponse.from(p));
    }

    @Operation(summary = "Частично обновить notification preferences", tags = "Settings")
    @PatchMapping("/notification-preferences")
    @Transactional
    public ResponseEntity<PreferencesResponse> patchPrefs(@Valid @RequestBody PreferencesRequest req) {
        return updatePrefs(req);
    }

    private NotificationPreferences loadOrInit() {
        UUID userId = currentUserId();
        return prefs.findById(userId).orElseGet(() -> prefs.save(new NotificationPreferences(userId)));
    }

    private UUID currentUserId() {
        UUID kcId = SecurityUtils.currentKeycloakId().map(UUID::fromString)
                .orElseThrow(() -> new FoodSaveException("UNAUTHENTICATED", "No JWT"));
        UserAccount u = users.byKeycloakId(kcId);
        return u.getId();
    }
}
