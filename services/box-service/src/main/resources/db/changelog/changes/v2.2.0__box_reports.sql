--liquibase formatted sql

--changeset foodsave:box-reports
-- Жалобы покупателей на бокс: не тот состав, испорчено, не совпадает с фото.
-- Одна жалоба на бокс от человека — повтор обновляет текст.
CREATE TABLE IF NOT EXISTS boxes.box_reports (
    id          UUID PRIMARY KEY,
    box_id      UUID NOT NULL REFERENCES boxes.boxes(id) ON DELETE CASCADE,
    partner_id  UUID NOT NULL,
    user_id     UUID NOT NULL,
    order_id    UUID,
    reason      VARCHAR(32) NOT NULL,
    comment     VARCHAR(2000),
    status      VARCHAR(16) NOT NULL DEFAULT 'NEW',
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at  TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_box_report_user UNIQUE (box_id, user_id)
);
CREATE INDEX IF NOT EXISTS ix_box_reports_status ON boxes.box_reports (status, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_box_reports_partner ON boxes.box_reports (partner_id, created_at DESC);
