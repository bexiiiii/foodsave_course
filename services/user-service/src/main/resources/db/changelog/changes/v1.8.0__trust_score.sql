--liquibase formatted sql

--changeset foodsave:user-trust-score
-- Новый пользователь начинает с 80, а не 100 — ему ещё надо доказать
-- нормальное поведение. См. advisory doc CTO про FoodSave Trust Score.
ALTER TABLE users.users ADD COLUMN trust_score INTEGER NOT NULL DEFAULT 80;
ALTER TABLE users.users ADD COLUMN restricted_until TIMESTAMPTZ;

--changeset foodsave:user-trust-score-log
-- Аудит начислений и штрафов: без него нельзя объяснить пользователю,
-- почему его статус изменился, и нельзя отладить саму формулу.
CREATE TABLE users.trust_score_log (
    id          UUID PRIMARY KEY,
    user_id     UUID NOT NULL,
    order_id    UUID,
    delta       INTEGER NOT NULL,
    reason      VARCHAR(50) NOT NULL,
    score_after INTEGER NOT NULL,
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_trust_score_log_user ON users.trust_score_log (user_id, created_at DESC);
