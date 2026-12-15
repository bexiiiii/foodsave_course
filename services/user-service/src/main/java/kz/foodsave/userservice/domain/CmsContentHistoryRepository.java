package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.UUID;

public interface CmsContentHistoryRepository extends JpaRepository<CmsContentHistory, UUID> {
    List<CmsContentHistory> findByContentKeyAndLocaleOrderByVersionDesc(String contentKey, String locale);
    boolean existsByContentId(UUID contentId);
}
