package kz.foodsave.partnerservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface CuisineCategoryRepository extends JpaRepository<CuisineCategory, UUID> {
    Optional<CuisineCategory> findBySlug(String slug);
    boolean existsBySlug(String slug);
    List<CuisineCategory> findAllByHiddenFalseOrderBySortOrderAscSlugAsc();
    List<CuisineCategory> findAllByOrderBySortOrderAscSlugAsc();
    long deleteBySlug(String slug);
    List<CuisineCategory> findBySlugIn(Collection<String> slugs);
}
