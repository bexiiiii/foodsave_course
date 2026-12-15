package kz.foodsave.shared.domain.event.pos;

import java.util.UUID;

/**
 * Категория меню из POS. Публикуется до позиций (чтобы listener мог
 * установить FK на категорию при upsert'е item).
 */
public record PosCategorySyncedEvent(
        UUID partnerId,
        String adapterName,
        String externalId,
        String parentExternalId,
        String name,
        int sortOrder,
        boolean hidden
) {}
