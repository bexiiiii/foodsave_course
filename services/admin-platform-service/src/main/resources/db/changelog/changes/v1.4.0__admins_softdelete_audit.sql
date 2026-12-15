--liquibase formatted sql

--changeset foodsave:adminplatform-admin-profile
-- Данные администратора, которые вводит Super Admin при создании (пароль — только в Keycloak).
ALTER TABLE admin_platform.admin_users
    ADD COLUMN IF NOT EXISTS first_name VARCHAR(100),
    ADD COLUMN IF NOT EXISTS last_name  VARCHAR(100),
    ADD COLUMN IF NOT EXISTS phone      VARCHAR(32),
    ADD COLUMN IF NOT EXISTS created_by UUID;

--changeset foodsave:adminplatform-softdelete
-- Мягкое удаление: строки не удаляются, админка показывает их зачёркнутыми.
ALTER TABLE admin_platform.admin_users
    ADD COLUMN IF NOT EXISTS deleted_at      TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deleted_by      UUID,
    ADD COLUMN IF NOT EXISTS deleted_by_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS delete_reason   TEXT;
ALTER TABLE admin_platform.admin_roles
    ADD COLUMN IF NOT EXISTS deleted_at      TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deleted_by      UUID,
    ADD COLUMN IF NOT EXISTS deleted_by_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS delete_reason   TEXT;
ALTER TABLE admin_platform.automation_rules
    ADD COLUMN IF NOT EXISTS deleted_at      TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS deleted_by      UUID,
    ADD COLUMN IF NOT EXISTS deleted_by_name VARCHAR(255),
    ADD COLUMN IF NOT EXISTS delete_reason   TEXT;
-- Имя удалённой роли можно занять заново: уникальность только среди живых.
ALTER TABLE admin_platform.admin_roles DROP CONSTRAINT IF EXISTS admin_roles_name_key;
CREATE UNIQUE INDEX IF NOT EXISTS ux_admin_roles_name_alive
    ON admin_platform.admin_roles (lower(name)) WHERE deleted_at IS NULL;

--changeset foodsave:adminplatform-audit-v2
-- Единый журнал: кто (имя и роль на момент действия), тип действия, откуда пришла запись.
ALTER TABLE admin_platform.platform_audit
    ADD COLUMN IF NOT EXISTS actor_name      VARCHAR(255),
    ADD COLUMN IF NOT EXISTS actor_role_name VARCHAR(64),
    ADD COLUMN IF NOT EXISTS action_kind     VARCHAR(16),
    ADD COLUMN IF NOT EXISTS source_service  VARCHAR(64),
    ADD COLUMN IF NOT EXISTS source_id       VARCHAR(64),
    ADD COLUMN IF NOT EXISTS success         BOOLEAN NOT NULL DEFAULT TRUE;
ALTER TABLE admin_platform.platform_audit ALTER COLUMN resource_type TYPE VARCHAR(100);
CREATE INDEX IF NOT EXISTS ix_platform_audit_created ON admin_platform.platform_audit (created_at DESC);
CREATE INDEX IF NOT EXISTS ix_platform_audit_kind ON admin_platform.platform_audit (action_kind, created_at DESC);
-- Копия из сервиса приходит по шине «как минимум один раз» — повтор отбрасываем.
CREATE UNIQUE INDEX IF NOT EXISTS ux_platform_audit_source
    ON admin_platform.platform_audit (source_service, source_id) WHERE source_id IS NOT NULL;
UPDATE admin_platform.platform_audit SET action_kind = CASE
        WHEN action ~ '(DELETE|REMOVE)' THEN 'DELETE'
        WHEN action ~ '(CREATE|REGISTER|_ADD)' THEN 'CREATE'
        WHEN action ~ '(STATUS|APPROVE|REJECT|BLOCK|SUSPEND|RESUME|ACTIVATE|PAUSE|CANCEL|COMPLETE|RESOLVE|RESTORE|FALSE_POSITIVE|REVIEWING)' THEN 'STATUS'
        WHEN action ~ '(LOGIN|PASSWORD|IMPERSONAT|SESSION|ROLE)' THEN 'ACCESS'
        ELSE 'UPDATE' END
    WHERE action_kind IS NULL;
UPDATE admin_platform.platform_audit SET success = FALSE WHERE comment LIKE 'ERROR%';
