package kz.foodsave.boxservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface BoxScheduleRuleRepository extends JpaRepository<BoxScheduleRule, UUID> {

    List<BoxScheduleRule> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);

    List<BoxScheduleRule> findByActiveTrueAndNextRunAtLessThanEqual(Instant now);

    org.springframework.data.domain.Page<BoxScheduleRule> findAllByOrderByCreatedAtDesc(
            org.springframework.data.domain.Pageable pageable);
}
