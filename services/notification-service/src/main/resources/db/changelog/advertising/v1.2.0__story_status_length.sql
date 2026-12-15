--liquibase formatted sql

--changeset foodsave:stories-status-length
-- PENDING_MODERATION не помещался в VARCHAR(16): партнёрская сторис падала
-- при сохранении.
ALTER TABLE advertising.stories ALTER COLUMN status TYPE VARCHAR(32);
