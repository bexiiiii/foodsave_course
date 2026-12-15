package kz.foodsave.supportservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.Optional;
import java.util.UUID;

public interface RefundRequestRepository extends JpaRepository<RefundRequest, UUID> {

    Page<RefundRequest> findByStatusOrderByCreatedAtDesc(RefundStatus status, Pageable pageable);

    Page<RefundRequest> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<RefundRequest> findByPartnerIdOrderByCreatedAtDesc(UUID partnerId, Pageable pageable);

    long countByStatusIn(Collection<RefundStatus> statuses);

    Optional<RefundRequest> findFirstByOrderIdAndStatusNotIn(UUID orderId, Collection<RefundStatus> statuses);
}
