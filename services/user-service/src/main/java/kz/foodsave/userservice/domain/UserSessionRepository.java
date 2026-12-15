package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface UserSessionRepository extends JpaRepository<UserSession, UUID> {

    List<UserSession> findByUserIdAndRevokedAtIsNull(UUID userId);

    /**
     * Когда покупателя последний раз видели: максимум по его устройствам.
     *
     * Список покупателей в админке показывает «был вчера» прямо в строке,
     * поэтому берём всю страницу одним запросом, а не по сессии на человека.
     */
    @Query("""
            SELECT s.userId, MAX(s.lastSeenAt)
            FROM UserSession s
            WHERE s.userId IN :userIds
            GROUP BY s.userId
            """)
    List<Object[]> lastSeenByUsers(@org.springframework.data.repository.query.Param("userIds")
                                   java.util.Collection<UUID> userIds);

    /** Сколько людей заходило в приложение после указанного момента. */
    @Query("SELECT COUNT(DISTINCT s.userId) FROM UserSession s WHERE s.lastSeenAt >= :since")
    long countActiveSince(@org.springframework.data.repository.query.Param("since") java.time.Instant since);

    org.springframework.data.domain.Page<UserSession> findByRevokedAtIsNullOrderByLastSeenAtDesc(
            org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<UserSession> findByUserIdOrderByLastSeenAtDesc(
            UUID userId, org.springframework.data.domain.Pageable pageable);

    @Modifying
    @Query("UPDATE UserSession s SET s.revokedAt = :now, s.revokeReason = :reason " +
            "WHERE s.userId = :userId AND s.revokedAt IS NULL")
    int revokeAllByUserId(@Param("userId") UUID userId,
                          @Param("now") Instant now,
                          @Param("reason") String reason);
}
