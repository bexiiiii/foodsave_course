package kz.foodsave.userservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface TrustScoreLogRepository extends JpaRepository<TrustScoreLog, UUID> {

    Page<TrustScoreLog> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    boolean existsByOrderIdAndReason(UUID orderId, String reason);

    /** Сколько раз за окно не пришёл — на этом строится эскалация ограничений. */
    long countByUserIdAndReasonAndCreatedAtGreaterThanEqual(UUID userId, String reason, Instant since);

    List<TrustScoreLog> findByUserIdAndCreatedAtGreaterThanEqualOrderByCreatedAtDesc(
            UUID userId, Instant since);

    List<TrustScoreLog> findByOrderId(UUID orderId);
}
