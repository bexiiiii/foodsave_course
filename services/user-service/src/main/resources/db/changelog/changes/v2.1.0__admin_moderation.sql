--liquibase formatted sql

--changeset foodsave:user-audit-log
-- Аудит блокировок покупателей. AuditLog из shared-domain сканируется
-- user-service давно, а таблицу в changelog так и не завели: на dev она
-- создана вручную, поэтому IF NOT EXISTS.
CREATE TABLE IF NOT EXISTS users.audit_log (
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
CREATE INDEX IF NOT EXISTS ix_user_audit_resource ON users.audit_log (resource_type, resource_id, created_at DESC);

--changeset foodsave:users-last-city-index
-- Фильтр списка покупателей по городу.
CREATE INDEX IF NOT EXISTS ix_users_last_city ON users.users (last_city_id);
