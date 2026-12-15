package kz.foodsave.adminplatform.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Сгруппированные репозитории admin-platform для компактности. */
public final class Repositories {

    private Repositories() {}

    public interface AdminRoleRepository extends JpaRepository<AdminRole, UUID> {
        /** Живая роль по имени (без учёта регистра); удалённые имена можно занимать заново. */
        @org.springframework.data.jpa.repository.Query("SELECT r FROM AdminRole r WHERE lower(r.name) = lower(:name) AND r.deletion.deletedAt IS NULL")
        Optional<AdminRole> findByName(@org.springframework.data.repository.query.Param("name") String name);
    }

    public interface RolePermissionRepository extends JpaRepository<RolePermission, RolePermission.Key> {
        List<RolePermission> findByRoleId(UUID roleId);
        void deleteByRoleId(UUID roleId);
    }

    public interface AdminUserRepository extends JpaRepository<AdminUser, UUID> {
        /** Живые участники роли (удалённые администраторы в роли не считаются). */
        @org.springframework.data.jpa.repository.Query("SELECT u FROM AdminUser u WHERE u.roleId = :roleId AND u.deletion.deletedAt IS NULL")
        List<AdminUser> findByRoleId(@org.springframework.data.repository.query.Param("roleId") UUID roleId);

        @org.springframework.data.jpa.repository.Query("SELECT COUNT(u) FROM AdminUser u WHERE u.roleId = :roleId AND u.deletion.deletedAt IS NULL")
        long countByRoleId(@org.springframework.data.repository.query.Param("roleId") UUID roleId);

        /** Сколько живых администраторов в каждой роли: [roleId, count]. */
        @org.springframework.data.jpa.repository.Query(
                "SELECT u.roleId, COUNT(u) FROM AdminUser u WHERE u.roleId IS NOT NULL AND u.deletion.deletedAt IS NULL GROUP BY u.roleId")
        List<Object[]> countByRole();
    }

    public interface AutomationRuleRepository extends JpaRepository<AutomationRule, UUID> {
        List<AutomationRule> findByActiveTrue();
    }

    public interface AutomationExecutionRepository extends JpaRepository<AutomationExecution, UUID> {
        Page<AutomationExecution> findByRuleIdOrderByExecutedAtDesc(UUID ruleId, Pageable pageable);
    }

    public interface FraudSignalRepository extends JpaRepository<FraudSignal, UUID> {
        Page<FraudSignal> findByStatusOrderByCreatedAtDesc(FraudStatus status, Pageable pageable);
        Page<FraudSignal> findBySubjectTypeOrderByCreatedAtDesc(String subjectType, Pageable pageable);
        long countByStatus(FraudStatus status);
    }

    public interface FraudThresholdRepository extends JpaRepository<FraudThreshold, UUID> {
        Optional<FraudThreshold> findByRuleKey(String ruleKey);
    }

    public interface DeviceLinkRepository extends JpaRepository<DeviceLink, UUID> {
        long countByDeviceId(String deviceId);
        List<DeviceLink> findByDeviceId(String deviceId);
    }

    public interface PlatformAuditRepository extends JpaRepository<PlatformAudit, UUID>,
            org.springframework.data.jpa.repository.JpaSpecificationExecutor<PlatformAudit> {
        boolean existsBySourceServiceAndSourceId(String sourceService, String sourceId);

        /** Кто встречается в журнале — для фильтра «Инициатор»: [actorId, actorName, actorRoleName]. */
        @org.springframework.data.jpa.repository.Query("SELECT a.actorId, MAX(a.actorName), MAX(a.actorRoleName) FROM PlatformAudit a "
                + "WHERE a.actorId IS NOT NULL GROUP BY a.actorId")
        List<Object[]> distinctActors();

        Page<PlatformAudit> findByResourceTypeOrderByCreatedAtDesc(String resourceType, Pageable pageable);

        /** История по одному объекту — вкладка «Активность» в его карточке. */
        Page<PlatformAudit> findByResourceIdOrderByCreatedAtDesc(String resourceId, Pageable pageable);

        /** Весь журнал — свежие сверху. */
        Page<PlatformAudit> findAllByOrderByCreatedAtDesc(Pageable pageable);

        /** Какие типы объектов вообще встречаются — для фильтра в админке. */
        @org.springframework.data.jpa.repository.Query(
                "SELECT DISTINCT a.resourceType FROM PlatformAudit a WHERE a.resourceType <> '' ORDER BY a.resourceType")
        List<String> distinctResourceTypes();
    }

    public interface ModerationItemRepository extends JpaRepository<ModerationItem, UUID> {
        Page<ModerationItem> findByStatusOrderByCreatedAtAsc(String status, Pageable pageable);
        Page<ModerationItem> findByObjectTypeAndStatusOrderByCreatedAtAsc(String objectType, String status, Pageable pageable);
        Page<ModerationItem> findByStatusInOrderByCreatedAtAsc(java.util.Collection<String> statuses, Pageable pageable);
        Page<ModerationItem> findByObjectTypeAndStatusInOrderByCreatedAtAsc(String objectType, java.util.Collection<String> statuses, Pageable pageable);
        long countByStatus(String status);
        long countByObjectTypeAndStatus(String objectType, String status);
    }

    public interface IntegrationStatusRepository extends JpaRepository<IntegrationStatus, UUID> {
        List<IntegrationStatus> findBySection(String section);
        java.util.Optional<IntegrationStatus> findBySectionAndName(String section, String name);
    }
}
