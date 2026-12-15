package kz.foodsave.posservice.adapter;

import java.math.BigDecimal;
import java.util.List;

/**
 * Группа модификаторов позиции (например «Соус», «Размер»).
 * В Poster это `modifications` -> внутри `modificator_selectoptions`.
 */
public record PosModifier(
        String groupExternalId,
        String groupName,
        boolean required,
        int minSelect,
        int maxSelect,
        List<Option> options
) {
    public record Option(
            String externalId,
            String name,
            BigDecimal extraPrice
    ) {}
}
