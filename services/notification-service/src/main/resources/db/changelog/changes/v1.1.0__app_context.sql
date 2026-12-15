--liquibase formatted sql

--changeset foodsave:user-devices-app-context
ALTER TABLE notifications.user_devices
    ADD COLUMN app_context VARCHAR(16) NOT NULL DEFAULT 'CUSTOMER';
-- values: CUSTOMER | PARTNER_PRO | ADMIN

-- Один user может иметь несколько device-токенов на разных app-контекстах одновременно
ALTER TABLE notifications.user_devices DROP CONSTRAINT uq_user_device;
ALTER TABLE notifications.user_devices
    ADD CONSTRAINT uq_user_device_context UNIQUE (user_id, fcm_token, app_context);

CREATE INDEX ix_user_devices_user_context
    ON notifications.user_devices (user_id, app_context) WHERE is_active = TRUE;
