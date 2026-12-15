--liquibase formatted sql

--changeset foodsave:partner-availability
CREATE TABLE partners.partner_availability (
    partner_id        UUID PRIMARY KEY,
    accepting_orders  BOOLEAN NOT NULL DEFAULT TRUE,
    temp_close_reason VARCHAR(255),
    temp_close_until  TIMESTAMPTZ,                 -- NULL = до ручного включения
    updated_at        TIMESTAMPTZ NOT NULL DEFAULT now()
);

--changeset foodsave:partner-hours
CREATE TABLE partners.partner_hours (
    partner_id   UUID NOT NULL,
    day_of_week  SMALLINT NOT NULL,               -- 1=Пн .. 7=Вс (ISO)
    working      BOOLEAN NOT NULL DEFAULT TRUE,
    open_time    TIME,
    close_time   TIME,
    PRIMARY KEY (partner_id, day_of_week)
);

--changeset foodsave:partner-holidays
CREATE TABLE partners.partner_holidays (
    id          UUID PRIMARY KEY,
    partner_id  UUID NOT NULL,
    holiday_date DATE NOT NULL,
    closed      BOOLEAN NOT NULL DEFAULT TRUE,
    open_time   TIME,
    close_time  TIME,
    UNIQUE (partner_id, holiday_date)
);
CREATE INDEX ix_partner_holidays_partner ON partners.partner_holidays (partner_id, holiday_date);
