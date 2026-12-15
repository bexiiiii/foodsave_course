package kz.foodsave.partnerservice.domain;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.UUID;

public interface PartnerApplicationRepository extends JpaRepository<PartnerApplication, UUID> {

    List<PartnerApplication> findAllByOrderByCreatedAtDesc(Pageable pageable);

    List<PartnerApplication> findByStatusOrderByCreatedAtDesc(String status, Pageable pageable);

    boolean existsByEmailIgnoreCaseAndStatusIn(String email, Collection<String> statuses);
}
