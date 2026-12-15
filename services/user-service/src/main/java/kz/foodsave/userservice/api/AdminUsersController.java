package kz.foodsave.userservice.api;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import kz.foodsave.shared.domain.exception.FoodSaveException;
import kz.foodsave.userservice.application.UserModerationService;
import kz.foodsave.userservice.domain.UserAccount;
import kz.foodsave.userservice.domain.UserAccountRepository;
import kz.foodsave.userservice.domain.UserSession;
import kz.foodsave.userservice.domain.UserSessionRepository;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Pageable;
import org.springframework.data.domain.Sort;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** Admin: список пользователей (screen 51) + сессии/устройства (screen 123). */
@RestController
@RequestMapping("/api/v1/admin")
@Tag(name = "Users & Sessions (Admin)")
@PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN','SUPPORT_MANAGER')")
public class AdminUsersController {

    /** Даты фильтра — календарные дни в Казахстане. */
    private static final ZoneId ZONE = ZoneId.of("Asia/Almaty");
    private static final int LOOKUP_LIMIT = 200;
    private static final Set<String> SORT_FIELDS = Set.of("createdAt", "lastSeenAt", "trustScore");

    private final UserAccountRepository users;
    private final UserSessionRepository sessions;
    private final UserModerationService moderation;

    public AdminUsersController(UserAccountRepository users, UserSessionRepository sessions,
                                UserModerationService moderation) {
        this.users = users;
        this.sessions = sessions;
        this.moderation = moderation;
    }

    /**
     * Строка списка покупателей.
     *
     * Кроме контактов сразу отдаём город и день последнего входа: админ
     * смотрит список, чтобы понять, кто и откуда пользуется приложением,
     * и открывать карточку ради двух этих полей не должен.
     */
    public record AdminUserRow(UUID id, String foodsaveId, String phone, String email,
                               String firstName, String lastName, boolean active,
                               String locale, Instant createdAt, UUID lastCityId,
                               String lastAddress, Instant lastSeenAt,
                               int trustScore, String trustBand, Instant restrictedUntil,
                               UUID keycloakId, boolean blocked) {
        static AdminUserRow from(UserAccount u, Instant lastSeenAt) {
            return new AdminUserRow(u.getId(), u.getFoodsaveId(), u.getPhone(), u.getEmail(),
                    u.getFirstName(), u.getLastName(), u.isActive(), u.getLocale(), u.getCreatedAt(),
                    u.getLastCityId(), u.getLastAddress(), lastSeenAt,
                    u.getTrustScore(), u.trustBand().name(), u.getRestrictedUntil(),
                    u.getKeycloakId(), u.isBlocked());
        }
    }

    /**
     * Список покупателей.
     *
     * <p>Фильтры {@code cityId} (последний город), {@code createdFrom}/{@code createdTo}
     * (ISO-дата, обе границы включительно по времени Алматы; можно и ISO-момент)
     * и сортировка {@code sort=createdAt|lastSeenAt|trustScore[,asc|desc]}. Без них
     * запрос прежний: свежие регистрации сверху.</p>
     */
    @Operation(summary = "Список пользователей (поиск по имени/email/телефону/FoodSave ID)")
    @GetMapping("/users")
    public Page<AdminUserRow> listUsers(@RequestParam(required = false) String q,
                                        @RequestParam(required = false) Boolean active,
                                        @RequestParam(required = false) UUID cityId,
                                        @RequestParam(required = false) String createdFrom,
                                        @RequestParam(required = false) String createdTo,
                                        Pageable pageable) {
        String sortKey = sortKey(pageable.getSort());
        // Сортировку разбираем сами: Pageable с полем lastSeenAt сломал бы JPQL-запросы ниже.
        Pageable paging = PageRequest.of(pageable.getPageNumber(), pageable.getPageSize());
        Page<kz.foodsave.userservice.domain.UserAccount> page;
        boolean extended = cityId != null || notBlank(createdFrom) || notBlank(createdTo)
                || !"createdAt,DESC".equals(sortKey);
        if (extended) {
            boolean hasQuery = notBlank(q);
            page = users.adminList(
                    hasQuery ? "%" + q.trim().toLowerCase() + "%" : "%",
                    hasQuery,
                    active != null && active, active == null,
                    cityId == null ? null : cityId.toString(),
                    boundary(createdFrom, false, "createdFrom"),
                    boundary(createdTo, true, "createdTo"),
                    sortKey, paging);
        } else if (q == null || q.isBlank()) {
            page = (active == null)
                    ? users.findAllByOrderByCreatedAtDesc(paging)
                    : users.findByActiveOrderByCreatedAtDesc(active, paging);
        } else {
            String pattern = "%" + q.trim().toLowerCase() + "%";
            page = users.adminSearch(pattern, active != null && active, active == null, paging);
        }
        Map<UUID, Instant> lastSeen = lastSeen(page.getContent());
        return page.map(u -> AdminUserRow.from(u, lastSeen.get(u.getKeycloakId())));
    }

    /** {@code поле,НАПРАВЛЕНИЕ}; неизвестные поля молча игнорируем, как было до фильтров. */
    static String sortKey(Sort sort) {
        for (Sort.Order o : sort) {
            if (SORT_FIELDS.contains(o.getProperty())) {
                return o.getProperty() + "," + o.getDirection().name();
            }
        }
        return "createdAt,DESC";
    }

    /**
     * Граница фильтра по дате регистрации в виде ISO-момента для CAST в timestamptz.
     * Дата {@code 2026-10-01} — начало дня по Алматы; для верхней границы — начало
     * следующего дня (запрос сравнивает строго меньше), так день входит целиком.
     */
    static String boundary(String raw, boolean upper, String name) {
        if (!notBlank(raw)) return null;
        String v = raw.trim();
        try {
            if (v.length() == 10) {
                LocalDate d = LocalDate.parse(v);
                return (upper ? d.plusDays(1) : d).atStartOfDay(ZONE).toInstant().toString();
            }
            return java.time.OffsetDateTime.parse(v).toInstant().toString();
        } catch (DateTimeParseException e) {
            throw new FoodSaveException("VALIDATION_ERROR", name + " must be an ISO date (yyyy-MM-dd)");
        }
    }

    private static boolean notBlank(String s) { return s != null && !s.isBlank(); }

    /**
     * Имя по id для заказов, возвратов и тикетов: там лежит только keycloak id
     * (customerId/userId). Можно прислать и внутренние id ({@code ids}).
     * Неизвестные id молча пропускаются. Телефон — как в списке, без маски.
     */
    public record UserLookupRow(UUID keycloakId, UUID id, String foodsaveId,
                                String firstName, String lastName, String phone, String email,
                                boolean active, boolean blocked) {
        static UserLookupRow from(UserAccount u) {
            return new UserLookupRow(u.getKeycloakId(), u.getId(), u.getFoodsaveId(),
                    u.getFirstName(), u.getLastName(), u.getPhone(), u.getEmail(),
                    u.isActive(), u.isBlocked());
        }
    }

    @Operation(summary = "Имена покупателей по keycloak id и/или id учётной записи (до 200 за раз)")
    @GetMapping("/users/lookup")
    public List<UserLookupRow> lookup(@RequestParam(required = false) List<UUID> keycloakIds,
                                      @RequestParam(required = false) List<UUID> ids) {
        Set<UUID> kc = new LinkedHashSet<>(keycloakIds == null ? List.of() : keycloakIds);
        Set<UUID> own = new LinkedHashSet<>(ids == null ? List.of() : ids);
        kc.remove(null);
        own.remove(null);
        if (kc.size() + own.size() > LOOKUP_LIMIT) {
            throw new FoodSaveException("VALIDATION_ERROR", "At most " + LOOKUP_LIMIT + " ids per request");
        }
        Map<UUID, UserAccount> found = new LinkedHashMap<>();
        if (!kc.isEmpty()) {
            for (UserAccount u : users.findByKeycloakIdIn(kc)) found.put(u.getId(), u);
        }
        if (!own.isEmpty()) {
            for (UserAccount u : users.findByIdIn(new ArrayList<>(own))) found.putIfAbsent(u.getId(), u);
        }
        return found.values().stream().map(UserLookupRow::from).toList();
    }

    /**
     * Последний вход по каждому покупателю страницы — одним запросом на страницу.
     * Сессии хранят Keycloak id (JWT sub), поэтому ключ результата — keycloakId.
     */
    private Map<UUID, Instant> lastSeen(List<UserAccount> page) {
        if (page.isEmpty()) return Map.of();
        List<UUID> ids = page.stream().map(UserAccount::getKeycloakId).toList();
        Map<UUID, Instant> result = new HashMap<>();
        for (Object[] row : sessions.lastSeenByUsers(ids)) {
            if (row[1] != null) result.put((UUID) row[0], (Instant) row[1]);
        }
        return result;
    }

    /**
     * Сводка по людям для шапки раздела.
     *
     * @param total     всего заведено учётных записей
     * @param active    из них не отключены
     * @param today     пришли за последние сутки
     * @param week      за семь дней
     * @param month     за тридцать дней
     * @param seenToday заходили в приложение за сутки
     * @param restricted под ограничением броней: trustBand RESTRICTED (блок админа,
     *                   restrictedUntil в будущем или score ниже 40)
     * @param inactive  выключены (заблокированные админом и удалённые)
     * @param blocked   заблокированы админом бессрочно
     */
    public record UsersSummary(long total, long active, long today, long week, long month,
                               long seenToday, long restricted, long inactive, long blocked) {}

    @Operation(summary = "Сводка по покупателям: сколько всего, активных и новых")
    @GetMapping("/users/summary")
    public UsersSummary usersSummary() {
        Instant now = Instant.now();
        Object[] row = users.registrationSummary(
                now.minus(1, ChronoUnit.DAYS),
                now.minus(7, ChronoUnit.DAYS),
                now.minus(30, ChronoUnit.DAYS));
        // Hibernate возвращает либо сам кортеж, либо список с одним кортежем.
        Object[] r = unwrap(row);
        Object[] m = unwrap(users.moderationSummary(now));
        return new UsersSummary(
                num(r, 0), num(r, 1), num(r, 2), num(r, 3), num(r, 4),
                sessions.countActiveSince(now.minus(1, ChronoUnit.DAYS)),
                num(m, 0), num(m, 1), num(m, 2));
    }

    private static Object[] unwrap(Object[] row) {
        return (row.length == 1 && row[0] instanceof Object[] inner) ? inner : row;
    }

    private static long num(Object[] row, int i) {
        return row.length > i && row[i] instanceof Number n ? n.longValue() : 0L;
    }

    /** Где открывают приложение: реальные зоны плотности для карты админки. */
    public record CityDensity(UUID cityId, long users, long activeUsers,
                              Double latitude, Double longitude) {}

    @Operation(summary = "Плотность покупателей по последним геоточкам")
    @GetMapping("/users/density")
    public List<CityDensity> density() {
        return users.densityByCity().stream()
                .map(r -> new CityDensity(
                        (UUID) r[0],
                        ((Number) r[1]).longValue(),
                        r[2] == null ? 0 : ((Number) r[2]).longValue(),
                        r[3] == null ? null : ((Number) r[3]).doubleValue(),
                        r[4] == null ? null : ((Number) r[4]).doubleValue()))
                .sorted((a, b) -> Long.compare(b.users(), a.users()))
                .toList();
    }

    public record AdminUserDetail(UUID id, String foodsaveId, String phone, String email,
                                  String firstName, String lastName, boolean active,
                                  String locale, Instant createdAt, UUID lastCityId,
                                  String lastAddress, Double latitude, Double longitude,
                                  Instant lastSeenAt, int trustScore, String trustBand,
                                  Instant restrictedUntil, UUID keycloakId, boolean blocked) {}

    @Operation(summary = "Профиль покупателя")
    @GetMapping("/users/{id}")
    public AdminUserDetail user(@PathVariable UUID id) {
        var u = users.findById(id).orElseThrow(
                () -> new kz.foodsave.shared.domain.exception.NotFoundException("User", id.toString()));
        return detail(u);
    }

    /**
     * @param reason причина, попадает в аудит
     * @param until  до какого момента закрыть брони; без него — бессрочно
     *               (учётная запись выключается, сессии отзываются)
     */
    public record BlockRequest(@NotBlank String reason, Instant until) {}

    public record UnblockRequest(String reason) {}

    @Operation(summary = "Заблокировать покупателя: с until — брони закрыты до срока, без — бессрочно")
    @PostMapping("/users/{id}/block")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public AdminUserDetail block(@PathVariable UUID id, @Valid @RequestBody BlockRequest req) {
        return detail(moderation.block(id, req.reason(), req.until()));
    }

    @Operation(summary = "Снять блокировку и ограничение броней")
    @PostMapping("/users/{id}/unblock")
    @PreAuthorize("hasAnyRole('ADMIN','SUPER_ADMIN')")
    public AdminUserDetail unblock(@PathVariable UUID id,
                                   @RequestBody(required = false) UnblockRequest req) {
        return detail(moderation.unblock(id, req == null ? null : req.reason()));
    }

    private AdminUserDetail detail(UserAccount u) {
        return new AdminUserDetail(u.getId(), u.getFoodsaveId(), u.getPhone(), u.getEmail(),
                u.getFirstName(), u.getLastName(), u.isActive(), u.getLocale(), u.getCreatedAt(),
                u.getLastCityId(), u.getLastAddress(),
                u.getLastLatitude() == null ? null : u.getLastLatitude().doubleValue(),
                u.getLastLongitude() == null ? null : u.getLastLongitude().doubleValue(),
                lastSeen(List.of(u)).get(u.getKeycloakId()),
                u.getTrustScore(), u.trustBand().name(), u.getRestrictedUntil(),
                u.getKeycloakId(), u.isBlocked());
    }

    /**
     * Строка таблицы сессий. userId — Keycloak id (так их пишет SessionTouchFilter);
     * имя/телефон/внутренний id покупателя добавлены, чтобы таблица не делала
     * лишних запросов на каждую строку.
     */
    public record SessionRow(UUID id, UUID userId, String deviceName, String deviceOs,
                             String appVersion, String appContext, String ipAddress,
                             Instant lastSeenAt, Instant createdAt,
                             Instant revokedAt, String revokeReason,
                             UUID accountId, String userName, String userPhone,
                             String foodsaveId) {
        static SessionRow from(UserSession s, UserAccount u) {
            String name = null;
            if (u != null) {
                String full = ((u.getFirstName() == null ? "" : u.getFirstName()) + " "
                        + (u.getLastName() == null ? "" : u.getLastName())).trim();
                name = full.isEmpty() ? null : full;
            }
            return new SessionRow(s.getId(), s.getUserId(), s.getDeviceName(), s.getDeviceOs(),
                    s.getAppVersion(), s.getAppContext(), s.getIpAddress(),
                    s.getLastSeenAt(), s.getCreatedAt(),
                    s.getRevokedAt(), s.getRevokeReason(),
                    u == null ? null : u.getId(), name,
                    u == null ? null : u.getPhone(),
                    u == null ? null : u.getFoodsaveId());
        }
    }

    /**
     * Сессии хранятся по Keycloak id. Админка может прислать и внутренний id
     * учётной записи — переводим его в Keycloak id.
     */
    private UUID toKeycloakId(UUID id) {
        return users.findById(id).map(UserAccount::getKeycloakId).orElse(id);
    }

    @Operation(summary = "Активные сессии платформы (фильтр по пользователю: Keycloak id или id учётной записи)")
    @GetMapping("/sessions")
    public Page<SessionRow> listSessions(@RequestParam(required = false) UUID userId,
                                         Pageable pageable) {
        Page<UserSession> page = (userId == null)
                ? sessions.findByRevokedAtIsNullOrderByLastSeenAtDesc(pageable)
                : sessions.findByUserIdOrderByLastSeenAtDesc(toKeycloakId(userId), pageable);
        List<UUID> kcIds = page.getContent().stream().map(UserSession::getUserId).distinct().toList();
        Map<UUID, UserAccount> owners = new HashMap<>();
        if (!kcIds.isEmpty()) {
            for (UserAccount u : users.findByKeycloakIdIn(kcIds)) owners.put(u.getKeycloakId(), u);
        }
        return page.map(s -> SessionRow.from(s, owners.get(s.getUserId())));
    }

    @Operation(summary = "Завершить одну сессию устройства")
    @DeleteMapping("/sessions/{id}")
    @PreAuthorize("hasRole('SUPER_ADMIN')")
    @Transactional
    public ResponseEntity<Void> terminateSession(@PathVariable UUID id) {
        UserSession session = sessions.findById(id).orElseThrow(
                () -> new kz.foodsave.shared.domain.exception.NotFoundException("Session", id.toString()));
        if (session.isActive()) {
            session.revoke("admin_terminated");
        }
        return ResponseEntity.noContent().build();
    }
}
