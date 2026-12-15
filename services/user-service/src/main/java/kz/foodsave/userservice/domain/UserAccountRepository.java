package kz.foodsave.userservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface UserAccountRepository extends JpaRepository<UserAccount, UUID> {
    Optional<UserAccount> findByKeycloakId(UUID keycloakId);
    java.util.List<UserAccount> findByKeycloakIdIn(java.util.Collection<UUID> keycloakIds);
    Optional<UserAccount> findByFoodsaveId(String foodsaveId);
    Optional<UserAccount> findByTelegramUserId(String telegramUserId);
    List<UserAccount> findByIdIn(List<UUID> ids);

    /**
     * Ищет и по собственному id, и по keycloak_id: вызывающие держат разные
     * идентификаторы одного человека — в partner_staff, например, лежит только
     * keycloak-id, — а в контракте поле называется просто user_ids.
     */
    @org.springframework.data.jpa.repository.Query(
            "SELECT u FROM UserAccount u WHERE u.id IN :ids OR u.keycloakId IN :ids")
    List<UserAccount> findByAnyId(@org.springframework.data.repository.query.Param("ids") List<UUID> ids);

    /**
     * Сводка по людям: сколько всего, сколько включено, сколько пришло за
     * сутки, за неделю и за месяц.
     *
     * <p>Админка открывает раздел «Покупатели» ради этих пяти чисел, а не
     * ради первой страницы списка; тянуть десятки тысяч строк на клиент,
     * чтобы их посчитать, нельзя.</p>
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT COUNT(u),
                   SUM(CASE WHEN u.active = true THEN 1 ELSE 0 END),
                   SUM(CASE WHEN u.createdAt >= :dayAgo THEN 1 ELSE 0 END),
                   SUM(CASE WHEN u.createdAt >= :weekAgo THEN 1 ELSE 0 END),
                   SUM(CASE WHEN u.createdAt >= :monthAgo THEN 1 ELSE 0 END)
            FROM UserAccount u
            """)
    Object[] registrationSummary(
            @org.springframework.data.repository.query.Param("dayAgo") java.time.Instant dayAgo,
            @org.springframework.data.repository.query.Param("weekAgo") java.time.Instant weekAgo,
            @org.springframework.data.repository.query.Param("monthAgo") java.time.Instant monthAgo);

    /**
     * Тепловые ячейки последнего известного положения. Город остаётся
     * подписью, но не участвует в расчёте координат: многие клиенты дают
     * точную геолокацию до того, как определили или выбрали город.
     */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT u.last_city_id,
                   COUNT(*),
                   SUM(CASE WHEN u.is_active = true THEN 1 ELSE 0 END),
                   AVG(u.last_latitude),
                   AVG(u.last_longitude)
            FROM users.users u
            WHERE u.last_latitude IS NOT NULL AND u.last_longitude IS NOT NULL
            GROUP BY u.last_city_id,
                     ROUND(CAST(u.last_latitude AS numeric), 2),
                     ROUND(CAST(u.last_longitude AS numeric), 2)
            """, nativeQuery = true)
    List<Object[]> densityByCity();


    /** Номер может быть у нескольких аккаунтов (неподтверждённые копии) — берите списком. */
    java.util.List<UserAccount> findAllByPhone(String phone);

    /** Вход по номеру — только подтверждённый, самый ранний аккаунт. */
    java.util.Optional<UserAccount> findFirstByPhoneAndPhoneVerifiedTrueOrderByCreatedAtAsc(String phone);

    /** Страница keycloak-id активных неудалённых людей по возрастанию — для рассылок во входящие. */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT u.keycloak_id FROM users.users u
            WHERE u.is_active = TRUE AND u.deleted_at IS NULL
              AND (CAST(:after AS uuid) IS NULL OR u.keycloak_id > CAST(:after AS uuid))
            ORDER BY u.keycloak_id
            LIMIT :limit
            """, nativeQuery = true)
    List<UUID> activeKeycloakIdsAfter(@org.springframework.data.repository.query.Param("after") String after,
                                      @org.springframework.data.repository.query.Param("limit") int limit);

    @org.springframework.data.jpa.repository.Query(
            value = "SELECT nextval('users.foodsave_id_seq')", nativeQuery = true)
    long nextFoodsaveIdSequence();

    @org.springframework.data.jpa.repository.Modifying
    @org.springframework.data.jpa.repository.Query(value = """
            INSERT INTO users.users (
                id, keycloak_id, foodsave_id, phone, email, first_name, last_name,
                locale, is_active, created_at, updated_at
            ) VALUES (
                :id, :keycloakId, :foodsaveId, :phone, :email, :firstName, :lastName,
                :locale, TRUE, NOW(), NOW()
            )
            ON CONFLICT (keycloak_id) DO NOTHING
            """, nativeQuery = true)
    int createFromIdentityIfAbsent(
            @org.springframework.data.repository.query.Param("id") UUID id,
            @org.springframework.data.repository.query.Param("keycloakId") UUID keycloakId,
            @org.springframework.data.repository.query.Param("foodsaveId") String foodsaveId,
            @org.springframework.data.repository.query.Param("phone") String phone,
            @org.springframework.data.repository.query.Param("email") String email,
            @org.springframework.data.repository.query.Param("firstName") String firstName,
            @org.springframework.data.repository.query.Param("lastName") String lastName,
            @org.springframework.data.repository.query.Param("locale") String locale);

    // :pattern всегда non-null ("%текст%" в lower-case) — NULL-параметры в LIKE дают
    // у Postgres ошибку lower(bytea). Кейс "без поиска" — отдельные методы ниже.
    @org.springframework.data.jpa.repository.Query("""
            SELECT u FROM UserAccount u
            WHERE (LOWER(u.email) LIKE :pattern
                   OR LOWER(u.firstName) LIKE :pattern
                   OR LOWER(u.lastName) LIKE :pattern
                   OR u.phone LIKE :pattern
                   OR LOWER(u.foodsaveId) LIKE :pattern)
              AND (u.active = :active OR :activeIsNull = TRUE)
            ORDER BY u.createdAt DESC
            """)
    org.springframework.data.domain.Page<UserAccount> adminSearch(
            @org.springframework.data.repository.query.Param("pattern") String pattern,
            @org.springframework.data.repository.query.Param("active") boolean active,
            @org.springframework.data.repository.query.Param("activeIsNull") boolean activeIsNull,
            org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<UserAccount> findAllByOrderByCreatedAtDesc(
            org.springframework.data.domain.Pageable pageable);

    org.springframework.data.domain.Page<UserAccount> findByActiveOrderByCreatedAtDesc(
            boolean active, org.springframework.data.domain.Pageable pageable);

    /**
     * Список для админки с фильтрами по городу и дате регистрации и сортировкой
     * по дате регистрации, последнему входу или trust score.
     *
     * <p>Все параметры non-null: строковые NULL у Postgres в LIKE дают lower(bytea),
     * поэтому «без поиска» — флаг {@code hasQuery}, а необязательные uuid/даты
     * приходят строками и приводятся CAST'ом (как в {@link #activeKeycloakIdsAfter}).
     * Последний вход — максимум по сессиям, ключ сессии — keycloak_id.</p>
     *
     * @param sortKey {@code поле,НАПРАВЛЕНИЕ}: createdAt|lastSeenAt|trustScore и ASC|DESC;
     *                всё прочее — created_at DESC, как раньше
     */
    @org.springframework.data.jpa.repository.Query(value = """
            SELECT u.* FROM users.users u
            LEFT JOIN LATERAL (
                SELECT MAX(s.last_seen_at) AS seen
                FROM users.user_sessions s
                WHERE s.user_id = u.keycloak_id
            ) ls ON TRUE
            WHERE (:hasQuery = FALSE
                   OR LOWER(u.email) LIKE :pattern
                   OR LOWER(u.first_name) LIKE :pattern
                   OR LOWER(u.last_name) LIKE :pattern
                   OR u.phone LIKE :pattern
                   OR LOWER(u.foodsave_id) LIKE :pattern)
              AND (:activeIsNull = TRUE OR u.is_active = :active)
              AND (CAST(:cityId AS uuid) IS NULL OR u.last_city_id = CAST(:cityId AS uuid))
              AND (CAST(:createdFrom AS timestamptz) IS NULL OR u.created_at >= CAST(:createdFrom AS timestamptz))
              AND (CAST(:createdTo AS timestamptz) IS NULL OR u.created_at < CAST(:createdTo AS timestamptz))
            ORDER BY
              CASE WHEN :sortKey = 'lastSeenAt,DESC' THEN ls.seen END DESC NULLS LAST,
              CASE WHEN :sortKey = 'lastSeenAt,ASC' THEN ls.seen END ASC NULLS LAST,
              CASE WHEN :sortKey = 'trustScore,DESC' THEN u.trust_score END DESC,
              CASE WHEN :sortKey = 'trustScore,ASC' THEN u.trust_score END ASC,
              CASE WHEN :sortKey = 'createdAt,ASC' THEN u.created_at END ASC,
              u.created_at DESC,
              u.id
            """,
            countQuery = """
            SELECT COUNT(*) FROM users.users u
            WHERE (:hasQuery = FALSE
                   OR LOWER(u.email) LIKE :pattern
                   OR LOWER(u.first_name) LIKE :pattern
                   OR LOWER(u.last_name) LIKE :pattern
                   OR u.phone LIKE :pattern
                   OR LOWER(u.foodsave_id) LIKE :pattern)
              AND (:activeIsNull = TRUE OR u.is_active = :active)
              AND (CAST(:cityId AS uuid) IS NULL OR u.last_city_id = CAST(:cityId AS uuid))
              AND (CAST(:createdFrom AS timestamptz) IS NULL OR u.created_at >= CAST(:createdFrom AS timestamptz))
              AND (CAST(:createdTo AS timestamptz) IS NULL OR u.created_at < CAST(:createdTo AS timestamptz))
            """,
            nativeQuery = true)
    org.springframework.data.domain.Page<UserAccount> adminList(
            @org.springframework.data.repository.query.Param("pattern") String pattern,
            @org.springframework.data.repository.query.Param("hasQuery") boolean hasQuery,
            @org.springframework.data.repository.query.Param("active") boolean active,
            @org.springframework.data.repository.query.Param("activeIsNull") boolean activeIsNull,
            @org.springframework.data.repository.query.Param("cityId") String cityId,
            @org.springframework.data.repository.query.Param("createdFrom") String createdFrom,
            @org.springframework.data.repository.query.Param("createdTo") String createdTo,
            @org.springframework.data.repository.query.Param("sortKey") String sortKey,
            org.springframework.data.domain.Pageable pageable);

    /**
     * Сводка для модерации: под ограничением (то же, что trustBand RESTRICTED:
     * блок админа, срок ограничения в будущем или score ниже 40), неактивные
     * (включая удалённых) и заблокированные админом.
     */
    @org.springframework.data.jpa.repository.Query("""
            SELECT SUM(CASE WHEN (u.active = false AND u.deletedAt IS NULL)
                              OR u.restrictedUntil > :now
                              OR u.trustScore < 40 THEN 1 ELSE 0 END),
                   SUM(CASE WHEN u.active = false THEN 1 ELSE 0 END),
                   SUM(CASE WHEN u.active = false AND u.deletedAt IS NULL THEN 1 ELSE 0 END)
            FROM UserAccount u
            """)
    Object[] moderationSummary(
            @org.springframework.data.repository.query.Param("now") java.time.Instant now);

    long countByActive(boolean active);

    long countByCreatedAtGreaterThanEqual(java.time.Instant since);

    /** Кандидаты на Day-0: зарегистрировался в окне и ещё ни разу не покупал. */
    List<UserAccount> findByHasOrderedFalseAndCreatedAtBetween(java.time.Instant from, java.time.Instant to);
}
