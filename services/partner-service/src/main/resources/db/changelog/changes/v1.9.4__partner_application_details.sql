--liquibase formatted sql

--changeset foodsave:partner-application-details
-- Дополнительные данные заявки «Подключить заведение»: кухни (DISH-категории),
-- рабочие дни и часы по дням, юрлицо (название, БИН/ИИН, форма собственности).
-- Всё необязательное и только для просмотра администратором — одной jsonb-колонкой.
ALTER TABLE partners.partner_applications
    ADD COLUMN IF NOT EXISTS details JSONB;
