--liquibase formatted sql

--changeset foodsave:pos-sync-schedule
-- Плановая синхронизация: интервал на заведение, когда следующая, последний успех/ошибка
-- и счётчик неудач подряд (по нему — повтор с нарастающей паузой).
ALTER TABLE pos.pos_credentials
    ADD COLUMN sync_interval_minutes INTEGER NOT NULL DEFAULT 10,
    ADD COLUMN next_sync_at          TIMESTAMPTZ,
    ADD COLUMN last_success_at       TIMESTAMPTZ,
    ADD COLUMN last_full_sync_at     TIMESTAMPTZ,
    ADD COLUMN last_error            TEXT,
    ADD COLUMN last_error_at         TIMESTAMPTZ,
    ADD COLUMN consecutive_failures  INTEGER NOT NULL DEFAULT 0;

CREATE INDEX ix_pos_credentials_next_sync ON pos.pos_credentials (next_sync_at) WHERE is_active;

ALTER TABLE pos.sync_runs
    ADD COLUMN sync_trigger       VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    ADD COLUMN categories_synced  INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN items_unchanged    INTEGER NOT NULL DEFAULT 0,
    ADD COLUMN items_removed      INTEGER NOT NULL DEFAULT 0;

--changeset foodsave:pos-credentials-soft-delete
-- Отключение кассы — мягкое: строка остаётся, ключи стираются, здесь кто, когда и почему.
ALTER TABLE pos.pos_credentials
    ADD COLUMN deleted_at      TIMESTAMPTZ,
    ADD COLUMN deleted_by      UUID,
    ADD COLUMN deleted_by_name VARCHAR(255),
    ADD COLUMN delete_reason   TEXT;

--changeset foodsave:pos-item-snapshots
-- Что мы последний раз отправили в меню по каждой позиции кассы: отпечаток полей.
-- Позволяет слать только изменения и заметить позиции, пропавшие из кассы.
CREATE TABLE pos.item_snapshots (
    id                   UUID PRIMARY KEY,
    partner_id           UUID NOT NULL,
    external_id          VARCHAR(128) NOT NULL,
    fingerprint          VARCHAR(64) NOT NULL,
    name                 VARCHAR(255) NOT NULL,
    price                NUMERIC(12, 2),
    category_external_id VARCHAR(128),
    removed              BOOLEAN NOT NULL DEFAULT FALSE,
    updated_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_item_snapshots UNIQUE (partner_id, external_id)
);

--changeset foodsave:pos-sync-runs-connection-events
-- В истории — и события подключения: CONNECTED / UPDATED / DISCONNECTED, кто и что (система, причина).
-- Живут в sync_runs, поэтому переживают повторное подключение кассы.
ALTER TABLE pos.sync_runs
    ADD COLUMN actor_name VARCHAR(255),
    ADD COLUMN note       TEXT;
