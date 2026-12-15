--liquibase formatted sql

--changeset foodsave:payments-audit-log
-- Журнал действий с выплатами (одобрение, отказ, «выплачено»): кто, когда,
-- было → стало. Сущность общая (shared AuditLog), таблица у каждого сервиса своя.
-- IF NOT EXISTS: на части стендов таблицу могли завести руками.
CREATE TABLE IF NOT EXISTS payments.audit_log (
    id              UUID PRIMARY KEY,
    actor_user_id   UUID,
    actor_role      VARCHAR(50) NOT NULL,
    action          VARCHAR(100) NOT NULL,
    resource_type   VARCHAR(100),
    resource_id     UUID,
    before_data     JSONB,
    after_data      JSONB,
    ip_address      VARCHAR(45),
    user_agent      TEXT,
    success         BOOLEAN NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_payments_audit_resource ON payments.audit_log (resource_type, resource_id, created_at DESC);
CREATE INDEX IF NOT EXISTS ix_payments_audit_actor    ON payments.audit_log (actor_user_id, created_at DESC);
