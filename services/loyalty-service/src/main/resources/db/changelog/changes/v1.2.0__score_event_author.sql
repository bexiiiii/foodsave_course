--liquibase formatted sql

--changeset foodsave:loyalty-score-event-author
-- Кто провёл ручную корректировку и полный текст причины: раньше причина
-- обрезалась до 64 символов внутри reason, а автора не было вовсе.
ALTER TABLE loyalty.score_events ADD COLUMN IF NOT EXISTS created_by UUID;
ALTER TABLE loyalty.score_events ADD COLUMN IF NOT EXISTS note VARCHAR(500);
CREATE INDEX IF NOT EXISTS ix_score_events_adjustments
    ON loyalty.score_events (created_at DESC)
    WHERE reason LIKE 'ADJUSTMENT%';

--changeset foodsave:loyalty-referral-stats-indexes
-- Статистика рефералки для админки: группировка по пригласившему.
CREATE INDEX IF NOT EXISTS ix_user_scores_referred_by
    ON loyalty.user_scores (referred_by, created_at)
    WHERE referred_by IS NOT NULL;
