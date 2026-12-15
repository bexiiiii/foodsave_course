package kz.foodsave.boxservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface BoxReservationRepository extends JpaRepository<BoxReservation, UUID> {
    Optional<BoxReservation> findByBoxIdAndOrderId(UUID boxId, UUID orderId);

    boolean existsByBoxIdAndStatus(UUID boxId, BoxReservation.Status status);
}
