package kz.foodsave.boxservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface BoxMetricsRepository extends JpaRepository<BoxMetrics, UUID> {
}
