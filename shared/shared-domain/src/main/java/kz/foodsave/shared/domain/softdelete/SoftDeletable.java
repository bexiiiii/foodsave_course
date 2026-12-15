package kz.foodsave.shared.domain.softdelete;

import java.util.UUID;

/** Сущность с мягким удалением: {@link #deletion()} никогда не null. */
public interface SoftDeletable {

    SoftDeletion deletion();

    default boolean isDeleted() {
        return deletion() != null && deletion().isDeleted();
    }

    default void markDeleted(UUID actorId, String actorName, String reason) {
        deletion().mark(actorId, actorName, reason);
    }

    default void restore() {
        deletion().clear();
    }
}
