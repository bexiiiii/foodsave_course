package kz.foodsave.boxservice.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import com.fasterxml.jackson.annotation.JsonAlias;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kz.foodsave.boxservice.domain.Box;
import kz.foodsave.boxservice.domain.BoxItem;
import kz.foodsave.boxservice.domain.BoxStatus;
import kz.foodsave.boxservice.domain.PricingMode;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public final class BoxDtos {
    private BoxDtos() {}

    public record BoxItemRequest(
            @Schema(description = "Позиция меню. Не передан — позиция вписана руками "
                    + "(заведение без кассовой системы).")
            UUID menuItemId,
            // Older admin screens sent name/price. Keep them compatible with
            // the immutable snapshot fields used by orders and receipts.
            @JsonAlias({"name", "title"}) @NotBlank @Size(max = 255) String nameSnapshot,
            @JsonAlias({"price", "unitPrice"}) @NotNull @DecimalMin("0.00") BigDecimal priceSnapshot,
            @Positive int quantity
    ) {}

    public record CreateBoxRequest(
            @NotBlank @Size(max = 255) String title,
            @Size(max = 2000) String description,
            @NotNull @DecimalMin("0.00") BigDecimal price,
            @PositiveOrZero int quantity,
            @NotNull Instant pickupWindowStart,
            @NotNull Instant pickupWindowEnd,
            PricingMode pricingMode,
            @DecimalMin("0.00") BigDecimal discountPercent,
            @Size(max = 500) String imageUrl,
            List<@jakarta.validation.Valid BoxItemRequest> items,
            @Size(max = 10) List<@NotBlank @Size(max = 500) String> imageUrls,
            @Schema(description = "Категории блюд из GET /catalog/categories?kind=DISH: pastry, dessert, ready…")
            @Size(max = 5) List<@NotBlank @Size(max = 100) String> foodCategories,
            @Schema(description = "vegan, vegetarian, halal, lactose_free, gluten_free")
            @Size(max = 5) List<@NotBlank @Size(max = 32) String> dietaryTags,
            @Schema(description = "Цена без скидки (зачёркнутая в карточке). В режиме PERCENTAGE — "
                    + "база для расчёта цены, если передана; иначе база — сумма состава.")
            @DecimalMin("0.00") BigDecimal originalPrice,
            @Schema(description = "true — бокс создаётся скрытым (не в продаже до проверки) и без пуша подписчикам. "
                    + "Не передан — сразу в продаже.")
            Boolean hidden
    ) {
        public CreateBoxRequest(String title, String description, BigDecimal price, int quantity,
                                Instant pickupWindowStart, Instant pickupWindowEnd, PricingMode pricingMode,
                                BigDecimal discountPercent, String imageUrl, List<BoxItemRequest> items,
                                List<String> imageUrls) {
            this(title, description, price, quantity, pickupWindowStart, pickupWindowEnd, pricingMode,
                    discountPercent, imageUrl, items, imageUrls, null, null, null, null);
        }
    }

    public record UpdateBoxRequest(
            @Schema(description = "Состав бокса из меню. Передан — заменяет прежний целиком, "
                    + "не передан — состав остаётся как был.")
            List<@jakarta.validation.Valid BoxItemRequest> items,
            @Size(max = 255) String title,
            @Size(max = 2000) String description,
            @DecimalMin("0.00") BigDecimal price,
            @PositiveOrZero Integer quantity,
            Instant pickupWindowStart,
            Instant pickupWindowEnd,
            @DecimalMin("0.00") BigDecimal discountPercent,
            @Size(max = 500) String imageUrl,
            @Size(max = 10) List<@NotBlank @Size(max = 500) String> imageUrls,
            @Size(max = 5) List<@NotBlank @Size(max = 100) String> foodCategories,
            @Size(max = 5) List<@NotBlank @Size(max = 32) String> dietaryTags,
            @Schema(description = "Сменить режим цены. Не передан — режим остаётся прежним.")
            PricingMode pricingMode,
            @Schema(description = "Цена без скидки. Не передана — не менять, 0 — убрать.")
            @DecimalMin("0.00") BigDecimal originalPrice
    ) {
        public UpdateBoxRequest(List<BoxItemRequest> items, String title, String description, BigDecimal price,
                                Integer quantity, Instant pickupWindowStart, Instant pickupWindowEnd,
                                BigDecimal discountPercent, String imageUrl, List<String> imageUrls,
                                List<String> foodCategories, List<String> dietaryTags) {
            this(items, title, description, price, quantity, pickupWindowStart, pickupWindowEnd,
                    discountPercent, imageUrl, imageUrls, foodCategories, dietaryTags, null, null);
        }
    }

    public record QuantityPatchRequest(
            @NotNull Integer quantityAvailable
    ) {}

    public record BoxItemResponse(
            UUID id,
            UUID menuItemId,
            String nameSnapshot,
            BigDecimal priceSnapshot,
            int quantity
    ) {
        static BoxItemResponse from(BoxItem i) {
            return new BoxItemResponse(i.getId(), i.getMenuItemId(), i.getNameSnapshot(),
                    i.getPriceSnapshot(), i.getQuantity());
        }
    }

    /**
     * Где забирать. Нажатие на карту в карточке бокса открывает карту самого
     * приложения: центр — latitude/longitude, выделить — partnerId
     * (mapDeepLink собран готовым). mapLinks — только для кнопки «Маршрут»,
     * если навигацию решите отдать внешнему приложению.
     */
    public record Location(
            UUID partnerId,
            double latitude,
            double longitude,
            String address,
            String mapDeepLink,
            MapLinks mapLinks
    ) {
        public static Location of(UUID partnerId, double lat, double lng, String address, String label) {
            return new Location(partnerId, lat, lng, address,
                    "foodsave://map?partnerId=" + partnerId + "&lat=" + lat + "&lng=" + lng,
                    MapLinks.of(lat, lng, label));
        }
    }

    public record MapLinks(String twoGis, String yandex, String google, String apple) {
        public static MapLinks of(double lat, double lng, String label) {
            String q = label == null ? "" : java.net.URLEncoder.encode(label, java.nio.charset.StandardCharsets.UTF_8);
            String ll = lat + "," + lng;
            return new MapLinks(
                    "https://2gis.kz/geo/" + lng + "," + lat,
                    "https://yandex.kz/maps/?pt=" + lng + "," + lat + "&z=17&l=map",
                    "https://www.google.com/maps/search/?api=1&query=" + ll,
                    "https://maps.apple.com/?ll=" + ll + "&q=" + q);
        }
    }

    /** То, чего нет в самой строке бокса: заведение, расстояние, ссылка «поделиться». */
    public record Enrichment(
            Boolean partnerOpenNow,
            String partnerAddress,
            String partnerLogoUrl,
            Location location,
            Double distanceMeters,
            String shareUrl,
            long viewCount,
            long viewersNow
    ) {
        public static final Enrichment NONE = new Enrichment(null, null, null, null, null, null, 0, 0);
    }

    public record BoxResponse(
            UUID id,
            UUID partnerId,
            String title,
            String description,
            BigDecimal price,
            int quantityAvailable,
            int quantityTotal,
            @Schema(description = "Сколько боксов уже разобрали из партии: включает активные резервы и завершённые продажи, но не отменённые заказы")
            int claimedQuantity,
            @Schema(description = "Накопленное число открытий карточки бокса; это не число пользователей, которые смотрят её сейчас")
            long viewCount,
            @Schema(description = "Сколько уникальных авторизованных пользователей сейчас смотрят бокс; Redis heartbeat истекает через 90 секунд")
            long viewersNow,
            Instant pickupWindowStart,
            Instant pickupWindowEnd,
            PricingMode pricingMode,
            BigDecimal discountPercent,
            String imageUrl,
            BoxStatus status,
            boolean hidden,
            List<BoxItemResponse> items,
            Instant createdAt,
            List<String> imageUrls,
            BigDecimal originalPrice,
            String partnerName,
            @Schema(description = "Категории блюд бокса (kind=DISH)")
            List<String> foodCategories,
            List<String> dietaryTags,
            @Schema(description = "Заведение сейчас работает. false — бокс можно купить, но заведение закрыто до начала своего графика")
            Boolean partnerOpenNow,
            String partnerAddress,
            String partnerLogoUrl,
            @Schema(description = "Точка выдачи: координаты для карты приложения (mapDeepLink) и ссылки для «Маршрута»")
            Location location,
            @Schema(description = "Расстояние от переданных lat/lng, метры. null — координаты не переданы")
            Double distanceMeters,
            @Schema(description = "Готовая строка: «350 м», «2,4 км»")
            String distanceText,
            @Schema(description = "Ссылка «Поделиться» — открывается как страница с фото и в мессенджерах показывает превью")
            String shareUrl
    ) {
        public static BoxResponse from(Box b) {
            return from(b, Enrichment.NONE);
        }

        public static BoxResponse from(Box b, Enrichment e) {
            return from(b, e, b.getDiscountPercent());
        }

        /** {@code discountPercent} — что отдать в поле скидки: записанное или посчитанное из цен. */
        public static BoxResponse from(Box b, Enrichment e, java.math.BigDecimal discountPercent) {
            Enrichment x = e == null ? Enrichment.NONE : e;
            return new BoxResponse(
                    b.getId(), b.getPartnerId(), b.getTitle(), b.getDescription(),
                    b.getPrice(), b.getQuantityAvailable(), b.getQuantityTotal(),
                    Math.max(0, b.getQuantityTotal() - b.getQuantityAvailable()), x.viewCount(), x.viewersNow(),
                    b.getPickupWindowStart(), b.getPickupWindowEnd(),
                    b.getPricingMode(), discountPercent,
                    b.getImageUrl(), b.getStatus(), b.isHidden(),
                    b.getItems().stream().map(BoxItemResponse::from).toList(),
                    b.getCreatedAt(), b.getImageUrls(), b.getOriginalPrice(), b.getPartnerNameDenorm(),
                    b.getFoodCategories(), b.getDietaryTags(),
                    x.partnerOpenNow(), x.partnerAddress(), x.partnerLogoUrl(), x.location(),
                    x.distanceMeters(), distanceText(x.distanceMeters()), x.shareUrl()
            );
        }

        static String distanceText(Double meters) {
            if (meters == null) return null;
            if (meters < 1000) return Math.max(50, Math.round(meters / 50.0) * 50) + " м";
            return BigDecimal.valueOf(meters / 1000.0).setScale(1, java.math.RoundingMode.HALF_UP)
                    .toPlainString().replace('.', ',') + " км";
        }
    }
}
