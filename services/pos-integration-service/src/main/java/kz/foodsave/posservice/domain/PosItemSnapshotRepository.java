package kz.foodsave.posservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface PosItemSnapshotRepository extends JpaRepository<PosItemSnapshot, UUID> {

    List<PosItemSnapshot> findByPartnerId(UUID partnerId);
}
