package kz.foodsave.geoservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import kz.foodsave.geoservice.application.CityService;
import kz.foodsave.geoservice.domain.City;
import kz.foodsave.geoservice.domain.District;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/admin/geo/cities")
@Tag(name = "Cities & Districts (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
public class CityAdminController {

    private final CityService cities;

    public CityAdminController(CityService cities) {
        this.cities = cities;
    }

    public record CityRequest(@NotBlank String nameRu, String nameKz, String nameEn,
                              @Min(100) @Max(50000) Integer notifyRadiusM,
                              Double latitude, Double longitude) {}
    public record PauseRequest(String reason, Instant resumeAt) {}
    public record DistrictRequest(@NotBlank String name, String boundaryGeojson) {}
    /** Все поля необязательны: null — не менять; boundaryGeojson = "" — убрать границу. */
    public record DistrictUpdateRequest(@Size(max = 128) String name, String boundaryGeojson, Boolean active) {}

    @Operation(summary = "Список городов")
    @GetMapping
    public List<City> list(@RequestParam(defaultValue = "false") boolean onlyActive) {
        return cities.list(onlyActive);
    }

    @Operation(summary = "Добавить город")
    @PostMapping
    public City create(@Valid @RequestBody CityRequest req) {
        return cities.create(req.nameRu(), req.nameKz(), req.nameEn(), req.latitude(), req.longitude(),
                req.notifyRadiusM());
    }

    @Operation(summary = "Город по id")
    @GetMapping("/{id}")
    public City get(@PathVariable UUID id) {
        return cities.get(id);
    }

    @Operation(summary = "Обновить город")
    @PutMapping("/{id}")
    public City update(@PathVariable UUID id, @Valid @RequestBody CityRequest req) {
        return cities.update(id, req.nameRu(), req.nameKz(), req.nameEn(), req.notifyRadiusM(),
                req.latitude(), req.longitude());
    }

    @Operation(summary = "Активировать/деактивировать город")
    @PatchMapping("/{id}/active")
    public City setActive(@PathVariable UUID id, @RequestParam boolean active) {
        return cities.setActive(id, active);
    }

    @Operation(summary = "Временно приостановить сервис в городе")
    @PostMapping("/{id}/pause")
    public City pause(@PathVariable UUID id, @RequestBody PauseRequest req) {
        return cities.pause(id, req.reason(), req.resumeAt());
    }

    @Operation(summary = "Возобновить сервис в городе")
    @PostMapping("/{id}/resume")
    public City resume(@PathVariable UUID id) {
        return cities.resume(id);
    }

    @Operation(summary = "Районы города")
    @GetMapping("/{id}/districts")
    public List<District> districts(@PathVariable UUID id) {
        return cities.districts(id);
    }

    @Operation(summary = "Добавить район")
    @PostMapping("/{id}/districts")
    public District addDistrict(@PathVariable UUID id, @Valid @RequestBody DistrictRequest req) {
        return cities.addDistrict(id, req.name(), req.boundaryGeojson());
    }

    @Operation(summary = "Изменить район: название, границу (GeoJSON), активность")
    @PutMapping("/districts/{districtId}")
    public District updateDistrict(@PathVariable UUID districtId, @Valid @RequestBody DistrictUpdateRequest req) {
        return cities.updateDistrict(districtId, req.name(), req.boundaryGeojson(), req.active());
    }

    @Operation(summary = "Активировать/деактивировать район")
    @PatchMapping("/districts/{districtId}/active")
    public District setDistrictActive(@PathVariable UUID districtId, @RequestParam boolean active) {
        return cities.setDistrictActive(districtId, active);
    }

    @Operation(summary = "Удалить район")
    @DeleteMapping("/districts/{districtId}")
    public void deleteDistrict(@PathVariable UUID districtId) {
        cities.deleteDistrict(districtId);
    }
}
