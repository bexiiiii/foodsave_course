package kz.foodsave.shared.domain.audit;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AuditLogRepository extends JpaRepository<AuditLog, UUID> {

    /** Что делали с конкретным объектом — для вкладки «Действия» в его карточке. */
    java.util.List<AuditLog> findTop50ByResourceIdOrderByCreatedAtDesc(UUID resourceId);
}
