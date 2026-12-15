package kz.foodsave.menuservice.api.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import kz.foodsave.menuservice.domain.MenuItem;
import kz.foodsave.menuservice.domain.MenuSource;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class MenuDtos {
    private MenuDtos() {}

    public record CreateItemRequest(
            @NotBlank @Size(max = 255) String name,
            @Size(max = 2000) String description,
            @Size(max = 128) String category,
            @NotNull @DecimalMin("0.00") BigDecimal price,
            @PositiveOrZero Integer stockQuantity,
            @Size(max = 500) String imageUrl,
            @Size(max = 128) String externalId,
            /** true — позиция скрыта (нет в наличии). null = видна. */
            Boolean hidden,
            /** Все фото позиции, первое — основное. Передан — заменяет imageUrl. */
            @Size(max = 10) List<@Size(max = 500) String> imageUrls
    ) {}

    /**
     * Частичное обновление: null — поле не меняется. Пустая строка в description /
     * category / imageUrl очищает поле.
     */
    public record UpdateItemRequest(
            @Size(max = 255) String name,
            @Size(max = 2000) String description,
            @Size(max = 128) String category,
            @DecimalMin("0.00") BigDecimal price,
            @PositiveOrZero Integer stockQuantity,
            @Size(max = 500) String imageUrl,
            Boolean hidden,
            /** Все фото позиции, первое — основное. Передан — заменяет галерею целиком; пустой список убирает все фото. */
            @Size(max = 10) List<@Size(max = 500) String> imageUrls
    ) {}

    /** Какие ручные правки снять; пусто/null — все. */
    public record ResetOverridesRequest(List<String> fields) {}

    public record MenuItemResponse(
            UUID id,
            UUID partnerId,
            String externalId,
            String name,
            String description,
            String category,
            BigDecimal price,
            int stockQuantity,
            String imageUrl,
            boolean archived,
            MenuSource source,
            Instant createdAt,
            Instant updatedAt,
            /** Скрыта (нет в наличии). */
            boolean hidden,
            /** Поля, исправленные вручную у позиции из кассы — синхронизация их не трогает. */
            List<String> lockedFields,
            String categoryExternalId,
            /** Категория для показа: ручная или название категории из кассы. */
            String categoryName,
            /** Мягкое удаление: когда, кто (email) и почему. У живых позиций null. */
            Instant deletedAt,
            String deletedBy,
            String deleteReason,
            /** Все фото позиции: основное (imageUrl) первым. */
            List<String> imageUrls
    ) {
        public static MenuItemResponse from(MenuItem m) {
            return from(m, Map.of());
        }

        public static MenuItemResponse from(MenuItem m, Map<String, String> posCategoryNames) {
            String categoryName = m.getCategory() != null ? m.getCategory()
                    : m.getCategoryExternalId() == null ? null
                    : posCategoryNames.get(m.getCategoryExternalId());
            return new MenuItemResponse(
                    m.getId(), m.getPartnerId(), m.getExternalId(), m.getName(),
                    m.getDescription(), m.getCategory(), m.getPrice(), m.getStockQuantity(),
                    m.getImageUrl(), m.isArchived(), m.getSource(),
                    m.getCreatedAt(), m.getUpdatedAt(),
                    m.isHidden(), List.copyOf(m.getLockedFields()),
                    m.getCategoryExternalId(), categoryName,
                    m.deletion().getDeletedAt(), m.deletion().getDeletedByName(), m.deletion().getDeleteReason(),
                    m.getImageUrls()
            );
        }
    }

    public record ImportSummary(int created, int updated, int failed) {}

    public record SyncResponse(int itemsSynced, int itemsFailed, String errorMessage) {}

    public record CategoryResponse(
            UUID id,
            UUID partnerId,
            String externalId,
            String parentExternalId,
            String name,
            int sortOrder
    ) {
        public static CategoryResponse from(kz.foodsave.menuservice.domain.PosCategoryEntity c) {
            return new CategoryResponse(c.getId(), c.getPartnerId(), c.getExternalId(),
                    c.getParentExternalId(), c.getName(), c.getSortOrder());
        }
    }
}
