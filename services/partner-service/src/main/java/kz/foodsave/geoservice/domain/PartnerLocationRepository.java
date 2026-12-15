package kz.foodsave.geoservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface PartnerLocationRepository extends JpaRepository<PartnerLocation, UUID> {
}
