--liquibase formatted sql

--changeset foodsave:notification-device-install-tracking
-- Установки и удаления приложения. До этого токен просто гас (is_active = FALSE),
-- и «удалил приложение» было не отличить от «iOS сменил токен» или «вышел из аккаунта».
--   first_seen_at       — первая регистрация этого токена (≈ установка / первый вход)
--   last_seen_at        — последнее открытие приложения (приложение регистрирует токен
--                         при каждом запуске под аккаунтом)
--   deactivated_at      — когда токен погас
--   deactivation_reason — UNINSTALLED (FCM: UNREGISTERED / NotRegistered / InvalidRegistration),
--                         REPLACED (тот же человек и платформа уже прислали новый токен —
--                         ротация или переустановка), LOGGED_OUT (выход / телефон перешёл к
--                         другому аккаунту), EXPIRED_INACTIVE (давно не открывали),
--                         UNKNOWN (погасли до этой миграции, причина не записана)
--   install_id          — id установки, если приложение его пришлёт (сейчас не шлёт)
--   app_version, os_version — то же
--   last_validated_at   — последняя проверка токена dry-run пушем
-- Файлы changes/ идут по алфавиту (v1.14 раньше v1.2), поэтому здесь только
-- user_devices и delivery_log из v1.0.0.
ALTER TABLE notifications.user_devices
    ADD COLUMN IF NOT EXISTS first_seen_at       TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_seen_at        TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deactivated_at      TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deactivation_reason VARCHAR(24),
    ADD COLUMN IF NOT EXISTS install_id          VARCHAR(128),
    ADD COLUMN IF NOT EXISTS app_version         VARCHAR(32),
    ADD COLUMN IF NOT EXISTS os_version          VARCHAR(32),
    ADD COLUMN IF NOT EXISTS last_validated_at   TIMESTAMPTZ;

UPDATE notifications.user_devices SET first_seen_at = created_at WHERE first_seen_at IS NULL;
UPDATE notifications.user_devices SET last_seen_at = updated_at WHERE last_seen_at IS NULL;
UPDATE notifications.user_devices
   SET deactivated_at = updated_at, deactivation_reason = 'UNKNOWN'
 WHERE is_active = FALSE AND deactivation_reason IS NULL;

ALTER TABLE notifications.user_devices
    ALTER COLUMN first_seen_at SET DEFAULT now(),
    ALTER COLUMN first_seen_at SET NOT NULL,
    ALTER COLUMN last_seen_at SET DEFAULT now(),
    ALTER COLUMN last_seen_at SET NOT NULL;

CREATE INDEX IF NOT EXISTS ix_user_devices_ctx_first_seen
    ON notifications.user_devices (app_context, first_seen_at);
CREATE INDEX IF NOT EXISTS ix_user_devices_stale
    ON notifications.user_devices (last_seen_at) WHERE is_active = TRUE;
CREATE INDEX IF NOT EXISTS ix_user_devices_install
    ON notifications.user_devices (install_id) WHERE install_id IS NOT NULL;

-- Дни, когда устройство открывало приложение: DAU/WAU/MAU и дневной график.
-- Одна строка на устройство в день (по Алматы) — таблица маленькая.
CREATE TABLE IF NOT EXISTS notifications.device_activity_days (
    device_id   UUID        NOT NULL,
    day         DATE        NOT NULL,
    user_id     UUID        NOT NULL,
    platform    VARCHAR(16) NOT NULL,
    app_context VARCHAR(16) NOT NULL,
    PRIMARY KEY (device_id, day)
);
CREATE INDEX IF NOT EXISTS ix_device_activity_ctx_day
    ON notifications.device_activity_days (app_context, day);

-- Что знаем о прошлом: день первой регистрации и день последней (для живых токенов
-- updated_at — последняя регистрация, то есть последнее открытие).
INSERT INTO notifications.device_activity_days (device_id, day, user_id, platform, app_context)
SELECT id, (created_at AT TIME ZONE 'Asia/Almaty')::date, user_id, platform, app_context
  FROM notifications.user_devices
ON CONFLICT DO NOTHING;
INSERT INTO notifications.device_activity_days (device_id, day, user_id, platform, app_context)
SELECT id, (updated_at AT TIME ZONE 'Asia/Almaty')::date, user_id, platform, app_context
  FROM notifications.user_devices WHERE is_active = TRUE
ON CONFLICT DO NOTHING;

--changeset foodsave:notification-device-reason-backfill-from-log
-- Старые погасшие токены: если в журнале доставки есть ответ FCM «токен мёртв»,
-- это удаление приложения (или смена токена — см. ниже), а не UNKNOWN.
UPDATE notifications.user_devices d
   SET deactivation_reason = 'UNINSTALLED'
 WHERE d.deactivation_reason = 'UNKNOWN'
   AND EXISTS (
       SELECT 1 FROM notifications.delivery_log l
        WHERE l.channel = 'PUSH' AND l.status = 'FAILED' AND l.target = d.fcm_token
          AND (l.error_message ILIKE '%токен отключён%'
               OR l.error_message ILIKE '%unregistered%'
               OR l.error_message ILIKE '%notregistered%'
               OR l.error_message ILIKE '%requested entity was not found%'
               OR l.error_message ILIKE '%not a valid fcm registration token%'
               OR l.error_message ILIKE '%device token is disabled%'
               OR l.error_message ILIKE '%sender_id_mismatch%'));
-- Тот же человек на той же платформе позже прислал новый токен — приложение
-- живо (ротация токена или переустановка), это не удаление.
UPDATE notifications.user_devices d
   SET deactivation_reason = 'REPLACED'
 WHERE d.deactivation_reason IN ('UNINSTALLED', 'UNKNOWN')
   AND EXISTS (
       SELECT 1 FROM notifications.user_devices n
        WHERE n.user_id = d.user_id AND n.platform = d.platform AND n.app_context = d.app_context
          AND n.id <> d.id AND n.fcm_token <> d.fcm_token
          AND n.first_seen_at > d.first_seen_at
          AND n.first_seen_at <= d.deactivated_at + INTERVAL '1 day');
