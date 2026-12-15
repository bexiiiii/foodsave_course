package kz.foodsave.boxservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface BoxChangeHistoryRepository extends JpaRepository<BoxChangeHistory, UUID> {

    Page<BoxChangeHistory> findByBoxIdOrderByChangedAtDesc(UUID boxId, Pageable pageable);
}
