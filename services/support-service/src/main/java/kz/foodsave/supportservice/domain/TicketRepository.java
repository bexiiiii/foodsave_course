package kz.foodsave.supportservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface TicketRepository extends JpaRepository<Ticket, UUID> {

    Page<Ticket> findByUserIdOrderByCreatedAtDesc(UUID userId, Pageable pageable);

    Page<Ticket> findByStatusOrderByCreatedAtDesc(TicketStatus status, Pageable pageable);

    Page<Ticket> findByAssignedAdminIdOrderByCreatedAtDesc(UUID adminId, Pageable pageable);

    long countByUserId(UUID userId);

    long countByCategoryAndStatusNotIn(String category, java.util.Collection<TicketStatus> statuses);
}
