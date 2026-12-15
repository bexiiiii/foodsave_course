--liquibase formatted sql

--changeset foodsave:box-quantity-total
-- Знаменатель для «осталось 3 из 10»: quantity_available убывает с продажами,
-- а исходное количество прежде нигде не хранилось.
ALTER TABLE boxes.boxes
    ADD COLUMN IF NOT EXISTS quantity_total INTEGER;

UPDATE boxes.boxes SET quantity_total = GREATEST(quantity_available, 1)
WHERE quantity_total IS NULL;

ALTER TABLE boxes.boxes
    ALTER COLUMN quantity_total SET DEFAULT 0,
    ALTER COLUMN quantity_total SET NOT NULL;
