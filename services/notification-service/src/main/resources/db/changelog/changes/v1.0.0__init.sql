--liquibase formatted sql

--changeset foodsave:notification-init-schema
CREATE SCHEMA IF NOT EXISTS notifications;

--changeset foodsave:notification-init-tables
CREATE TABLE notifications.templates (
    id              VARCHAR(64) NOT NULL,
    locale          VARCHAR(5) NOT NULL,
    channel         VARCHAR(16) NOT NULL,             -- PUSH | SMS | EMAIL
    title           VARCHAR(500),
    body            TEXT NOT NULL,
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    PRIMARY KEY (id, locale, channel)
);

CREATE TABLE notifications.user_devices (
    id              UUID PRIMARY KEY,
    user_id         UUID NOT NULL,
    fcm_token       VARCHAR(500) NOT NULL,
    locale          VARCHAR(5) NOT NULL DEFAULT 'ru',
    platform        VARCHAR(16) NOT NULL,             -- IOS | ANDROID
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_user_device UNIQUE (user_id, fcm_token)
);
CREATE INDEX ix_user_devices_user ON notifications.user_devices (user_id) WHERE is_active = TRUE;

CREATE TABLE notifications.delivery_log (
    id              UUID PRIMARY KEY,
    user_id         UUID,
    channel         VARCHAR(16) NOT NULL,
    template_id     VARCHAR(64),
    target          VARCHAR(500),                     -- phone, email, fcm_token (truncated)
    status          VARCHAR(16) NOT NULL,             -- SENT | FAILED
    provider_msg_id VARCHAR(255),
    error_message   TEXT,
    sent_at         TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_delivery_log_user ON notifications.delivery_log (user_id, sent_at DESC);

--changeset foodsave:notification-seed-templates
INSERT INTO notifications.templates (id, locale, channel, title, body) VALUES
('ORDER_CREATED', 'ru', 'PUSH',  'Заказ оформлен', 'Ваш заказ #{orderId} оформлен. Самовывоз: {pickupTime}. Код заказа: {orderCode}'),
('ORDER_CREATED', 'kz', 'PUSH',  'Тапсырыс ресімделді', '{orderId} тапсырысыңыз ресімделді. Алу уақыты: {pickupTime}. Код: {orderCode}'),
('ORDER_CREATED', 'en', 'PUSH',  'Order placed', 'Order #{orderId} placed. Pickup: {pickupTime}. Code: {orderCode}'),
('ORDER_READY',   'ru', 'PUSH',  'Заказ готов',   'Заказ #{orderId} готов к выдаче. Назовите код: {orderCode}'),
('ORDER_READY',   'kz', 'PUSH',  'Тапсырыс дайын', '{orderId} тапсырысы дайын. Код: {orderCode}'),
('ORDER_READY',   'en', 'PUSH',  'Order ready',   'Order #{orderId} is ready. Code: {orderCode}'),
('ORDER_COMPLETED','ru','PUSH', 'Спасибо!',       'Вы спасли {weight}г еды. +{score} FoodSave Score'),
('ORDER_COMPLETED','kz','PUSH', 'Рақмет!',         '{weight}г тағам құтқарылды. +{score} FoodSave Score'),
('ORDER_COMPLETED','en','PUSH', 'Thank you!',     'You saved {weight}g of food. +{score} FoodSave Score'),
('PARTNER_APPROVED','ru','PUSH','Заявка одобрена','Ваше заведение одобрено. Создавайте боксы!'),
('PARTNER_APPROVED','kz','PUSH','Өтінім құпталды', 'Сіздің мекемеңіз құпталды. Бокс жасауды бастаңыз!'),
('PARTNER_APPROVED','en','PUSH','Approved',       'Your venue is approved. Start creating boxes!'),
('PAYMENT_FAILED','ru','PUSH',  'Оплата не прошла','Не удалось списать средства. Попробуйте снова'),
('PAYMENT_FAILED','kz','PUSH',  'Төлем өтпеді',    'Төлем сәтсіз. Қайталаңыз'),
('PAYMENT_FAILED','en','PUSH',  'Payment failed', 'Payment failed. Please try again');
