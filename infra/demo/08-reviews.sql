-- База: foodsave_reviews
--
-- Отзывы и агрегат рейтинга. order_id обязателен и уникален (один отзыв
-- на заказ), поэтому у демо-отзывов он свой, синтетический — заказы живут
-- в другой базе, внешнего ключа между ними нет. Агрегат пересчитывается сервисом только когда
-- отзыв приходит через API, поэтому засеянные напрямую строки его не двигают:
-- в карточке заведения висел 0.0 при живых отзывах. Пересчитываем явно.
BEGIN;

INSERT INTO reviews.reviews
  (id, order_id, customer_id, partner_id, rating, text, status, created_at, updated_at)
VALUES
  ('d0d00000-0000-0000-0000-0000000003a1', 'd0d00000-0000-0000-0000-0000000004a1', 'b77d35a0-13af-43d4-8463-da2b75236a48',
   'd0d00000-0000-0000-0000-0000000000a3', 5,
   'Овощи свежие, набор большой. Забрал в 21:30, всё как на фото.',
   'PUBLISHED', now() - interval '6 days', now() - interval '6 days'),
  ('d0d00000-0000-0000-0000-0000000003a2', 'd0d00000-0000-0000-0000-0000000004a2', '8c519712-f7f1-428c-9271-8a484db96f6a',
   'd0d00000-0000-0000-0000-0000000000a3', 4,
   'Хороший состав, но зелень была подвявшая. За такую цену — нормально.',
   'PUBLISHED', now() - interval '3 days', now() - interval '3 days'),
  ('d0d00000-0000-0000-0000-0000000003a3', 'd0d00000-0000-0000-0000-0000000004a3', 'a807210e-8d4d-4fe4-901c-38f433c377ae',
   'd0d00000-0000-0000-0000-0000000000a3', 5,
   'Второй раз беру, всё отлично. Персонал выдаёт быстро.',
   'PUBLISHED', now() - interval '1 days', now() - interval '1 days'),
  ('d0d00000-0000-0000-0000-0000000003a4', 'd0d00000-0000-0000-0000-0000000004a4', 'f578a921-2e3d-4712-8ed6-c8709760f732',
   'd0d00000-0000-0000-0000-0000000000a1', 5,
   'Кофе-бокс — лучшее, что тут есть. Десерты свежие.',
   'PUBLISHED', now() - interval '2 days', now() - interval '2 days'),
  ('d0d00000-0000-0000-0000-0000000003a5', 'd0d00000-0000-0000-0000-0000000004a5', 'db4d9e61-0157-491c-999b-09cdd420a7f5',
   'd0d00000-0000-0000-0000-0000000000a2', 4,
   'Хлеб отличный, но к 21:00 разбирают почти всё.',
   'PUBLISHED', now() - interval '4 days', now() - interval '4 days')
ON CONFLICT (order_id) DO NOTHING;

-- Ответ заведения: карточка отзыва умеет его показывать, показывать было нечего.
UPDATE reviews.reviews
SET partner_reply = 'Спасибо! Зелень теперь докладываем последней партией.',
    partner_reply_at = now() - interval '2 days'
WHERE id = 'd0d00000-0000-0000-0000-0000000003a2';

INSERT INTO reviews.partner_rating_cache (partner_id, avg_rating, review_count, updated_at)
SELECT partner_id, round(avg(rating)::numeric, 2), count(*), now()
FROM reviews.reviews WHERE status = 'PUBLISHED' GROUP BY partner_id
ON CONFLICT (partner_id) DO UPDATE SET
  avg_rating = EXCLUDED.avg_rating,
  review_count = EXCLUDED.review_count,
  updated_at = now();

COMMIT;
