package kz.foodsave.boxservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface BoxTemplateRepository extends JpaRepository<BoxTemplate, UUID> {

    List<BoxTemplate> findByPartnerIdAndArchivedFalseOrderByCreatedAtDesc(UUID partnerId);

    List<BoxTemplate> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);
}
