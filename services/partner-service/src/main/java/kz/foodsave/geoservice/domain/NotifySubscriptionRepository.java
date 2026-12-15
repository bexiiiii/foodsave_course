package kz.foodsave.geoservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface NotifySubscriptionRepository extends JpaRepository<NotifySubscription, UUID> {
    List<NotifySubscription> findByUserIdAndActiveTrue(UUID userId);
}
