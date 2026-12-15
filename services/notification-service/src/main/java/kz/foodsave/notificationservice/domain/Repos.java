package kz.foodsave.notificationservice.domain;

import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

public final class Repos {
    private Repos() {}

    public interface TemplateRepo extends JpaRepository<NotificationTemplate, NotificationTemplate.Pk> {
        Optional<NotificationTemplate> findByPk(NotificationTemplate.Pk pk);
        List<NotificationTemplate> findByPk_ChannelOrderByPk_Id(String channel);
        List<NotificationTemplate> findByPk_IdAndPk_Channel(String id, String channel);
    }

    public interface UserDeviceRepo extends JpaRepository<UserDevice, UUID> {
        List<UserDevice> findByUserIdAndActiveTrue(UUID userId);
        List<UserDevice> findByUserIdAndAppContextAndActiveTrue(UUID userId, String appContext);

        /**
         * Кому вообще можно доставить пуш в этом приложении.
         *
         * <p>Рассылка «всем покупателям» — это те, у кого стоит приложение и
         * включены уведомления. Списка людей из user-service здесь нет и не
         * нужно: отправить всё равно можно только на живое устройство.</p>
         */
        @org.springframework.data.jpa.repository.Query(
                "SELECT DISTINCT d.userId FROM UserDevice d WHERE d.active = true AND d.appContext = :app")
        List<UUID> findUserIdsByApp(@org.springframework.data.repository.query.Param("app") String app);

        List<UserDevice> findByUserIdOrderByUpdatedAtDesc(UUID userId);

        /**
         * FCM сказал, что токен мёртв навсегда — отключаем его везде, где он
         * записан: иначе каждая рассылка снова стучится в удалённое приложение.
         *
         * <p>Причина: UNINSTALLED, кроме случая, когда тот же человек на той же
         * платформе уже прислал токен новее последнего открытия с этим — тогда
         * приложение живо (iOS сменил токен, переустановка) и это REPLACED.</p>
         */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(value = """
                UPDATE notifications.user_devices d
                   SET is_active = FALSE, updated_at = now(), deactivated_at = now(),
                       deactivation_reason = CASE WHEN EXISTS (
                           SELECT 1 FROM notifications.user_devices n
                            WHERE n.user_id = d.user_id AND n.platform = d.platform
                              AND n.app_context = d.app_context
                              AND n.id <> d.id AND n.fcm_token <> d.fcm_token
                              AND n.first_seen_at > d.last_seen_at)
                       THEN 'REPLACED' ELSE 'UNINSTALLED' END
                 WHERE d.fcm_token IN (:tokens) AND d.is_active = TRUE
                """, nativeQuery = true)
        int deactivateTokens(@org.springframework.data.repository.query.Param("tokens") java.util.Collection<String> tokens);

        /**
         * Телефон перешёл к другому человеку (выход и вход под другим аккаунтом):
         * токен остаётся тем же, и без этого пуши прежнего владельца продолжали
         * бы приходить на этот телефон.
         */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(value = """
                UPDATE notifications.user_devices
                   SET is_active = FALSE, updated_at = now(), deactivated_at = now(),
                       deactivation_reason = 'LOGGED_OUT'
                 WHERE fcm_token = :token AND app_context = :ctx AND user_id <> :userId AND is_active = TRUE
                """, nativeQuery = true)
        int deactivateForOtherUsers(@org.springframework.data.repository.query.Param("token") String token,
                                    @org.springframework.data.repository.query.Param("ctx") String ctx,
                                    @org.springframework.data.repository.query.Param("userId") UUID userId);

        /** Выход из аккаунта: этот телефон больше не получает пуши этого человека. */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(value = """
                UPDATE notifications.user_devices
                   SET is_active = FALSE, updated_at = now(), deactivated_at = now(),
                       deactivation_reason = 'LOGGED_OUT'
                 WHERE fcm_token = :token AND user_id = :userId AND is_active = TRUE
                """, nativeQuery = true)
        int deactivateForUser(@org.springframework.data.repository.query.Param("token") String token,
                              @org.springframework.data.repository.query.Param("userId") UUID userId);

        /** Все устройства, где открыта админка: на них уходят оповещения команде. */
        List<UserDevice> findByAppContextAndActiveTrue(String appContext);
        Optional<UserDevice> findByUserIdAndFcmTokenAndAppContext(UUID userId, String fcmToken, String appContext);

        /**
         * Регистрация токена одним запросом. Приложение шлёт её дважды почти
         * одновременно; «найти, иначе вставить» в таком случае ловило
         * нарушение уникальности, и второй запрос получал 409.
         */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(value = """
                INSERT INTO notifications.user_devices
                    (id, user_id, fcm_token, locale, platform, app_context, is_active, created_at, updated_at,
                     first_seen_at, last_seen_at)
                VALUES (:id, :userId, :token, :locale, :platform, :ctx, TRUE, now(), now(), now(), now())
                ON CONFLICT (user_id, fcm_token, app_context)
                DO UPDATE SET is_active = TRUE, locale = EXCLUDED.locale,
                              platform = EXCLUDED.platform, updated_at = now(), last_seen_at = now(),
                              deactivated_at = NULL, deactivation_reason = NULL
                """, nativeQuery = true)
        int upsert(@org.springframework.data.repository.query.Param("id") UUID id,
                   @org.springframework.data.repository.query.Param("userId") UUID userId,
                   @org.springframework.data.repository.query.Param("token") String token,
                   @org.springframework.data.repository.query.Param("locale") String locale,
                   @org.springframework.data.repository.query.Param("platform") String platform,
                   @org.springframework.data.repository.query.Param("ctx") String ctx);
    }

    public interface DeliveryLogRepo extends JpaRepository<DeliveryLog, UUID> {
        /** Журнал доставки для админки: последние N, фильтры необязательны. */
        @org.springframework.data.jpa.repository.Query("""
                select l from DeliveryLog l
                 where (:userId is null or l.userId = :userId)
                   and (:status is null or l.status = :status)
                   and (:templateId is null or l.templateId = :templateId)
                 order by l.sentAt desc
                """)
        List<DeliveryLog> recent(@org.springframework.data.repository.query.Param("userId") UUID userId,
                                 @org.springframework.data.repository.query.Param("status") DeliveryLog.Status status,
                                 @org.springframework.data.repository.query.Param("templateId") String templateId,
                                 org.springframework.data.domain.Pageable pageable);
    }

    public interface PlatformNotificationSettingRepo extends JpaRepository<PlatformNotificationSetting, String> {}

    public interface InAppNotificationRepo extends JpaRepository<InAppNotification, UUID> {
        org.springframework.data.domain.Page<InAppNotification> findByUserIdAndAppContextOrderByCreatedAtDesc(
                UUID userId, String appContext, org.springframework.data.domain.Pageable pageable);
        long countByUserIdAndAppContextAndReadAtIsNull(UUID userId, String appContext);
        org.springframework.data.domain.Page<InAppNotification> findByUserIdOrderByCreatedAtDesc(
                UUID userId, org.springframework.data.domain.Pageable pageable);
        long countByUserIdAndReadAtIsNull(UUID userId);

        List<InAppNotification> findByIdIn(java.util.Collection<UUID> ids);

        /** [broadcastId, всего во входящих, прочитано] по каждой рассылке из списка. */
        @org.springframework.data.jpa.repository.Query("""
                select n.broadcastId, count(n), sum(case when n.readAt is not null then 1 else 0 end)
                  from InAppNotification n
                 where n.broadcastId in :ids
                 group by n.broadcastId
                """)
        List<Object[]> readStatsByBroadcast(
                @org.springframework.data.repository.query.Param("ids") java.util.Collection<UUID> ids);

        @org.springframework.data.jpa.repository.Modifying(clearAutomatically = true, flushAutomatically = true)
        @org.springframework.data.jpa.repository.Query("""
                update InAppNotification notification
                   set notification.readAt = :readAt
                 where notification.userId = :userId
                   and notification.appContext = :appContext
                   and notification.readAt is null
                """)
        int markAllReadByUserIdAndAppContext(
                @org.springframework.data.repository.query.Param("userId") UUID userId,
                @org.springframework.data.repository.query.Param("appContext") String appContext,
                @org.springframework.data.repository.query.Param("readAt") java.time.Instant readAt);
    }

    public interface BroadcastRepo extends JpaRepository<Broadcast, UUID> {
        List<Broadcast> findByStatusAndScheduledAtLessThanEqual(String status, java.time.Instant now);

        /** Атомарно забрать рассылку в отправку: 1 — забрали мы, 0 — уже не SCHEDULED. */
        @org.springframework.data.jpa.repository.Modifying
        @org.springframework.data.jpa.repository.Query(
                "update Broadcast b set b.status = 'SENDING' where b.id = :id and b.status = 'SCHEDULED'")
        int claimForSending(@org.springframework.data.repository.query.Param("id") UUID id);
        org.springframework.data.domain.Page<Broadcast> findAllByOrderByCreatedAtDesc(
                org.springframework.data.domain.Pageable pageable);
    }

    public interface PartnerNotificationSettingRepo
            extends JpaRepository<PartnerNotificationSetting, PartnerNotificationSetting.Key> {
        List<PartnerNotificationSetting> findByPartnerId(UUID partnerId);
    }
}
