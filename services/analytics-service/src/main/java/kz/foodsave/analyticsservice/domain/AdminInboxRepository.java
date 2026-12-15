package kz.foodsave.analyticsservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface AdminInboxRepository extends JpaRepository<AdminInboxItem, UUID> {
    Page<AdminInboxItem> findByStatus(String status, Pageable pageable);
    long countByStatus(String status);
    long countByStatusAndSeverity(String status, String severity);
    long countByStatusAndEventType(String status, String eventType);
}
