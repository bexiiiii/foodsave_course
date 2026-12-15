package kz.foodsave.geoservice.application;

import kz.foodsave.geoservice.api.dto.GeoDtos;
import kz.foodsave.geoservice.domain.PartnerLocation;
import kz.foodsave.geoservice.domain.PartnerLocationRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class PartnerLocationService {

    private final PartnerLocationRepository repo;

    public PartnerLocationService(PartnerLocationRepository repo) {
        this.repo = repo;
    }

    public PartnerLocation upsert(GeoDtos.UpsertLocationRequest req) {
        PartnerLocation loc = repo.findById(req.partnerId()).orElse(null);
        if (loc == null) {
            loc = new PartnerLocation(req.partnerId(), req.cityId(), req.latitude(), req.longitude());
        } else {
            loc.setCityId(req.cityId());
            loc.setLatitude(req.latitude());
            loc.setLongitude(req.longitude());
        }
        if (req.active() != null) loc.setActive(req.active());
        return repo.save(loc);
    }
}
