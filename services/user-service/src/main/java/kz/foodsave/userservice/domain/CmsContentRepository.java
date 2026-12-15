package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Optional;
import java.util.UUID;

public interface CmsContentRepository extends JpaRepository<CmsContent, UUID> {
    Optional<CmsContent> findByContentKeyAndLocale(String contentKey, String locale);
}
