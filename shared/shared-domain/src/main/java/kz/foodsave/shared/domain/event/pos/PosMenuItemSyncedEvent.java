package kz.foodsave.shared.domain.event.pos;

import java.math.BigDecimal;
import java.util.UUID;

/**
 * Полное событие синхронизации одной позиции из POS. Публикуется адаптером,
 * получает menu-service для upsert в menu.menu_items.
 */
public record PosMenuItemSyncedEvent(
        UUID partnerId,
        String adapterName,
        String externalId,
        String categoryExternalId,
        String name,
        String description,
        BigDecimal price,
        int stockQuantity,
        String imageUrl,
        int weightGrams,
        int caloriesKcal,
        boolean hidden
) {}
