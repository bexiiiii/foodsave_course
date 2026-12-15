package kz.foodsave.reviewservice.domain;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.UUID;

public interface ReviewReportRepository extends JpaRepository<ReviewReport, UUID> {
    Page<ReviewReport> findByStatusOrderByCreatedAtDesc(String status, Pageable pageable);
}
