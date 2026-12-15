package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerDocumentRepository extends JpaRepository<PartnerDocument, UUID> {
    List<PartnerDocument> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId);

    Optional<PartnerDocument> findByIdAndPartnerId(UUID id, UUID partnerId);
}
