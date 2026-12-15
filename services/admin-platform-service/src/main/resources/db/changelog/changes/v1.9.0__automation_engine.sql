--liquibase formatted sql

--changeset foodsave:adminplatform-automation-engine
-- Движок автоматизаций: что именно сделано по срабатыванию (действие, объект, источник запуска).
ALTER TABLE admin_platform.automation_executions
    ADD COLUMN IF NOT EXISTS trigger_type VARCHAR(48),
    ADD COLUMN IF NOT EXISTS action_type  VARCHAR(24),
    ADD COLUMN IF NOT EXISTS object_label VARCHAR(255),
    ADD COLUMN IF NOT EXISTS source       VARCHAR(12) NOT NULL DEFAULT 'EVENT';
CREATE INDEX IF NOT EXISTS ix_automation_exec_time ON admin_platform.automation_executions (executed_at DESC);
CREATE INDEX IF NOT EXISTS ix_automation_exec_object ON admin_platform.automation_executions (rule_id, object_id, executed_at DESC);

-- Факты из событий платформы (неявки, отмены заведением, отзывы, обращения) для условий
-- «за последние N дней» и для проверки правила на истории.
CREATE TABLE IF NOT EXISTS admin_platform.automation_facts (
    id          UUID PRIMARY KEY,
    kind        VARCHAR(48) NOT NULL,
    partner_id  UUID,
    customer_id UUID,
    object_id   UUID,
    data        TEXT,
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_automation_facts_customer ON admin_platform.automation_facts (kind, customer_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_automation_facts_partner ON admin_platform.automation_facts (kind, partner_id, occurred_at DESC);
CREATE INDEX IF NOT EXISTS ix_automation_facts_time ON admin_platform.automation_facts (kind, occurred_at DESC);

-- Когда плановое правило проверялось последний раз (раз в день после заданного времени).
CREATE TABLE IF NOT EXISTS admin_platform.automation_rule_state (
    rule_id      UUID PRIMARY KEY,
    last_run_at  TIMESTAMPTZ,
    last_run_day DATE
);
