package kz.foodsave.posservice.adapter;

import java.math.BigDecimal;
import java.util.List;

/**
 * Полное описание позиции меню из POS-системы. Все поля кроме externalId/name
 * могут быть null — конкретный адаптер заполняет, что доступно.
 *
 * @param externalId         стабильный ID в POS
 * @param categoryExternalId ID категории в POS (для связи с PosCategory)
 * @param name               имя продукта (основная локаль POS)
 * @param description        описание / состав
 * @param price              цена (нормализованная BigDecimal в валюте партнёра)
 * @param stockQuantity      остаток (сумма по всем складам)
 * @param imageUrl           URL изображения (CDN POS-системы)
 * @param weightGrams        вес позиции в граммах (для FoodSave Score; 0 если неизвестно)
 * @param caloriesKcal       калорийность ккал (опционально)
 * @param hidden             скрыта в POS — у нас → archived
 * @param modifiers          группы модификаторов
 */
public record PosMenuItem(
        String externalId,
        String categoryExternalId,
        String name,
        String description,
        BigDecimal price,
        int stockQuantity,
        String imageUrl,
        int weightGrams,
        int caloriesKcal,
        boolean hidden,
        List<PosModifier> modifiers
) {
    /** Compat ctor для адаптеров без расширенных данных (Jowi). */
    public PosMenuItem(String externalId, String name, String categoryExternalId,
                       BigDecimal price, int stockQuantity) {
        this(externalId, categoryExternalId, name, null, price, stockQuantity,
                null, 0, 0, false, List.of());
    }
}
