package kz.foodsave.posservice.adapter;

/**
 * Категория меню в POS.
 *
 * @param externalId        стабильный id в POS
 * @param parentExternalId  id родительской категории (если есть дерево); null для корня
 * @param name              имя категории
 * @param sortOrder         порядок отображения
 * @param hidden            скрыта в POS
 */
public record PosCategory(
        String externalId,
        String parentExternalId,
        String name,
        int sortOrder,
        boolean hidden
) {}
