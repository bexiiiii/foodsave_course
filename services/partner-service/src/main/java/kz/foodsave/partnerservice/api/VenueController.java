package kz.foodsave.partnerservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import kz.foodsave.partnerservice.api.dto.VenueDtos;
import kz.foodsave.partnerservice.application.VenueService;
import kz.foodsave.partnerservice.domain.Partner;
import kz.foodsave.partnerservice.grpc.DashboardGrpcClients;
import kz.foodsave.proto.user.GetUserRequest;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.security.SecurityUtils;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

@RestController
@RequestMapping("/api/v1/partners")
@Tag(name = "Venues", description = "Заведения для покупателя: список, карта, карточка, «поделиться»")
public class VenueController {

    private static final int DEFAULT_RADIUS = 5000;

    private final VenueService venues;
    private final DashboardGrpcClients grpc;

    public VenueController(VenueService venues, DashboardGrpcClients grpc) {
        this.venues = venues;
        this.grpc = grpc;
    }

    @Operation(summary = "Заведения рядом — для вкладок «Список» и «Карта»",
            description = """
                    Все активные заведения в радиусе, ближние первыми — в том числе закрытые сейчас
                    и те, у кого нет боксов. У каждого:
                    - availableBoxes — сколько боксов можно купить (это число на пине);
                    - openNow и openStatusText («Открыто до 22:00», «Закрыто · откроется в 08:00»);
                    - distanceMeters / distanceText («2,4 км»), mapLinks для «Маршрута», shareUrl.

                    lat + lng обязательны, если в профиле нет сохранённой точки (PUT /me/location).
                    radius — метры, по умолчанию 5000 (до 50000).
                    categories — виды заведений (bakery, cafe…), через запятую.
                    openNow=true — только открытые; withBoxes=true — только где есть боксы.
                    """)
    @GetMapping("/nearby")
    public ResponseEntity<VenueDtos.NearbyResponse> nearby(
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Double lon,
            @RequestParam(required = false) Integer radius,
            @RequestParam(required = false) List<String> categories,
            @RequestParam(required = false, defaultValue = "false") boolean openNow,
            @RequestParam(required = false, defaultValue = "false") boolean withBoxes,
            @RequestParam(required = false, defaultValue = "100") int limit) {
        Double effLat = lat;
        Double effLng = lng != null ? lng : lon;
        if (effLat == null || effLng == null) {
            var saved = savedLocation();
            if (saved == null) {
                throw new FoodSaveException("BAD_REQUEST",
                        "Передайте lat и lng — или сохраните местоположение через PUT /api/v1/me/location");
            }
            effLat = saved[0];
            effLng = saved[1];
        }
        int r = radius == null ? DEFAULT_RADIUS : Math.max(100, Math.min(radius, 50_000));
        List<String> cats = categories == null ? List.of() : categories.stream()
                .flatMap(v -> Arrays.stream(v.split(","))).map(String::trim)
                .filter(v -> !v.isEmpty()).map(String::toLowerCase).distinct().toList();
        return ResponseEntity.ok(new VenueDtos.NearbyResponse(
                venues.nearby(effLat, effLng, r, cats, openNow, withBoxes, limit), effLat, effLng, r));
    }

    @Operation(summary = "Публичная карточка заведения",
            description = """
                    Всё, что было раньше (адрес, координаты, статус), плюс то, чего экрану не хватало:
                    logoUrl, coverUrl, rating, categories, hours, openNow, openStatusText,
                    availableBoxes, minPrice, shareUrl.

                    location — точка заведения для карты приложения: нажатие на карту в карточке
                    открывает свою карту с центром в latitude/longitude и выделенным partnerId
                    (готовый mapDeepLink). Соседей на этой карте даёт GET /partners/nearby
                    с теми же lat/lng. mapLinks — внешние карты, только для кнопки «Маршрут».
                    lat и lng (необязательно) — точка покупателя: тогда придут distanceMeters
                    и distanceText («2,4 км»).
                    """)
    @GetMapping("/{id}")
    public ResponseEntity<VenueDtos.PublicPartnerResponse> profile(
            @PathVariable UUID id,
            @RequestParam(required = false) Double lat,
            @RequestParam(required = false) Double lng,
            @RequestParam(required = false) Double lon) {
        return ResponseEntity.ok(venues.profile(id, lat, lng != null ? lng : lon));
    }

    @Operation(summary = "«Поделиться» заведением",
            description = """
                    shareUrl открывается у всех: с приложением — в приложении, без него — как страница
                    заведения. WhatsApp и Telegram показывают по ней превью с логотипом и названием.
                    shareText — готовый текст для системного окна «Поделиться».
                    """)
    @GetMapping("/{id}/share")
    public ResponseEntity<VenueDtos.ShareInfo> share(@PathVariable UUID id) {
        Partner p = venues.publicPartner(id);
        var card = venues.profile(id, null, null);
        String url = venues.shareUrl(id);
        String title = p.getName() + " в FoodSave";
        String desc = card.availableBoxes() > 0
                ? "Сейчас " + card.availableBoxes() + " " + boxWord(card.availableBoxes())
                  + " со скидкой" + (card.minPrice() == null ? "" : " — от " + card.minPrice().stripTrailingZeros().toPlainString() + " ₸")
                  + ". " + (p.getAddress() == null ? "" : p.getAddress())
                : "Спасайте еду со скидкой. " + (p.getAddress() == null ? "" : p.getAddress());
        String image = SharePage.jpeg(card.coverUrl() != null ? card.coverUrl() : p.getLogoUrl());
        return ResponseEntity.ok(new VenueDtos.ShareInfo(url, "foodsave://partner/" + id, title, desc.trim(),
                image, title + "\n" + url));
    }

    static String boxWord(int n) {
        int m100 = n % 100, m10 = n % 10;
        if (m100 >= 11 && m100 <= 14) return "боксов";
        if (m10 == 1) return "бокс";
        if (m10 >= 2 && m10 <= 4) return "бокса";
        return "боксов";
    }

    /** Сохранённая точка покупателя, если он вошёл и её сохранял. */
    private double[] savedLocation() {
        var kc = SecurityUtils.currentKeycloakId().orElse(null);
        if (kc == null) return null;
        try {
            var p = grpc.user().withDeadlineAfter(2, TimeUnit.SECONDS)
                    .getPreferences(GetUserRequest.newBuilder().setUserId(kc).build());
            return p.getHasLocation() ? new double[]{p.getLatitude(), p.getLongitude()} : null;
        } catch (Exception e) {
            return null;
        }
    }
}
