package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerStaffRepository extends JpaRepository<PartnerStaff, UUID> {

    List<PartnerStaff> findByPartnerIdAndActiveTrue(UUID partnerId);

    /** Все строки заведения, и отключённые: админке видны и они. */
    List<PartnerStaff> findByPartnerId(UUID partnerId);

    Optional<PartnerStaff> findByKeycloakUserIdAndActiveTrue(UUID keycloakUserId);

    Optional<PartnerStaff> findByPartnerIdAndKeycloakUserId(UUID partnerId, UUID keycloakUserId);
}
