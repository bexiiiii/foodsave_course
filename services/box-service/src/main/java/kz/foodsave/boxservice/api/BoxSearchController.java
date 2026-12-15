package kz.foodsave.boxservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.boxservice.api.dto.BoxDtos;
import kz.foodsave.boxservice.application.BoxEnricher;
import kz.foodsave.boxservice.application.BoxSearchService;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.grpc.UserPrefsClient;
import kz.foodsave.proto.user.UserPreferencesResponse;
import kz.foodsave.shared.domain.pagination.Cursor;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/**
 * §15.9 — поиск + фильтры + keyset cursor pagination.
 *
 * <p>Курсор передаётся клиентом без изменения, бэк декодит base64.
 * При смене {@code sort} курсор инвалиден (фронт сбрасывает).</p>
 */
@RestController
@RequestMapping("/api/v1/boxes")
@Tag(name = "Box search")
public class BoxSearchController {

    /** Радиус «рядом», если его не прислали и в предпочтениях он не задан. */
    private static final int DEFAULT_NEARBY_RADIUS = 5000;

    private final BoxSearchService search;
    private final BoxEnricher enricher;
    private final UserPrefsClient prefs;
    private final kz.foodsave.boxservice.domain.BoxRepository boxes;

    public BoxSearchController(BoxSearchService search, BoxEnricher enricher, UserPrefsClient prefs,
                               kz.foodsave.boxservice.domain.BoxRepository boxes) {
        this.boxes = boxes;
        this.search = search;
        this.enricher = enricher;
        this.prefs = prefs;
    }

    public record SearchResponse(List<BoxDtos.BoxResponse> items,
                                 String nextCursor,
                                 boolean hasMore,
                                 /** Какие фильтры реально применились — удобно показать чипсы «Мои предпочтения». */
                                 Applied applied) {}

    public record Applied(Double lat, Double lon, Integer radius, String sort,
                          List<String> categories, List<String> dietary,
                          boolean personalized, boolean locationFromProfile) {}

    @Operation(summary = "Поиск + фильтры по боксам. Keyset cursor pagination.",
            description = """
                    Все фильтры необязательны и складываются через И.

                    - categories — чипсы главного экрана: и виды заведений (bakery, cafe…), и категории
                      блюд (dessert, ready…). Бокс подходит, если подходит его заведение ИЛИ он сам.
                    - foodCategories — только категории блюд.
                    - dietary — vegan, vegetarian, halal, lactose_free, gluten_free (любой из).
                    - priceMin / priceMax / discountMin, pickupWindow=now|today|tomorrow, openNow=true.
                    - lat + lon (или lng) + radius — «рядом». Если координат нет, а вход выполнен
                      и в профиле сохранена точка (PUT /me/location), берётся она.
                    - forMe=true — «под себя»: к запросу добавляются предпочтения из
                      PUT /users/me/preferences (диета, любимые категории, макс. расстояние).
                    - sort = RECENT | DISTANCE | PRICE | DISCOUNT | RECOMMENDED (регистр не важен,
                      есть синонимы new, near, cheap, for_you). По умолчанию — RECOMMENDED
                      (Next Best Offer: близость + скидка + дефицит + спрос), если известна точка.

                    Боксы закрытых сейчас заведений в выдаче остаются с partnerOpenNow=false.
                    """)
    @GetMapping("/search")
    public ResponseEntity<SearchResponse> search(
            @RequestParam(required = false) String q,
            @RequestParam(required = false) List<String> categories,
            @RequestParam(required = false) List<String> foodCategories,
            @RequestParam(required = false) BigDecimal priceMin,
            @RequestParam(required = false) BigDecimal priceMax,
            @RequestParam(required = false) BigDecimal discountMin,
            @RequestParam(required = false) String pickupWindow,
            @RequestParam(required = false) List<String> dietary,
            @RequestParam(required = false) Boolean openNow,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Integer radius,
            @RequestParam(required = false) String sort,
            @RequestParam(required = false) Boolean forMe,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) Integer size,
            @RequestParam(required = false) Integer maxLeft,
            @RequestParam(required = false) List<UUID> partners) {
        Double effLat = lat;
        Double effLon = lon != null ? lon : lng;
        Integer effRadius = radius;
        List<String> effCategories = clean(categories);
        List<String> effDietary = clean(dietary);
        boolean personalized = Boolean.TRUE.equals(forMe);
        boolean fromProfile = false;

        // Предпочтения нужны, только если просят «под себя» или нет своей точки.
        Optional<UserPreferencesResponse> p = (personalized || effLat == null || effLon == null)
                ? SecurityUtils.currentKeycloakId().flatMap(prefs::of)
                : Optional.empty();
        if ((effLat == null || effLon == null) && p.isPresent() && p.get().getHasLocation()
                && (effRadius != null || personalized)) {
            effLat = p.get().getLatitude();
            effLon = p.get().getLongitude();
            fromProfile = true;
        }
        if (personalized && p.isPresent()) {
            UserPreferencesResponse pr = p.get();
            if (effDietary.isEmpty()) effDietary = List.copyOf(pr.getDietaryList());
            if (effCategories.isEmpty()) effCategories = List.copyOf(pr.getCategoriesList());
            if (effRadius == null && pr.getMaxDistanceM() > 0) effRadius = pr.getMaxDistanceM();
        }
        if (effLat != null && effLon != null && effRadius == null && personalized) {
            effRadius = DEFAULT_NEARBY_RADIUS;
        }

        BoxSearchService.Sort s = parseSort(sort, effLat != null && effLon != null);
        Cursor.Page<Box> page = search.search(new BoxSearchService.SearchInput(
                q, effCategories, priceMin, priceMax, discountMin,
                pickupWindow, effDietary, openNow,
                effLat, effLon, effRadius, s, cursor, size, clean(foodCategories),
                maxLeft == null ? null : Math.max(1, Math.min(maxLeft, 50)),
                // Список любимых мест приходит от приложения; длинный обрезаем.
                partners == null ? null : partners.stream().limit(200).toList()));
        return ResponseEntity.ok(new SearchResponse(
                enricher.toCustomerResponses(page.items(), effLat, effLon),
                page.nextCursor(), page.hasMore(),
                new Applied(effLat, effLon, effRadius, s.name(), effCategories, effDietary,
                        personalized, fromProfile)));
    }

    @Operation(
            summary = "Динамические фасеты под текущую гео-область (категории/цена/скидка/dietary)",
            description = """
                    categories — всё вместе (как раньше), establishmentCategories — виды заведений,
                    dishCategories — категории блюд. У каждого значения kind и count.
                    sorts и pickupWindows — допустимые значения для /boxes/search.
                    """,
            tags = "Filters"
    )
    @GetMapping("/filters")
    public ResponseEntity<BoxSearchService.Facets> filters(
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Integer radius) {
        Double effLon = lon != null ? lon : lng;
        return ResponseEntity.ok(search.facets(lat, effLon, lat != null && effLon != null ? radius : null));
    }

    @Operation(
            summary = "Похожие боксы для карточки бокса («Вам может понравиться»)",
            description = """
                    Сначала боксы тех же категорий блюд рядом, затем остальные рекомендуемые.
                    Сам бокс исключён, от одного заведения — не больше двух, только доступные сейчас.
                    lat/lon — точка покупателя (без неё — свежие).
                    """,
            tags = "Search"
    )
    @GetMapping("/{id}/recommendations")
    public ResponseEntity<List<BoxDtos.BoxResponse>> recommendations(
            @org.springframework.web.bind.annotation.PathVariable UUID id,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) Double lng,
            @RequestParam(defaultValue = "10") int limit) {
        Double effLon = lon != null ? lon : lng;
        int max = Math.max(1, Math.min(limit, 20));
        List<String> cats = boxes.findById(id).map(b -> b.getFoodCategories() == null
                ? List.<String>of() : List.copyOf(b.getFoodCategories())).orElse(List.of());
        BoxSearchService.Sort sort = parseSort(null, lat != null && effLon != null);
        java.util.LinkedHashMap<UUID, kz.foodsave.boxservice.domain.Box> picked = new java.util.LinkedHashMap<>();
        java.util.Map<UUID, Integer> perPartner = new java.util.HashMap<>();
        java.util.function.Consumer<List<kz.foodsave.boxservice.domain.Box>> take = list -> {
            for (var b : list) {
                if (picked.size() >= max) return;
                if (b.getId().equals(id) || picked.containsKey(b.getId())) continue;
                int n = perPartner.merge(b.getPartnerId(), 1, Integer::sum);
                if (n > 2) continue;
                picked.put(b.getId(), b);
            }
        };
        if (!cats.isEmpty()) {
            take.accept(search.search(new BoxSearchService.SearchInput(null, List.of(), null, null, null, null,
                    List.of(), null, lat, effLon, null, sort, null, 50, cats)).items());
        }
        if (picked.size() < max) {
            take.accept(search.search(new BoxSearchService.SearchInput(null, List.of(), null, null, null, null,
                    List.of(), null, lat, effLon, null, sort, null, 50, List.of())).items());
        }
        return ResponseEntity.ok(enricher.toCustomerResponses(List.copyOf(picked.values()), lat, effLon));
    }

    /** Приложение присылает sort в разном регистре и словами — принимаем всё разумное. */
    static BoxSearchService.Sort parseSort(String raw, boolean hasLocation) {
        if (raw == null || raw.isBlank()) {
            // Next Best Offer по умолчанию, когда точка известна: тот же приоритет
            // близости, что у DISTANCE, плюс скидка/дефицит/спрос как тай-брейк —
            // а не голая дистанция без учёта, что вообще стоит показать первым.
            return hasLocation ? BoxSearchService.Sort.RECOMMENDED : BoxSearchService.Sort.RECENT;
        }
        return switch (raw.trim().toLowerCase().replace("-", "_")) {
            case "distance", "near", "nearest", "nearby", "closest" ->
                    hasLocation ? BoxSearchService.Sort.DISTANCE : BoxSearchService.Sort.RECENT;
            case "recommended", "for_you", "best", "nbo" ->
                    hasLocation ? BoxSearchService.Sort.RECOMMENDED : BoxSearchService.Sort.RECENT;
            case "price", "cheap", "cheapest", "price_asc" -> BoxSearchService.Sort.PRICE;
            case "discount", "best_discount", "discount_desc" -> BoxSearchService.Sort.DISCOUNT;
            default -> BoxSearchService.Sort.RECENT;
        };
    }

    private static List<String> clean(List<String> values) {
        if (values == null) return List.of();
        return values.stream()
                .flatMap(v -> java.util.Arrays.stream(v.split(",")))
                .map(String::trim)
                .filter(v -> !v.isEmpty())
                .map(String::toLowerCase)
                .distinct()
                .toList();
    }
}
