package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PartnerInvitationRepository extends JpaRepository<PartnerInvitation, UUID> {

    Optional<PartnerInvitation> findByToken(String token);

    List<PartnerInvitation> findByPartnerIdAndStatus(UUID partnerId, String status);
}
