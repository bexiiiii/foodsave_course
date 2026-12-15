--liquibase formatted sql

--changeset foodsave:category-kinds
-- В одном справочнике лежали и виды заведений (пекарня, кафе), и категории
-- блюд (десерты, готовая еда). Это разные вещи: вид — свойство заведения,
-- категория блюда — свойство бокса. Разводим их полем kind.
ALTER TABLE partners.categories
    ADD COLUMN IF NOT EXISTS kind VARCHAR(16) NOT NULL DEFAULT 'ESTABLISHMENT';
CREATE INDEX IF NOT EXISTS ix_categories_kind ON partners.categories (kind, sort_order);

UPDATE partners.categories SET kind = 'DISH'
 WHERE slug IN ('coffee', 'vegetables', 'ready', 'dairy', 'dessert');

-- У видов заведений английское и казахское названия были скопированы с русского.
UPDATE partners.categories SET name_en = 'Bakery',      name_kz = 'Наубайхана', sort_order = 1 WHERE slug = 'bakery';
UPDATE partners.categories SET name_en = 'Cafe',        name_kz = 'Кафе',       sort_order = 2 WHERE slug = 'cafe';
UPDATE partners.categories SET name_en = 'Restaurant',  name_kz = 'Мейрамхана', sort_order = 3 WHERE slug = 'restaurant';
UPDATE partners.categories SET name_en = 'Supermarket', name_kz = 'Супермаркет', sort_order = 4 WHERE slug = 'supermarket';

UPDATE partners.categories SET sort_order = 10 WHERE slug = 'ready';
UPDATE partners.categories SET sort_order = 11 WHERE slug = 'coffee';
UPDATE partners.categories SET sort_order = 13 WHERE slug = 'dessert';
UPDATE partners.categories SET sort_order = 15 WHERE slug = 'vegetables';
UPDATE partners.categories SET sort_order = 16 WHERE slug = 'dairy';

INSERT INTO partners.categories (id, slug, name, name_kz, name_en, icon_url, sort_order, hidden, kind)
SELECT gen_random_uuid(), v.slug, v.name, v.name_kz, v.name_en,
       (SELECT c.icon_url FROM partners.categories c WHERE c.slug = v.icon_from), v.sort_order, FALSE, v.kind
FROM (VALUES
    ('confectionery', 'Кондитерская', 'Кондитерлік', 'Confectionery', 'dessert',  5, 'ESTABLISHMENT'),
    ('fastfood',      'Фастфуд',      'Фастфуд',     'Fast food',     'ready',    6, 'ESTABLISHMENT'),
    ('pastry',        'Выпечка',      'Тоқаш',       'Pastry',        'bakery',  12, 'DISH'),
    ('bread',         'Хлеб',         'Нан',         'Bread',         'bakery',  14, 'DISH'),
    ('fruits',        'Фрукты',       'Жемістер',    'Fruits',        'vegetables', 17, 'DISH')
) AS v(slug, name, name_kz, name_en, icon_from, sort_order, kind)
WHERE NOT EXISTS (SELECT 1 FROM partners.categories c WHERE c.slug = v.slug);
