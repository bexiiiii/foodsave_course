--liquibase formatted sql

--changeset foodsave:review-display-snapshots
-- Карточка отзыва в кабинете показывает имя покупателя и название бокса.
-- Ходить за ними в user-service и box-service на каждый показ — три сетевых
-- вызова ради двух строк, поэтому снимаем их один раз, при создании отзыва.
-- Названия и имена потом могут меняться, и это правильно: в отзыве должно
-- остаться то, что человек на самом деле покупал.
ALTER TABLE reviews.reviews ADD COLUMN box_title     VARCHAR(255);
ALTER TABLE reviews.reviews ADD COLUMN customer_name VARCHAR(200);

--changeset foodsave:review-partner-answered-index
-- Вкладки «Без ответа» / «С ответом» фильтруют по наличию ответа.
CREATE INDEX IF NOT EXISTS ix_reviews_partner_reply
    ON reviews.reviews (partner_id, (partner_reply IS NOT NULL), created_at DESC);
