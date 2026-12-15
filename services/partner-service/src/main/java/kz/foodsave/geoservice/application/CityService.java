package kz.foodsave.geoservice.application;

import kz.foodsave.geoservice.domain.City;
import kz.foodsave.geoservice.domain.CityRepository;
import kz.foodsave.geoservice.domain.District;
import kz.foodsave.geoservice.domain.DistrictRepository;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
@Transactional
public class CityService {

    private final CityRepository cities;
    private final DistrictRepository districts;

    public CityService(CityRepository cities, DistrictRepository districts) {
        this.cities = cities;
        this.districts = districts;
    }

    @Transactional(readOnly = true)
    public List<City> list(boolean onlyActive) {
        return onlyActive ? cities.findByActiveTrue() : cities.findAll();
    }

    @Transactional(readOnly = true)
    public City get(UUID id) {
        return cities.findById(id).orElseThrow(() -> new NotFoundException("City", id.toString()));
    }

    public City create(String nameRu, String nameKz, String nameEn) {
        return create(nameRu, nameKz, nameEn, null, null);
    }

    public City create(String nameRu, String nameKz, String nameEn, Double latitude, Double longitude) {
        return create(nameRu, nameKz, nameEn, latitude, longitude, null);
    }

    /** notifyRadius = null — радиус по умолчанию (2000 м). */
    public City create(String nameRu, String nameKz, String nameEn, Double latitude, Double longitude,
                       Integer notifyRadius) {
        City c = new City(nameRu, nameKz, nameEn);
        c.setCenter(latitude, longitude);
        if (notifyRadius != null) c.update(null, null, null, notifyRadius);
        return cities.save(c);
    }

    public City update(UUID id, String nameRu, String nameKz, String nameEn, Integer notifyRadius) {
        return update(id, nameRu, nameKz, nameEn, notifyRadius, null, null);
    }

    public City update(UUID id, String nameRu, String nameKz, String nameEn, Integer notifyRadius,
                       Double latitude, Double longitude) {
        City c = get(id);
        c.update(nameRu, nameKz, nameEn, notifyRadius);
        c.setCenter(latitude, longitude);
        return c;
    }

    public City setActive(UUID id, boolean active) {
        City c = get(id);
        c.setActive(active);
        return c;
    }

    public City pause(UUID id, String reason, Instant resumeAt) {
        City c = get(id);
        c.pauseService(reason, resumeAt);
        return c;
    }

    public City resume(UUID id) {
        City c = get(id);
        c.resumeService();
        return c;
    }

    @Transactional(readOnly = true)
    public List<District> districts(UUID cityId) {
        return districts.findByCityId(cityId);
    }

    public District addDistrict(UUID cityId, String name, String boundaryGeojson) {
        get(cityId); // ensure exists
        return districts.save(new District(cityId, name, DistrictBoundary.normalize(boundaryGeojson)));
    }

    @Transactional(readOnly = true)
    public District district(UUID districtId) {
        return districts.findById(districtId)
                .orElseThrow(() -> new NotFoundException("District", districtId.toString()));
    }

    /**
     * Правка района. null в поле — не менять; boundaryGeojson = "" — убрать границу.
     */
    public District updateDistrict(UUID districtId, String name, String boundaryGeojson, Boolean active) {
        District d = district(districtId);
        if (name != null && !name.isBlank()) d.rename(name.trim());
        if (boundaryGeojson != null) d.setBoundaryGeojson(DistrictBoundary.normalize(boundaryGeojson));
        if (active != null) d.setActive(active);
        return d;
    }

    public District setDistrictActive(UUID districtId, boolean active) {
        District d = district(districtId);
        d.setActive(active);
        return d;
    }

    public void deleteDistrict(UUID districtId) {
        districts.deleteById(districtId);
    }
}
