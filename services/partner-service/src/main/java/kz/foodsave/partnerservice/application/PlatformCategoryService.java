package kz.foodsave.partnerservice.application;

import kz.foodsave.partnerservice.domain.PlatformCategory;
import kz.foodsave.partnerservice.domain.PlatformCategoryRepository;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.List;
import java.util.UUID;

/** Управление категориями платформы (screens 78-81). */
@Service
@Transactional
public class PlatformCategoryService {

    private final PlatformCategoryRepository repo;

    public PlatformCategoryService(PlatformCategoryRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public List<PlatformCategory> list(PlatformCategory.Kind kind, boolean onlyActive) {
        return onlyActive
                ? repo.findByKindAndActiveTrueOrderBySortOrderAsc(kind.name())
                : repo.findByKindOrderBySortOrderAsc(kind.name());
    }

    public PlatformCategory create(PlatformCategory.Kind kind, String ru, String kz, String en, String icon) {
        return repo.save(new PlatformCategory(kind, ru, kz, en, icon));
    }

    public PlatformCategory update(UUID id, String ru, String kz, String en, String icon) {
        PlatformCategory c = get(id);
        c.update(ru, kz, en, icon);
        return c;
    }

    public PlatformCategory setActive(UUID id, boolean active) {
        PlatformCategory c = get(id);
        c.setActive(active);
        return c;
    }

    public PlatformCategory setOnHome(UUID id, boolean onHome) {
        PlatformCategory c = get(id);
        c.setOnHome(onHome);
        return c;
    }

    /** Переупорядочивание: список id в нужном порядке. */
    public void reorder(List<UUID> orderedIds) {
        int order = 0;
        for (UUID id : orderedIds) {
            PlatformCategory c = repo.findById(id).orElse(null);
            if (c != null) c.setSortOrder(order++);
        }
    }

    public void delete(UUID id) {
        repo.delete(get(id));
    }

    private PlatformCategory get(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("PlatformCategory", id.toString()));
    }
}
