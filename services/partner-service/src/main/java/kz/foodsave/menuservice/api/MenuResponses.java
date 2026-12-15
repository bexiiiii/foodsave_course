package kz.foodsave.menuservice.api;

import kz.foodsave.menuservice.api.dto.MenuDtos;
import kz.foodsave.menuservice.application.PosCategoryService;
import kz.foodsave.menuservice.domain.MenuItem;
import kz.foodsave.menuservice.domain.PosCategoryEntity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Ответы с подставленным названием категории из кассы (categoryName). */
final class MenuResponses {
    private MenuResponses() {}

    static List<MenuDtos.MenuItemResponse> list(List<MenuItem> items, PosCategoryService categories, UUID partnerId) {
        Map<String, String> names = categoryNames(categories, partnerId);
        return items.stream().map(m -> MenuDtos.MenuItemResponse.from(m, names)).toList();
    }

    /** Позиции разных заведений: названия кассовых категорий берутся по каждому заведению один раз. */
    static List<MenuDtos.MenuItemResponse> listAll(List<MenuItem> items, PosCategoryService categories) {
        Map<UUID, Map<String, String>> byPartner = new HashMap<>();
        return items.stream().map(m -> MenuDtos.MenuItemResponse.from(m,
                m.getCategoryExternalId() == null ? Map.of()
                        : byPartner.computeIfAbsent(m.getPartnerId(), id -> categoryNames(categories, id)))).toList();
    }

    static MenuDtos.MenuItemResponse one(MenuItem item, PosCategoryService categories, UUID partnerId) {
        return MenuDtos.MenuItemResponse.from(item,
                item.getCategoryExternalId() == null ? Map.of() : categoryNames(categories, partnerId));
    }

    private static Map<String, String> categoryNames(PosCategoryService categories, UUID partnerId) {
        Map<String, String> out = new HashMap<>();
        for (PosCategoryEntity c : categories.visibleByPartner(partnerId)) {
            out.put(c.getExternalId(), c.getName());
        }
        return out;
    }
}
