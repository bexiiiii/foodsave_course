package kz.foodsave.geoservice.api.dto;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

public final class GeoDtos {
    private GeoDtos() {}

    public record NearbyPartner(UUID partnerId, double latitude, double longitude, double distanceMeters) {}
    public record NearbyResponse(List<NearbyPartner> partners) {}
    public record GeocodeResponse(double latitude, double longitude, boolean found) {}

    /** Вариант адреса для выбора человеком: коротко в строке, полностью — подписью. */
    public record AddressSuggestion(String title, String fullName, String city,
                                    double latitude, double longitude) {}

    public record ReverseResponse(String address, double latitude, double longitude) {}

    public enum RouteProfile { FOOT, CAR }
    public record RouteResponse(double distanceMeters, long durationSeconds,
                                RouteProfile profile, boolean available, boolean estimated) {}

    public record UpsertLocationRequest(
            UUID partnerId,
            UUID cityId,
            BigDecimal latitude,
            BigDecimal longitude,
            Boolean active
    ) {}
}
