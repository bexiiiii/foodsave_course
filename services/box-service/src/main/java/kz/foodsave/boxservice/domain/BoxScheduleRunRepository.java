package kz.foodsave.boxservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface BoxScheduleRunRepository extends JpaRepository<BoxScheduleRun, UUID> {

    Page<BoxScheduleRun> findByPartnerIdOrderByRanAtDesc(UUID partnerId, Pageable pageable);

    Page<BoxScheduleRun> findByRuleIdOrderByRanAtDesc(UUID ruleId, Pageable pageable);
}
