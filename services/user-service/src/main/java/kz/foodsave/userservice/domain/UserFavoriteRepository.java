package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserFavoriteRepository extends JpaRepository<UserFavorite, UUID> {
    List<UserFavorite> findByUserIdOrderByCreatedAtDesc(UUID userId);
    Optional<UserFavorite> findByUserIdAndTargetTypeAndTargetId(UUID userId, UserFavorite.TargetType type, UUID targetId);

    /** Кто добавил это заведение в избранное — для «заведение снова выставило боксы». */
    List<UserFavorite> findByTargetTypeAndTargetId(UserFavorite.TargetType type, UUID targetId);

    /**
     * Keycloak-id тех, кто добавил заведение в избранное. Избранное хранит
     * внутренний users.id, а устройства и входящие в notification-service
     * записаны на Keycloak-id — с внутренним id пуш не находил ни одного телефона.
     */
    @org.springframework.data.jpa.repository.Query("""
            select u.keycloakId from UserFavorite f, UserAccount u
             where u.id = f.userId and f.targetType = :type and f.targetId = :targetId
               and u.active = true and u.deletedAt is null
            """)
    List<UUID> favoriterKeycloakIds(@org.springframework.data.repository.query.Param("type") UserFavorite.TargetType type,
                                    @org.springframework.data.repository.query.Param("targetId") UUID targetId);
}
