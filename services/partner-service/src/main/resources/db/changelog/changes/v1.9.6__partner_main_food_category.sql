--liquibase formatted sql

--changeset foodsave:partner-main-food-category
-- Основная категория еды заведения — слаг каталога с kind=DISH («выпечка», «суши»…).
-- Партнёрская панель подставляет её по умолчанию в категорию нового бокса.
ALTER TABLE partners.partners
    ADD COLUMN IF NOT EXISTS main_food_category VARCHAR(100);

-- Уже принятые заведения: первая кухня из заявки (в форме заявки она считается основной).
UPDATE partners.partners p
SET main_food_category = a.details -> 'cuisineSlugs' ->> 0
FROM partners.partner_applications a
WHERE a.partner_id = p.id
  AND p.main_food_category IS NULL
  AND jsonb_typeof(a.details -> 'cuisineSlugs') = 'array'
  AND jsonb_array_length(a.details -> 'cuisineSlugs') > 0;
