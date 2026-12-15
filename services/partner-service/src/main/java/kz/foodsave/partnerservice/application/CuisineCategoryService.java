package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.domain.CuisineCategory;
import kz.foodsave.partnerservice.domain.CuisineCategoryRepository;
import kz.foodsave.shared.domain.exception.ConflictException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;

@Service
public class CuisineCategoryService {

    private final CuisineCategoryRepository repo;

    @jakarta.persistence.PersistenceContext
    private jakarta.persistence.EntityManager em;

    public CuisineCategoryService(CuisineCategoryRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public List<CuisineCategory> listPublic() {
        return repo.findAllByHiddenFalseOrderBySortOrderAscSlugAsc();
    }

    @Transactional(readOnly = true)
    public List<CuisineCategory> listAll() {
        return repo.findAllByOrderBySortOrderAscSlugAsc();
    }

    @Transactional(readOnly = true)
    public CuisineCategory bySlug(String slug) {
        return repo.findBySlug(slug)
                .orElseThrow(() -> new NotFoundException("CuisineCategory", slug));
    }

    @Transactional
    public CuisineCategory create(String slug, String nameRu, String nameKz, String nameEn,
                                  String iconUrl, Integer sortOrder, String parentSlug) {
        return create(slug, nameRu, nameKz, nameEn, iconUrl, sortOrder, parentSlug, null);
    }

    public CuisineCategory create(String slug, String nameRu, String nameKz, String nameEn,
                                  String iconUrl, Integer sortOrder, String parentSlug, String kind) {
        if (slug == null || slug.isBlank()) {
            throw new ConflictException("slug is required");
        }
        if (repo.existsBySlug(slug)) {
            throw new ConflictException("Category with slug already exists: " + slug);
        }
        String effectiveKind = kind == null || kind.isBlank() ? "ESTABLISHMENT" : kind.toUpperCase();
        String parent = parentSlug == null || parentSlug.isBlank() ? null : parentSlug.trim();
        validateParent(slug, effectiveKind, parent);
        CuisineCategory created = new CuisineCategory(
                slug, nameRu, nameKz, nameEn, iconUrl,
                sortOrder == null ? 0 : sortOrder, parent);
        created.setKind(kind);
        return repo.save(created);
    }

    @Transactional
    public CuisineCategory update(String slug, String nameRu, String nameKz, String nameEn,
                                  String iconUrl, Integer sortOrder, String parentSlug, Boolean hidden) {
        CuisineCategory c = bySlug(slug);
        if (parentSlug != null && !parentSlug.isBlank()) {
            validateParent(slug, c.getKind(), parentSlug.trim());
            parentSlug = parentSlug.trim();
        }
        c.update(nameRu, nameKz, nameEn, iconUrl, sortOrder, parentSlug, hidden);
        return repo.save(c);
    }

    /**
     * Родитель должен существовать, быть того же вида (заведение / блюдо)
     * и не быть самой категорией или её потомком — иначе дерево зациклится.
     */
    private void validateParent(String slug, String kind, String parentSlug) {
        if (parentSlug == null) return;
        if (parentSlug.equals(slug)) {
            throw new ConflictException("Категория не может быть родителем самой себя");
        }
        CuisineCategory parent = repo.findBySlug(parentSlug)
                .orElseThrow(() -> new ConflictException("Родительская категория не найдена: " + parentSlug));
        if (!parent.getKind().equalsIgnoreCase(kind)) {
            throw new ConflictException("Родитель должен быть того же вида: " + kind);
        }
        java.util.Set<String> seen = new java.util.HashSet<>();
        String cursor = parent.getParentSlug();
        while (cursor != null && seen.add(cursor)) {
            if (cursor.equals(slug)) {
                throw new ConflictException("Нельзя выбрать родителем вложенную категорию");
            }
            cursor = repo.findBySlug(cursor).map(CuisineCategory::getParentSlug).orElse(null);
        }
    }

    @Transactional
    public void softDelete(String slug) {
        CuisineCategory c = bySlug(slug);
        c.update(null, null, null, null, null, null, true); // hidden=true
        repo.save(c);
    }

    /**
     * Удалить категорию насовсем. Только если на неё ничего не ссылается: заведения
     * (основная и дополнительные категории, основная категория еды) и вложенные
     * категории. Иначе — 409 с подсказкой скрыть её: так она исчезает из приложения
     * и форм, а старые записи остаются целыми.
     */
    @Transactional
    public void hardDelete(String slug) {
        CuisineCategory c = bySlug(slug);
        long venues = count("SELECT count(*) FROM partners.partners WHERE category_id = :id OR main_food_category = :slug",
                java.util.Map.of("id", c.getId(), "slug", slug))
                + count("SELECT count(*) FROM partners.partner_categories WHERE category_slug = :slug",
                java.util.Map.of("slug", slug));
        if (venues > 0) {
            throw new ConflictException("Категория используется у заведений (" + venues
                    + "). Удалить нельзя — скройте её, и она пропадёт из приложения.");
        }
        boolean hasChildren = repo.findAllByOrderBySortOrderAscSlugAsc().stream()
                .anyMatch(other -> slug.equals(other.getParentSlug()));
        if (hasChildren) {
            throw new ConflictException("У категории есть вложенные категории. Сначала удалите или перенесите их.");
        }
        repo.delete(c);
    }

    private long count(String sql, java.util.Map<String, Object> params) {
        var query = em.createNativeQuery(sql);
        params.forEach(query::setParameter);
        return ((Number) query.getSingleResult()).longValue();
    }
}
