package kz.foodsave.notificationservice.application;

import kz.foodsave.notificationservice.domain.Repos;
import kz.foodsave.notificationservice.domain.UserDevice;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Жизненный цикл устройства: регистрация (= приложение открыто), выход,
 * смерть токена. Отсюда берутся «установки» и «удаления» для аналитики.
 *
 * <p>Приложение регистрирует токен при каждом запуске под аккаунтом, поэтому
 * регистрация обновляет {@code last_seen_at} и пишет день активности.
 * Если приложение пришлёт {@code installId}, прежний токен этой же установки
 * сразу помечается REPLACED. Без него старый токен остаётся живым (у человека
 * может быть два телефона), а когда FCM назовёт его мёртвым, SQL в
 * {@link Repos.UserDeviceRepo#deactivateTokens} сам решит: REPLACED (есть
 * токен новее последнего открытия) или UNINSTALLED.</p>
 */
@Service
@Transactional
public class DeviceRegistry {

    private static final Logger log = LoggerFactory.getLogger(DeviceRegistry.class);

    private final Repos.UserDeviceRepo devices;
    private final JdbcTemplate jdbc;
    private final NamedParameterJdbcTemplate named;

    public DeviceRegistry(Repos.UserDeviceRepo devices, JdbcTemplate jdbc) {
        this.devices = devices;
        this.jdbc = jdbc;
        this.named = new NamedParameterJdbcTemplate(jdbc);
    }

    /** Что приложение может сообщить о себе вместе с токеном. Всё необязательно. */
    public record ClientInfo(String installId, String appVersion, String osVersion) {
        public static final ClientInfo NONE = new ClientInfo(null, null, null);
    }

    public UserDevice register(UUID userId, String fcmToken, String locale, String platform,
                               String appContext, ClientInfo info) {
        String ctx = appContext == null || appContext.isBlank() ? "CUSTOMER" : appContext;
        String loc = locale == null || locale.isBlank() ? "ru" : locale;
        ClientInfo ci = info == null ? ClientInfo.NONE : info;
        String installId = clean(ci.installId(), 128);
        String appVersion = clean(ci.appVersion(), 32);
        String osVersion = clean(ci.osVersion(), 32);

        devices.upsert(UUID.randomUUID(), userId, fcmToken, loc, platform, ctx);
        devices.deactivateForOtherUsers(fcmToken, ctx, userId);
        if (installId != null || appVersion != null || osVersion != null) {
            jdbc.update("""
                    UPDATE notifications.user_devices
                       SET install_id = COALESCE(?, install_id),
                           app_version = COALESCE(?, app_version),
                           os_version = COALESCE(?, os_version)
                     WHERE user_id = ? AND fcm_token = ? AND app_context = ?
                    """, installId, appVersion, osVersion, userId, fcmToken, ctx);
        }
        if (installId != null) {
            // Та же установка, новый токен: старый больше не придёт. Другой аккаунт
            // на этой установке — это выход из прежнего, а не замена.
            int n = jdbc.update("""
                    UPDATE notifications.user_devices
                       SET is_active = FALSE, updated_at = now(), deactivated_at = now(),
                           deactivation_reason = CASE WHEN user_id = ? THEN 'REPLACED' ELSE 'LOGGED_OUT' END
                     WHERE install_id = ? AND app_context = ? AND fcm_token <> ? AND is_active = TRUE
                    """, userId, installId, ctx, fcmToken);
            if (n > 0) log.info("install {}: {} previous token(s) replaced", tail(installId), n);
        }
        jdbc.update("""
                INSERT INTO notifications.device_activity_days (device_id, day, user_id, platform, app_context)
                SELECT id, (now() AT TIME ZONE 'Asia/Almaty')::date, user_id, platform, app_context
                  FROM notifications.user_devices
                 WHERE user_id = ? AND fcm_token = ? AND app_context = ?
                ON CONFLICT DO NOTHING
                """, userId, fcmToken, ctx);
        return devices.findByUserIdAndFcmTokenAndAppContext(userId, fcmToken, ctx)
                .orElseThrow(() -> new IllegalStateException("device upsert returned no row"));
    }

    /** Выход из аккаунта: телефон больше не получает пуши этого человека. */
    public int unregister(UUID userId, String fcmToken) {
        return devices.deactivateForUser(fcmToken, userId);
    }

    /** FCM (dry-run проверка) назвал токены мёртвыми — UNINSTALLED или REPLACED. */
    public int markDead(Collection<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return 0;
        return devices.deactivateTokens(tokens);
    }

    /** Токены прошли dry-run проверку — живы. */
    public int markValidated(Collection<String> tokens) {
        if (tokens == null || tokens.isEmpty()) return 0;
        return named.update("""
                UPDATE notifications.user_devices SET last_validated_at = now()
                 WHERE fcm_token IN (:tokens) AND is_active = TRUE
                """, Map.of("tokens", tokens));
    }

    /** Приложение не открывали дольше {@code days} дней — токен протух. */
    public int expireInactive(int days) {
        if (days <= 0) return 0;
        return jdbc.update("""
                UPDATE notifications.user_devices
                   SET is_active = FALSE, updated_at = now(), deactivated_at = now(),
                       deactivation_reason = 'EXPIRED_INACTIVE'
                 WHERE is_active = TRUE AND last_seen_at < now() - make_interval(days => ?)
                """, days);
    }

    /** Живые токены, которые давно не открывали и давно не проверяли. */
    @Transactional(readOnly = true)
    public java.util.List<String> staleTokens(int staleDays, int limit) {
        return jdbc.queryForList("""
                SELECT fcm_token FROM notifications.user_devices
                 WHERE is_active = TRUE
                   AND last_seen_at < now() - make_interval(days => ?)
                   AND (last_validated_at IS NULL OR last_validated_at < now() - INTERVAL '20 hours')
                 GROUP BY fcm_token
                 ORDER BY MIN(COALESCE(last_validated_at, 'epoch'::timestamptz)), MIN(last_seen_at)
                 LIMIT ?
                """, String.class, staleDays, limit);
    }

    static String clean(String v, int max) {
        if (v == null) return null;
        String t = v.trim();
        if (t.isEmpty()) return null;
        return t.length() > max ? t.substring(0, max) : t;
    }

    private static String tail(String v) {
        return v.length() <= 6 ? v : "…" + v.substring(v.length() - 6);
    }
}
