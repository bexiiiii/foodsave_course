--liquibase formatted sql

--changeset foodsave:box-food-categories
-- Категория блюда (выпечка, десерты, готовая еда…) — свойство бокса, а не
-- заведения. Раньше фильтр «Десерты» искал заведения с категорией dessert,
-- таких не бывает, и выдача была пустой.
ALTER TABLE boxes.boxes ADD COLUMN IF NOT EXISTS food_categories TEXT[] NOT NULL DEFAULT '{}';
CREATE INDEX IF NOT EXISTS ix_boxes_food_categories ON boxes.boxes USING gin (food_categories);
