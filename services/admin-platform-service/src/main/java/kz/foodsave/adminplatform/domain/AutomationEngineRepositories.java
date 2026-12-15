package kz.foodsave.adminplatform.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.JpaSpecificationExecutor;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Репозитории движка автоматизаций (факты, состояние плановых правил, журнал запусков). */
public final class AutomationEngineRepositories {

    private AutomationEngineRepositories() {}

    public interface AutomationFactRepository extends JpaRepository<AutomationFact, UUID> {
        long countByKindAndCustomerIdAndOccurredAtAfter(String kind, UUID customerId, Instant after);

        long countByKindAndPartnerIdAndOccurredAtAfter(String kind, UUID partnerId, Instant after);

        List<AutomationFact> findTop500ByKindAndOccurredAtAfterOrderByOccurredAtDesc(String kind, Instant after);
    }

    public interface AutomationRuleStateRepository extends JpaRepository<AutomationRuleState, UUID> {}

    /** Журнал запусков всех правил — вкладка «История». */
    public interface AutomationLogRepository extends JpaRepository<AutomationExecution, UUID>,
            JpaSpecificationExecutor<AutomationExecution> {

        /** Было ли уже успешное (не пробное) срабатывание по объекту после момента — для паузы между срабатываниями. */
        @Query("SELECT COUNT(e) > 0 FROM AutomationExecution e WHERE e.ruleId = :ruleId AND e.objectId = :objectId "
                + "AND e.dryRun = false AND e.result = 'SUCCESS' AND e.executedAt > :after")
        boolean firedSince(@Param("ruleId") UUID ruleId, @Param("objectId") UUID objectId, @Param("after") Instant after);

        /** [день Алматы, result, count] по не пробным запускам после момента. */
        @Query(value = "SELECT (executed_at AT TIME ZONE 'Asia/Almaty')::date, result, COUNT(*) "
                + "FROM admin_platform.automation_executions WHERE dry_run = false AND executed_at >= :after "
                + "GROUP BY 1, 2", nativeQuery = true)
        List<Object[]> daily(@Param("after") Instant after);

        /** [rule_id, всего, ошибок, последний запуск] по не пробным запускам после момента. */
        @Query(value = "SELECT rule_id, COUNT(*), COUNT(*) FILTER (WHERE result = 'FAILED'), MAX(executed_at) "
                + "FROM admin_platform.automation_executions WHERE dry_run = false AND executed_at >= :after "
                + "GROUP BY rule_id", nativeQuery = true)
        List<Object[]> perRule(@Param("after") Instant after);
    }
}
