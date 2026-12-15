--liquibase formatted sql

--changeset foodsave:partner-applications
-- Заявки с публичной формы «Подключить заведение» в приложении FoodSave Partner.
-- Заявитель сразу заполняет всё, что нужно для карточки, и выбирает пароль:
-- аккаунт владельца заводится в Keycloak выключенным (пароль здесь не хранится),
-- администратор принимает заявку — создаётся заведение и включается вход.
CREATE TABLE IF NOT EXISTS partners.partner_applications (
    id                  UUID PRIMARY KEY,
    name                VARCHAR(160) NOT NULL,
    category_slug       VARCHAR(100),
    city_id             UUID         NOT NULL,
    city_name           VARCHAR(120),
    address             VARCHAR(500) NOT NULL,
    latitude            DECIMAL(10,8) NOT NULL,
    longitude           DECIMAL(11,8) NOT NULL,
    opening_time        TIME,
    closing_time        TIME,
    owner_first_name    VARCHAR(100) NOT NULL,
    owner_last_name     VARCHAR(100),
    email               VARCHAR(255) NOT NULL,
    phone               VARCHAR(20)  NOT NULL,
    comment             VARCHAR(1000),
    locale              VARCHAR(5),
    owner_keycloak_user_id UUID,
    status              VARCHAR(16)  NOT NULL DEFAULT 'NEW',
                                                -- NEW | CONTACTED | APPROVED | REJECTED
    reject_reason       VARCHAR(500),
    partner_id          UUID,
    source              VARCHAR(32),
    client_ip           VARCHAR(64),
    status_changed_by   UUID,
    status_changed_at   TIMESTAMPTZ,
    created_at          TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_partner_applications_created ON partners.partner_applications (created_at DESC);
CREATE INDEX IF NOT EXISTS ix_partner_applications_status  ON partners.partner_applications (status, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_partner_applications_email   ON partners.partner_applications (lower(email));
