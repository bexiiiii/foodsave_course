package kz.foodsave.notificationservice.application;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.UUID;

/**
 * Установки и удаления приложения по {@code notifications.user_devices}.
 *
 * <p><b>Установка</b> — это «человек × платформа» в одном приложении: токены
 * одного человека на iOS, сменявшие друг друга (ротация, переустановка),
 * склеиваются в одну установку. Установка закончилась <b>удалением</b>, если
 * последний токен погас с причиной UNINSTALLED / EXPIRED_INACTIVE и после этого
 * не было нового токена; новый токен позже — <b>переустановка</b> (новая
 * установка с пометкой reinstall). Выход из аккаунта удалением не считается.</p>
 *
 * <p>Строк мало (сотни-тысячи), поэтому всё считается в памяти за один запрос
 * к таблице — так проще склеивать токены, чем на SQL.</p>
 */
@Service
@Transactional(readOnly = true)
public class InstallAnalytics {

    static final ZoneId KZ = ZoneId.of("Asia/Almaty");
    static final Set<String> UNINSTALL_REASONS = Set.of("UNINSTALLED", "EXPIRED_INACTIVE");
    /** Входящие, которые пишутся на каждый оплаченный / выданный заказ. */
    static final List<String> ORDER_TEMPLATES = List.of("ORDER_CREATED", "ORDER_COMPLETED");
    static final int MAX_DAYS = 366;
    static final int COHORT_WEEKS = 12;

    private final JdbcTemplate jdbc;

    public InstallAnalytics(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    // ───────────────────────────── модель ─────────────────────────────

    /** Одна строка user_devices. */
    record Row(UUID userId, String platform, Instant firstSeen, Instant lastSeen, Instant deactivatedAt,
               String reason, boolean active, String appVersion) {
        Instant end() { return active ? null : (deactivatedAt != null ? deactivatedAt : lastSeen); }
    }

    /** Установка: склеенные токены одного человека на одной платформе. */
    static final class Session {
        final UUID userId;
        final String platform;
        final Instant start;
        final boolean reinstall;
        boolean active;
        Instant end;            // null, пока активна
        String endReason;
        String appVersion;
        Instant lastSeen;

        Session(Row r, boolean reinstall) {
            this.userId = r.userId();
            this.platform = r.platform();
            this.start = r.firstSeen();
            this.reinstall = reinstall;
            this.active = r.active();
            this.end = r.end();
            this.endReason = r.active() ? null : r.reason();
            this.appVersion = r.appVersion();
            this.lastSeen = r.lastSeen();
        }

        void absorb(Row r) {
            if (r.active()) {
                active = true;
                end = null;
                endReason = null;
            } else if (!active && r.end() != null && (end == null || r.end().isAfter(end))) {
                end = r.end();
                endReason = r.reason();
            }
            if (r.appVersion() != null && (lastSeen == null || !r.lastSeen().isBefore(lastSeen))) {
                appVersion = r.appVersion();
            }
            if (lastSeen == null || r.lastSeen().isAfter(lastSeen)) lastSeen = r.lastSeen();
        }

        boolean uninstalled() { return !active && endReason != null && UNINSTALL_REASONS.contains(endReason); }

        /** Установлено на момент t. */
        boolean aliveAt(Instant t) { return !start.isAfter(t) && (active || end == null || end.isAfter(t)); }

        Duration lifetime() { return end == null ? null : Duration.between(start, end); }
    }

    /** Склейка токенов в установки (см. описание класса). */
    static List<Session> sessions(List<Row> rows) {
        Map<String, List<Row>> byKey = new HashMap<>();
        for (Row r : rows) {
            byKey.computeIfAbsent(r.userId() + ":" + r.platform(), k -> new ArrayList<>()).add(r);
        }
        List<Session> out = new ArrayList<>();
        for (List<Row> list : byKey.values()) {
            list.sort(Comparator.comparing(Row::firstSeen));
            Session cur = null;
            for (Row r : list) {
                if (cur == null) {
                    cur = new Session(r, false);
                } else if (cur.uninstalled() && !r.firstSeen().isBefore(cur.end)) {
                    out.add(cur);
                    cur = new Session(r, true);
                } else {
                    cur.absorb(r);
                }
            }
            if (cur != null) out.add(cur);
        }
        return out;
    }

    // ───────────────────────────── ответ ─────────────────────────────

    public record Kpi(long activeInstalls, long activeInstallsPrev, long activeUsers, long activeTokens,
                      Map<String, Long> activeByPlatform,
                      long newInstalls, long newInstallsPrev, long reinstalls, long reinstallsPrev,
                      long uninstalls, long uninstallsPrev,
                      Double churnRate, Double churnRatePrev,
                      long dau, long wau, long mau,
                      Double medianLifetimeHours, Double medianLifetimeHoursPeriod,
                      Double uninstalledWithin7dShare) {}

    public record DayPoint(LocalDate date, long installs, long reinstalls, long uninstalls, long activeInstalls,
                           long dau, long prevInstalls, long prevUninstalls, long prevActiveInstalls, long prevDau) {}

    public record Bucket(String key, String label, long count) {}

    public record Cohort(LocalDate weekStart, long size, Double d1, Double d7, Double d14, Double d30, Double now) {}

    public record PlatformRow(String platform, long active, long installs, long uninstalls, Double churnRate,
                              Double medianLifetimeHours) {}

    public record VersionRow(String version, long active) {}

    public record ReasonRow(String reason, long count) {}

    public record OrderSegment(String segment, long users, long uninstalled, Double uninstallRate,
                               Double medianLifetimeHours) {}

    public record Coverage(long activeTokens, long withInstallId, long withAppVersion) {}

    public record Report(String app, LocalDate from, LocalDate to, LocalDate prevFrom, LocalDate prevTo,
                         Instant generatedAt, Kpi kpi, List<DayPoint> daily, List<Bucket> timeToUninstall,
                         List<Cohort> cohorts, List<PlatformRow> platforms, List<VersionRow> versions,
                         List<ReasonRow> reasons, List<OrderSegment> orderSegments, String orderSource,
                         Coverage coverage) {}

    // ───────────────────────────── расчёт ─────────────────────────────

    public Report report(String app, LocalDate from, LocalDate to) {
        String ctx = app == null || app.isBlank() ? "CUSTOMER" : app.trim().toUpperCase(java.util.Locale.ROOT);
        Instant now = Instant.now();
        LocalDate today = LocalDate.now(KZ);
        LocalDate t = to == null || to.isAfter(today) ? today : to;
        LocalDate f0 = from == null ? t.minusDays(29) : from;
        if (f0.isAfter(t)) f0 = t;
        if (ChronoUnit.DAYS.between(f0, t) >= MAX_DAYS) f0 = t.minusDays(MAX_DAYS - 1);
        final LocalDate f = f0;
        int days = (int) ChronoUnit.DAYS.between(f, t) + 1;
        LocalDate pf = f.minusDays(days);
        LocalDate pt = f.minusDays(1);

        List<Row> rows = jdbc.query("""
                SELECT user_id, platform, first_seen_at, last_seen_at, deactivated_at, deactivation_reason,
                       is_active, app_version
                  FROM notifications.user_devices
                 WHERE app_context = ?
                """, (rs, i) -> new Row(
                        rs.getObject("user_id", UUID.class),
                        rs.getString("platform"),
                        rs.getTimestamp("first_seen_at").toInstant(),
                        rs.getTimestamp("last_seen_at").toInstant(),
                        rs.getTimestamp("deactivated_at") == null ? null : rs.getTimestamp("deactivated_at").toInstant(),
                        rs.getString("deactivation_reason"),
                        rs.getBoolean("is_active"),
                        rs.getString("app_version")), ctx);
        List<Session> sessions = sessions(rows);

        // Активность по дням: «человек × платформа», открывавшие приложение.
        Map<LocalDate, Long> dauByDay = new HashMap<>();
        jdbc.query("""
                SELECT day, COUNT(DISTINCT (user_id, platform)) AS n
                  FROM notifications.device_activity_days
                 WHERE app_context = ? AND day BETWEEN ? AND ?
                 GROUP BY day
                """, (org.springframework.jdbc.core.RowCallbackHandler) rs ->
                dauByDay.put(rs.getDate("day").toLocalDate(), rs.getLong("n")), ctx, java.sql.Date.valueOf(pf), java.sql.Date.valueOf(t));
        long dau = activeBetween(ctx, today, today);
        long wau = activeBetween(ctx, today.minusDays(6), today);
        long mau = activeBetween(ctx, today.minusDays(29), today);

        // Ряды по дням: текущий период и предыдущий такой же длины.
        List<DayPoint> daily = new ArrayList<>(days);
        for (int i = 0; i < days; i++) {
            LocalDate d = f.plusDays(i);
            LocalDate p = pf.plusDays(i);
            daily.add(new DayPoint(d,
                    countStarts(sessions, d, d, false), countStarts(sessions, d, d, true),
                    countUninstalls(sessions, d, d), aliveAt(sessions, endOf(d, now)),
                    dauByDay.getOrDefault(d, 0L),
                    countStarts(sessions, p, p, false), countUninstalls(sessions, p, p),
                    aliveAt(sessions, endOf(p, now)), dauByDay.getOrDefault(p, 0L)));
        }

        Instant periodStart = startOf(f);
        Instant prevStart = startOf(pf);
        long activeNow = sessions.stream().filter(s -> s.active).count();
        long activeAtStart = aliveAt(sessions, periodStart);
        long activeAtPrevStart = aliveAt(sessions, prevStart);
        long installs = countStarts(sessions, f, t, false);
        long installsPrev = countStarts(sessions, pf, pt, false);
        long reinstalls = countStarts(sessions, f, t, true);
        long reinstallsPrev = countStarts(sessions, pf, pt, true);
        long uninstalls = countUninstalls(sessions, f, t);
        long uninstallsPrev = countUninstalls(sessions, pf, pt);

        Map<String, Long> byPlatform = new TreeMap<>();
        Set<UUID> activeUsers = new HashSet<>();
        for (Session s : sessions) {
            if (!s.active) continue;
            byPlatform.merge(s.platform == null ? "UNKNOWN" : s.platform, 1L, Long::sum);
            activeUsers.add(s.userId);
        }
        long activeTokens = rows.stream().filter(Row::active).count();

        List<Session> uninstalledAll = sessions.stream().filter(Session::uninstalled).toList();
        List<Session> uninstalledPeriod = uninstalledAll.stream().filter(s -> within(s.end, f, t)).toList();

        // Доля установок, удалённых в первые 7 дней: только те, кому уже есть 7 дней.
        Instant weekAgo = now.minus(Duration.ofDays(7));
        long matured = sessions.stream().filter(s -> !s.start.isAfter(weekAgo)).count();
        long goneIn7 = sessions.stream().filter(s -> !s.start.isAfter(weekAgo) && s.uninstalled()
                && s.lifetime().compareTo(Duration.ofDays(7)) < 0).count();

        Kpi kpi = new Kpi(activeNow, activeAtStart, activeUsers.size(), activeTokens, byPlatform,
                installs, installsPrev, reinstalls, reinstallsPrev, uninstalls, uninstallsPrev,
                pct(uninstalls, activeAtStart + installs + reinstalls),
                pct(uninstallsPrev, activeAtPrevStart + installsPrev + reinstallsPrev),
                dau, wau, mau,
                medianHours(uninstalledAll), medianHours(uninstalledPeriod),
                pct(goneIn7, matured));

        return new Report(ctx, f, t, pf, pt, now, kpi, daily,
                buckets(uninstalledPeriod),
                cohorts(sessions, t, now),
                platforms(sessions, f, t),
                versions(sessions),
                reasons(ctx, periodStart, endOf(t, now)),
                "CUSTOMER".equals(ctx) ? orderSegments(sessions) : List.of(),
                "Заказывал — есть входящее «Заказ оформлен/выдан» (notification-service)",
                coverage(ctx));
    }

    private long activeBetween(String ctx, LocalDate from, LocalDate to) {
        Long n = jdbc.queryForObject("""
                SELECT COUNT(DISTINCT (user_id, platform)) FROM notifications.device_activity_days
                 WHERE app_context = ? AND day BETWEEN ? AND ?
                """, Long.class, ctx, java.sql.Date.valueOf(from), java.sql.Date.valueOf(to));
        return n == null ? 0 : n;
    }

    static Instant startOf(LocalDate d) { return d.atStartOfDay(KZ).toInstant(); }

    /** Конец дня, но не позже «сейчас» — для сегодняшней точки. */
    static Instant endOf(LocalDate d, Instant now) {
        Instant e = d.plusDays(1).atStartOfDay(KZ).toInstant();
        return e.isAfter(now) ? now : e;
    }

    static boolean within(Instant i, LocalDate from, LocalDate to) {
        if (i == null) return false;
        LocalDate d = i.atZone(KZ).toLocalDate();
        return !d.isBefore(from) && !d.isAfter(to);
    }

    static long countStarts(List<Session> ss, LocalDate from, LocalDate to, boolean reinstall) {
        return ss.stream().filter(s -> s.reinstall == reinstall && within(s.start, from, to)).count();
    }

    static long countUninstalls(List<Session> ss, LocalDate from, LocalDate to) {
        return ss.stream().filter(s -> s.uninstalled() && within(s.end, from, to)).count();
    }

    static long aliveAt(List<Session> ss, Instant t) {
        return ss.stream().filter(s -> s.aliveAt(t)).count();
    }

    static Double pct(long part, long whole) {
        return whole <= 0 ? null : Math.round(part * 1000.0 / whole) / 10.0;
    }

    static Double medianHours(List<Session> ss) {
        List<Long> mins = ss.stream().map(Session::lifetime).filter(java.util.Objects::nonNull)
                .map(Duration::toMinutes).sorted().toList();
        if (mins.isEmpty()) return null;
        int n = mins.size();
        double m = n % 2 == 1 ? mins.get(n / 2) : (mins.get(n / 2 - 1) + mins.get(n / 2)) / 2.0;
        return Math.round(m / 60.0 * 10) / 10.0;
    }

    static List<Bucket> buckets(List<Session> uninstalled) {
        long[] c = new long[5];
        for (Session s : uninstalled) {
            long d = s.lifetime().toHours() / 24;
            if (d < 1) c[0]++;
            else if (d <= 3) c[1]++;
            else if (d <= 7) c[2]++;
            else if (d <= 30) c[3]++;
            else c[4]++;
        }
        return List.of(new Bucket("SAME_DAY", "В тот же день", c[0]),
                new Bucket("D1_3", "1–3 дня", c[1]),
                new Bucket("D4_7", "4–7 дней", c[2]),
                new Bucket("D8_30", "8–30 дней", c[3]),
                new Bucket("D30_PLUS", "Больше 30 дней", c[4]));
    }

    /** Недельные когорты (пн–вс по Алматы) новых установок, последние 12 недель до {@code to}. */
    static List<Cohort> cohorts(List<Session> ss, LocalDate to, Instant now) {
        LocalDate lastWeek = to.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate firstWeek = lastWeek.minusWeeks(COHORT_WEEKS - 1);
        Map<LocalDate, List<Session>> byWeek = new TreeMap<>(Comparator.reverseOrder());
        for (int i = 0; i < COHORT_WEEKS; i++) byWeek.put(firstWeek.plusWeeks(i), new ArrayList<>());
        for (Session s : ss) {
            if (s.reinstall) continue;
            LocalDate w = s.start.atZone(KZ).toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
            List<Session> bucket = byWeek.get(w);
            if (bucket != null) bucket.add(s);
        }
        List<Cohort> out = new ArrayList<>();
        for (Map.Entry<LocalDate, List<Session>> e : byWeek.entrySet()) {
            List<Session> c = e.getValue();
            long alive = c.stream().filter(s -> s.active).count();
            out.add(new Cohort(e.getKey(), c.size(), retained(c, 1, now), retained(c, 7, now),
                    retained(c, 14, now), retained(c, 30, now), pct(alive, c.size())));
        }
        return out;
    }

    /** Доля ещё установленных через N дней — среди тех, кому уже исполнилось N дней. */
    static Double retained(List<Session> cohort, int days, Instant now) {
        long eligible = 0, kept = 0;
        for (Session s : cohort) {
            Instant at = s.start.plus(Duration.ofDays(days));
            if (at.isAfter(now)) continue;
            eligible++;
            if (s.aliveAt(at)) kept++;
        }
        return pct(kept, eligible);
    }

    static List<PlatformRow> platforms(List<Session> ss, LocalDate from, LocalDate to) {
        Map<String, List<Session>> by = new TreeMap<>();
        for (Session s : ss) by.computeIfAbsent(s.platform == null ? "UNKNOWN" : s.platform, k -> new ArrayList<>()).add(s);
        for (String p : List.of("IOS", "ANDROID")) by.putIfAbsent(p, new ArrayList<>());
        Instant start = startOf(from);
        List<PlatformRow> out = new ArrayList<>();
        for (Map.Entry<String, List<Session>> e : by.entrySet()) {
            List<Session> l = e.getValue();
            long active = l.stream().filter(s -> s.active).count();
            long inst = l.stream().filter(s -> within(s.start, from, to)).count();
            long un = countUninstalls(l, from, to);
            long base = aliveAt(l, start) + inst;
            out.add(new PlatformRow(e.getKey(), active, inst, un, pct(un, base),
                    medianHours(l.stream().filter(Session::uninstalled).toList())));
        }
        return out;
    }

    static List<VersionRow> versions(List<Session> ss) {
        Map<String, Long> by = new LinkedHashMap<>();
        ss.stream().filter(s -> s.active)
                .forEach(s -> by.merge(s.appVersion == null ? "" : s.appVersion, 1L, Long::sum));
        return by.entrySet().stream()
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed())
                .map(e -> new VersionRow(e.getKey(), e.getValue()))
                .toList();
    }

    /** Почему гасли токены в периоде (строки, не установки): видно, сколько было ротаций. */
    private List<ReasonRow> reasons(String ctx, Instant from, Instant to) {
        return jdbc.query("""
                SELECT COALESCE(deactivation_reason, 'UNKNOWN') AS reason, COUNT(*) AS n
                  FROM notifications.user_devices
                 WHERE app_context = ? AND is_active = FALSE
                   AND deactivated_at >= ? AND deactivated_at < ?
                 GROUP BY 1 ORDER BY 2 DESC
                """, (rs, i) -> new ReasonRow(rs.getString("reason"), rs.getLong("n")),
                ctx, java.sql.Timestamp.from(from), java.sql.Timestamp.from(to));
    }

    /**
     * Удаляют ли чаще те, кто ни разу не заказывал. «Заказывал» — есть входящее
     * о заказе: оно пишется на каждый оплаченный заказ, так что не нужен поход
     * в order-service. Человек «удалил», если все его установки закончились удалением.
     */
    private List<OrderSegment> orderSegments(List<Session> ss) {
        Set<UUID> ordered = new HashSet<>(jdbc.queryForList("""
                SELECT DISTINCT user_id FROM notifications.in_app_notifications
                 WHERE app_context = 'CUSTOMER' AND template_id IN ('ORDER_CREATED', 'ORDER_COMPLETED')
                """, UUID.class));
        Map<UUID, List<Session>> byUser = new HashMap<>();
        for (Session s : ss) byUser.computeIfAbsent(s.userId, k -> new ArrayList<>()).add(s);
        long[] users = new long[2], gone = new long[2];
        List<List<Session>> goneSessions = List.of(new ArrayList<>(), new ArrayList<>());
        for (Map.Entry<UUID, List<Session>> e : byUser.entrySet()) {
            int g = ordered.contains(e.getKey()) ? 0 : 1;
            users[g]++;
            List<Session> l = e.getValue();
            boolean allGone = l.stream().noneMatch(s -> s.active)
                    && l.stream().max(Comparator.comparing(s -> s.start)).map(Session::uninstalled).orElse(false);
            if (allGone) {
                gone[g]++;
                goneSessions.get(g).addAll(l.stream().filter(Session::uninstalled).toList());
            }
        }
        return List.of(
                new OrderSegment("ORDERED", users[0], gone[0], pct(gone[0], users[0]), medianHours(goneSessions.get(0))),
                new OrderSegment("NEVER_ORDERED", users[1], gone[1], pct(gone[1], users[1]),
                        medianHours(goneSessions.get(1))));
    }

    private Coverage coverage(String ctx) {
        return jdbc.queryForObject("""
                SELECT COUNT(*) AS total,
                       COUNT(*) FILTER (WHERE install_id IS NOT NULL) AS with_install,
                       COUNT(*) FILTER (WHERE app_version IS NOT NULL) AS with_version
                  FROM notifications.user_devices
                 WHERE app_context = ? AND is_active = TRUE
                """, (rs, i) -> new Coverage(rs.getLong("total"), rs.getLong("with_install"),
                        rs.getLong("with_version")), ctx);
    }
}
