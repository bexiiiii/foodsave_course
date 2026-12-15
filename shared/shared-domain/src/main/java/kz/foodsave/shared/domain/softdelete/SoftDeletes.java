package kz.foodsave.shared.domain.softdelete;

import org.springframework.data.jpa.domain.Specification;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.UUID;

/** Помощники для списков с мягким удалением. */
public final class SoftDeletes {

    private SoftDeletes() {}

    /** Атрибут JPA-пути к дате удаления: {@code deletion.deletedAt}. */
    public static final String DELETED_AT = "deletedAt";
    public static final String EMBEDDED = "deletion";

    /** Без удалённых, если includeDeleted = false; удалённые — в конце списка. */
    public static <T extends SoftDeletable> List<T> visible(Collection<T> items, boolean includeDeleted) {
        return items.stream()
                .filter(x -> includeDeleted || !x.isDeleted())
                .sorted((a, b) -> Boolean.compare(a.isDeleted(), b.isDeleted()))
                .toList();
    }

    /** Specification «не удалено» для JpaSpecificationExecutor. */
    public static <T> Specification<T> notDeleted() {
        return (root, q, cb) -> cb.isNull(root.get(EMBEDDED).get(DELETED_AT));
    }

    /** Specification: все, если includeDeleted, иначе только живые. */
    public static <T> Specification<T> scope(boolean includeDeleted) {
        return includeDeleted ? (root, q, cb) -> cb.conjunction() : notDeleted();
    }

    /** DTO-представление отметки для API (null, если не удалено). */
    public record DeletionView(Instant deletedAt, UUID deletedBy, String deletedByName, String deleteReason) {
        public static DeletionView of(SoftDeletion d) {
            return d == null || !d.isDeleted() ? null
                    : new DeletionView(d.getDeletedAt(), d.getDeletedBy(), d.getDeletedByName(), d.getDeleteReason());
        }
    }
}
