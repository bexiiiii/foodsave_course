package kz.foodsave.geoservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import kz.foodsave.geoservice.api.dto.GeoDtos;
import kz.foodsave.geoservice.application.CityService;
import kz.foodsave.geoservice.application.GeoQueryService;
import kz.foodsave.geoservice.application.GeocodingService;
import kz.foodsave.geoservice.application.PartnerLocationService;
import kz.foodsave.geoservice.application.RoutingService;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/geo")
@Tag(name = "Geo")
public class GeoController {

    private final GeoQueryService geoQuery;
    private final GeocodingService geocoding;
    private final PartnerLocationService locations;
    private final CityService cities;
    private final RoutingService routing;

    public GeoController(GeoQueryService geoQuery,
                         GeocodingService geocoding,
                         PartnerLocationService locations,
                         CityService cities,
                         RoutingService routing) {
        this.geoQuery = geoQuery;
        this.geocoding = geocoding;
        this.locations = locations;
        this.cities = cities;
        this.routing = routing;
    }

    /**
     * Города для форм регистрации и выбора локации. Тот же список, что у админки,
     * но без ADMIN: незалогиненному партнёру он нужен на первом шаге анкеты.
     */
    @Operation(summary = "Города, где работает сервис", tags = "Geo and map")
    @GetMapping("/cities")
    public ResponseEntity<List<kz.foodsave.geoservice.domain.City>> cities() {
        return ResponseEntity.ok(cities.list(true));
    }

    @Operation(summary = "Районы города", tags = "Geo and map")
    @GetMapping("/cities/{id}/districts")
    public ResponseEntity<List<kz.foodsave.geoservice.domain.District>> districts(@PathVariable UUID id) {
        return ResponseEntity.ok(cities.districts(id));
    }

    @Operation(summary = "Find partners near a point", tags = "Geo and map")
    @GetMapping("/partners/nearby")
    public ResponseEntity<GeoDtos.NearbyResponse> nearby(
            @RequestParam @Min(-90) @Max(90) double lat,
            @RequestParam @Min(-180) @Max(180) double lng,
            @RequestParam(defaultValue = "5000") @Min(1) @Max(50000) int radius,
            @RequestParam(required = false) UUID city) {
        return ResponseEntity.ok(new GeoDtos.NearbyResponse(geoQuery.findNearby(lat, lng, radius, city)));
    }

    @Operation(
            summary = "Geocode a Kazakhstan address (OpenStreetMap Nominatim + Redis cache)",
            tags = "Geocoding"
    )
    @GetMapping("/geocode")
    public ResponseEntity<GeoDtos.GeocodeResponse> geocode(@RequestParam String address) {
        return ResponseEntity.ok(geocoding.geocode(address));
    }

    @Operation(summary = "Подсказки адресов по набранному тексту", tags = "Geocoding")
    @GetMapping("/address/suggest")
    public ResponseEntity<List<GeoDtos.AddressSuggestion>> suggest(
            @RequestParam String q,
            @RequestParam(defaultValue = "5") @Min(1) @Max(10) int limit) {
        return ResponseEntity.ok(geocoding.suggest(q, limit));
    }

    @Operation(summary = "Адрес по точке на карте", tags = "Geocoding")
    @GetMapping("/address/reverse")
    public ResponseEntity<GeoDtos.ReverseResponse> reverse(
            @RequestParam @Min(-90) @Max(90) double lat,
            @RequestParam @Min(-180) @Max(180) double lng) {
        return ResponseEntity.ok(new GeoDtos.ReverseResponse(geocoding.reverse(lat, lng), lat, lng));
    }

    @Operation(summary = "Маршрут пешком или на машине; без провайдера возвращает помеченную оценку", tags = "Geo and map")
    @GetMapping("/route")
    public ResponseEntity<GeoDtos.RouteResponse> route(
            @RequestParam @Min(-90) @Max(90) double fromLat,
            @RequestParam @Min(-180) @Max(180) double fromLng,
            @RequestParam @Min(-90) @Max(90) double toLat,
            @RequestParam @Min(-180) @Max(180) double toLng,
            @RequestParam(defaultValue = "FOOT") GeoDtos.RouteProfile profile) {
        return ResponseEntity.ok(routing.route(fromLat, fromLng, toLat, toLng, profile));
    }

    @Operation(summary = "Internal: upsert partner location")
    @PostMapping("/internal/locations")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> upsert(@Valid @RequestBody GeoDtos.UpsertLocationRequest req) {
        locations.upsert(req);
        return ResponseEntity.noContent().build();
    }
}
