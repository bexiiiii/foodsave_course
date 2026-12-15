--liquibase formatted sql

--changeset foodsave:user-has-ordered
-- Флаг «хоть раз покупал» — локально, без похода в order-service на каждую
-- проверку. Ставится по событию order.created (успешная оплата), сбрасывать
-- не нужно: как только человек купил один раз, Day-0-триггер про него
-- больше не спрашивает.
ALTER TABLE users.users ADD COLUMN has_ordered BOOLEAN NOT NULL DEFAULT FALSE;
CREATE INDEX ix_users_day0_candidates ON users.users (created_at) WHERE NOT has_ordered;
