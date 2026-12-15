package kz.foodsave.menuservice.application;

import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.menuservice.domain.MenuItem;
import kz.foodsave.menuservice.domain.MenuItemRepository;
import kz.foodsave.menuservice.domain.MenuSource;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.shared.domain.exception.NotFoundException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

@Service
@Transactional
public class MenuService {

    private final MenuItemRepository repo;

    public MenuService(MenuItemRepository repo) {
        this.repo = repo;
    }

    @Transactional(readOnly = true)
    public List<MenuItem> list(UUID partnerId) {
        return repo.findByPartnerIdAndArchivedFalse(partnerId);
    }

    @Transactional(readOnly = true)
    public MenuItem byId(UUID id) {
        return repo.findById(id).orElseThrow(() -> new NotFoundException("MenuItem", id.toString()));
    }

    @Transactional(readOnly = true)
    public List<MenuItem> lowStock(UUID partnerId, int threshold) {
        return repo.findLowStock(partnerId, threshold);
    }

    public MenuItem create(UUID partnerId, MenuDtos.CreateItemRequest req) {
        MenuItem m = new MenuItem(partnerId, req.name(), req.price(), MenuSource.MANUAL);
        m.setDescription(req.description());
        m.setCategory(req.category());
        List<String> photos = cleanPhotos(req.imageUrls());
        if (photos != null && !photos.isEmpty()) {
            m.setImageUrl(photos.get(0));
            m.setExtraImageUrls(photos.subList(1, photos.size()));
        } else {
            m.setImageUrl(req.imageUrl());
        }
        if (req.stockQuantity() != null) m.setStockQuantity(req.stockQuantity());
        if (req.externalId() != null) m.setExternalId(req.externalId());
        if (Boolean.TRUE.equals(req.hidden())) m.setHidden(true);
        return repo.save(m);
    }

    /**
     * Частичное обновление. У позиции из кассы изменённые название, описание, фото,
     * категория и видимость помечаются как ручные — синхронизация их больше не трогает.
     * Цену и остаток касса по-прежнему обновляет.
     */
    public MenuItem update(UUID partnerId, UUID itemId, MenuDtos.UpdateItemRequest req) {
        MenuItem m = owned(partnerId, itemId);
        boolean fromPos = m.getSource() == MenuSource.POS;
        if (req.name() != null) {
            String name = req.name().trim();
            if (name.isEmpty()) throw new FoodSaveException("BAD_REQUEST", "Название не может быть пустым");
            if (!name.equals(m.getName())) {
                m.setName(name);
                if (fromPos) m.lock(MenuItem.F_NAME);
            }
        }
        if (req.description() != null) {
            String v = blankToNull(req.description());
            if (!Objects.equals(v, m.getDescription())) {
                m.setDescription(v);
                if (fromPos) m.lock(MenuItem.F_DESCRIPTION);
            }
        }
        if (req.category() != null) {
            String v = blankToNull(req.category());
            if (!Objects.equals(v, m.getCategory())) {
                m.setCategory(v);
                if (fromPos) m.lock(MenuItem.F_CATEGORY);
            }
        }
        List<String> photos = cleanPhotos(req.imageUrls());
        if (photos != null) {
            // Галерея целиком: первое фото — основное, остальные — дополнительные.
            String main = photos.isEmpty() ? null : photos.get(0);
            if (!Objects.equals(main, m.getImageUrl())) {
                m.setImageUrl(main);
                if (fromPos) m.lock(MenuItem.F_IMAGE);
            }
            m.setExtraImageUrls(photos.isEmpty() ? List.of() : photos.subList(1, photos.size()));
        } else if (req.imageUrl() != null) {
            String v = blankToNull(req.imageUrl());
            if (!Objects.equals(v, m.getImageUrl())) {
                m.setImageUrl(v);
                if (fromPos) m.lock(MenuItem.F_IMAGE);
            }
        }
        if (req.hidden() != null && req.hidden() != m.isHidden()) {
            m.setHidden(req.hidden());
            if (fromPos) m.lock(MenuItem.F_HIDDEN);
        }
        if (req.price() != null) m.setPrice(req.price());
        if (req.stockQuantity() != null) m.setStockQuantity(req.stockQuantity());
        return m;
    }

    /**
     * «Вернуть из кассы»: снимает ручные правки и сразу подставляет последние значения
     * из кассы (если они уже известны; иначе подтянутся при следующей синхронизации).
     */
    public MenuItem resetOverrides(UUID partnerId, UUID itemId, List<String> fields) {
        MenuItem m = owned(partnerId, itemId);
        Set<String> target = fields == null || fields.isEmpty()
                ? new HashSet<>(m.getLockedFields())
                : new HashSet<>(fields);
        for (String f : target) {
            if (!m.isLocked(f)) continue;
            m.unlock(f);
            switch (f) {
                case MenuItem.F_NAME -> { if (m.getPosName() != null) m.setName(m.getPosName()); }
                case MenuItem.F_DESCRIPTION -> { if (m.getPosDescription() != null) m.setDescription(m.getPosDescription()); }
                case MenuItem.F_IMAGE -> { if (m.getPosImageUrl() != null) m.setImageUrl(m.getPosImageUrl()); }
                case MenuItem.F_HIDDEN -> { if (m.getPosHidden() != null) m.setHidden(m.getPosHidden()); }
                // Категорию из кассы задаёт category_external_id — ручную просто убираем.
                case MenuItem.F_CATEGORY -> m.setCategory(null);
                default -> { }
            }
        }
        return m;
    }

    private MenuItem owned(UUID partnerId, UUID itemId) {
        MenuItem m = byId(itemId);
        if (!m.getPartnerId().equals(partnerId)) {
            throw new FoodSaveException("FORBIDDEN", "Item belongs to another partner");
        }
        return m;
    }

    private static String blankToNull(String v) {
        return v == null || v.isBlank() ? null : v.trim();
    }

    public void archive(UUID partnerId, UUID itemId) {
        archive(partnerId, itemId, null);
    }

    /** Мягкое удаление: строка остаётся, отмечаем кто, когда и почему. */
    public void archive(UUID partnerId, UUID itemId, String reason) {
        MenuItem m = owned(partnerId, itemId);
        if (m.isArchived()) return;
        var jwt = kz.foodsave.shared.security.SecurityUtils.currentJwt();
        UUID by = kz.foodsave.shared.security.SecurityUtils.currentKeycloakId().map(UUID::fromString).orElse(null);
        String byName = jwt.map(j -> j.getClaimAsString("email"))
                .or(() -> jwt.map(j -> j.getClaimAsString("preferred_username"))).orElse(null);
        m.archive(by, byName, reason == null || reason.isBlank() ? null : reason.trim());
    }

    /** Все позиции заведения, включая удалённые (админка). */
    /** Все живые позиции всех заведений — для общего раздела «Меню» в админке. */
    @Transactional(readOnly = true)
    public List<MenuItem> listAll() {
        return repo.findByArchivedFalseOrderByPartnerIdAscNameAsc();
    }

    public List<MenuItem> listWithDeleted(UUID partnerId) {
        return repo.findByPartnerId(partnerId);
    }

    public MenuItem upsertFromPos(UUID partnerId, String externalId, String name, java.math.BigDecimal price, int stock) {
        return upsertFromPos(partnerId, externalId, null, name, null, price, stock,
                null, 0, 0, false);
    }

    /**
     * Полный upsert из POS-события. Все нечёткие поля nullable.
     */
    public MenuItem upsertFromPos(UUID partnerId,
                                  String externalId,
                                  String categoryExternalId,
                                  String name,
                                  String description,
                                  java.math.BigDecimal price,
                                  int stock,
                                  String imageUrl,
                                  int weightGrams,
                                  int caloriesKcal,
                                  boolean hidden) {
        MenuItem m = repo.findByPartnerIdAndExternalId(partnerId, externalId).orElse(null);
        if (m == null) {
            m = new MenuItem(partnerId, name, price, MenuSource.POS);
            m.setExternalId(externalId);
        } else {
            // Ручные правки (locked_fields) касса не перезаписывает; цену и остаток — всегда.
            if (!m.isLocked(MenuItem.F_NAME)) m.setName(name);
            m.setPrice(price);
            m.setSource(MenuSource.POS);
        }
        m.rememberPosValues(name, description, imageUrl, hidden);
        m.setStockQuantity(stock);
        m.setCategoryExternalId(categoryExternalId);
        if (description != null && !m.isLocked(MenuItem.F_DESCRIPTION)) m.setDescription(description);
        if (imageUrl != null && !m.isLocked(MenuItem.F_IMAGE)) m.setImageUrl(imageUrl);
        if (weightGrams > 0) m.setWeightGrams(weightGrams);
        if (caloriesKcal > 0) m.setCaloriesKcal(caloriesKcal);
        if (!m.isLocked(MenuItem.F_HIDDEN)) m.setHidden(hidden);
        return repo.save(m);
    }

    /** Фото из запроса без пустых строк и повторов; null — галерею не передавали. */
    private static List<String> cleanPhotos(List<String> urls) {
        if (urls == null) return null;
        List<String> out = new java.util.ArrayList<>();
        for (String url : urls) {
            if (url != null && !url.isBlank() && !out.contains(url.trim())) out.add(url.trim());
        }
        return out;
    }
}
