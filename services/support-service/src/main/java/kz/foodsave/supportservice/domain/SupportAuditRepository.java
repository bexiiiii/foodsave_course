package kz.foodsave.supportservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface SupportAuditRepository extends JpaRepository<SupportAudit, UUID> {
}
