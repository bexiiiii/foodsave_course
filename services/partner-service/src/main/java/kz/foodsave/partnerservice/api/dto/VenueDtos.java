package kz.foodsave.partnerservice.api.dto;

import io.swagger.v3.oas.annotations.media.Schema;
import kz.foodsave.partnerservice.domain.PartnerStatus;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Заведение глазами покупателя: список, карта, карточка. */
public final class VenueDtos {
    private VenueDtos() {}

    public record Category(String slug, Map<String, String> name) {}

    public record DayHours(int dayOfWeek, boolean working, String open, String close) {}

    /** Готовые ссылки для кнопки «На карте» / «Маршрут». */
    public record MapLinks(String twoGis, String yandex, String google, String apple) {
        public static MapLinks of(double lat, double lng, String label) {
            String q = label == null ? "" : URLEncoder.encode(label, StandardCharsets.UTF_8);
            String ll = lat + "," + lng;
            return new MapLinks(
                    "https://2gis.kz/geo/" + lng + "," + lat,
                    "https://yandex.kz/maps/?pt=" + lng + "," + lat + "&z=17&l=map",
                    "https://www.google.com/maps/search/?api=1&query=" + ll,
                    "https://maps.apple.com/?ll=" + ll + "&q=" + q);
        }
    }

    /**
     * Точка заведения. Нажатие на карту в карточке открывает карту самого
     * приложения: центр — latitude/longitude, выделить — partnerId
     * (mapDeepLink собран готовым). mapLinks — только для кнопки «Маршрут»,
     * если захотите отдать навигацию внешнему приложению.
     */
    public record Location(UUID partnerId, double latitude, double longitude, String address,
                           String mapDeepLink, MapLinks mapLinks) {
        public static Location of(UUID partnerId, double lat, double lng, String address, String label) {
            return new Location(partnerId, lat, lng, address,
                    "foodsave://map?partnerId=" + partnerId + "&lat=" + lat + "&lng=" + lng,
                    MapLinks.of(lat, lng, label));
        }
    }

    /** Строка списка заведений и пин на карте. */
    public record VenueCard(
            UUID id,
            String name,
            String logoUrl,
            @Schema(description = "Обложка заведения; если своей нет — фото свежего бокса")
            String coverUrl,
            String address,
            double latitude,
            double longitude,
            @Schema(description = "Метры от переданной точки; null — точку не передали")
            Double distanceMeters,
            @Schema(description = "«350 м», «2,4 км»")
            String distanceText,
            @Schema(description = "Работает прямо сейчас. Закрытые заведения в списке остаются")
            boolean openNow,
            @Schema(description = "«Открыто до 22:00», «Закрыто · откроется в 08:00», «Сегодня выходной»")
            String openStatusText,
            @Schema(description = "«Пн-Вс: 09:00-24:00»")
            String workingHours,
            BigDecimal rating,
            int ratingCount,
            List<Category> categories,
            @Schema(description = "Сколько боксов можно купить прямо сейчас — это число и рисуется на пине")
            int availableBoxes,
            @Schema(description = "Сколько штук суммарно по всем боксам")
            int availableQuantity,
            @Schema(description = "Цена самого дешёвого бокса; null — боксов нет")
            BigDecimal minPrice,
            MapLinks mapLinks,
            String shareUrl
    ) {}

    public record NearbyResponse(
            List<VenueCard> venues,
            @Schema(description = "Центр поиска: переданная точка или сохранённая в профиле")
            Double lat,
            Double lng,
            int radius) {}

    /**
     * Публичная карточка заведения. Все поля прежнего PartnerResponse на месте,
     * дописано то, чего экрану не хватало: часы, открыто ли, логотип, рейтинг,
     * категории, точка с картами, расстояние, ссылка «поделиться».
     */
    public record PublicPartnerResponse(
            UUID id,
            String foodsaveId,
            String name,
            String slug,
            UUID cityId,
            UUID categoryId,
            PartnerStatus status,
            String address,
            BigDecimal latitude,
            BigDecimal longitude,
            String posType,
            String locale,
            boolean active,
            Instant createdAt,
            String logoUrl,
            @Schema(description = "Обложка заведения; если своей нет — фото свежего бокса")
            String coverUrl,
            @Schema(description = "Галерея заведения: зал, витрина, фасад")
            List<String> photoUrls,
            BigDecimal rating,
            int ratingCount,
            List<Category> categories,
            boolean openNow,
            String openStatusText,
            String workingHours,
            List<DayHours> hours,
            int availableBoxes,
            BigDecimal minPrice,
            @Schema(description = "Точка на карте с готовыми ссылками 2ГИС / Яндекс / Google / Apple")
            Location location,
            Double distanceMeters,
            String distanceText,
            String shareUrl
    ) {}

    public record ShareInfo(String shareUrl, String deepLink, String ogTitle, String ogDescription,
                            String ogImageUrl, String shareText) {}

    public static String distanceText(Double meters) {
        if (meters == null) return null;
        if (meters < 1000) return Math.max(50, Math.round(meters / 50.0) * 50) + " м";
        return BigDecimal.valueOf(meters / 1000.0).setScale(1, RoundingMode.HALF_UP)
                .toPlainString().replace('.', ',') + " км";
    }
}
