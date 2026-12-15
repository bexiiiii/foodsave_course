package kz.foodsave.shared.messaging.outbox;

import jakarta.persistence.LockModeType;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEntry, UUID> {

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("""
            SELECT o FROM OutboxEntry o
            WHERE o.status = kz.foodsave.shared.messaging.outbox.OutboxEntry$Status.PENDING
              AND o.nextAttemptAt <= :now
            ORDER BY o.createdAt ASC
            """)
    List<OutboxEntry> lockBatchForSending(@Param("now") Instant now, Pageable pageable);
}
