#!/usr/bin/env bash
# Заливает демо-данные в dev-окружение. Скрипт идемпотентный: гоняйте
# сколько угодно раз, он обновляет уже существующие строки, а не плодит новые.
#
#   ./infra/demo/seed.sh                 # локально, если psql видит контейнер
#   ssh root@HOST 'bash -s' < seed.sh    # на сервере
#
# Что заполняется:
#   01-boxes     — окно выдачи на сегодня, остатки, галереи, теги диет
#   02-users     — имена, телефоны, аватары, местоположение, предпочтения
#   03-loyalty   — баллы, уровни, реферальный код и приглашённые
#   04-partners  — сотрудники заведений и часы работы
#   05-payments  — проводки, комиссии, возвраты, реквизиты для выплат
#   06/07        — демо-логин demo@foodsave.kz: баллы, приглашённые, гео
#   08-reviews   — отзывы, ответы заведений и агрегат рейтинга
#   11-14        — меню, шаблоны боксов, уведомления, праздничные дни
#   16-22        — заведения рядом, промокоды, сторис, коды выданных заказов
#   24-26        — заведения и боксы в Астане
set -euo pipefail

PG_CONTAINER="${PG_CONTAINER:-foodsave-postgres}"
PG_USER="${PG_USER:-foodsave}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"

run() { # run <db> <file>
  echo "→ $2 → $1"
  docker exec -i "$PG_CONTAINER" psql -v ON_ERROR_STOP=1 -U "$PG_USER" -d "$1" < "$HERE/$2"
}

run foodsave_boxes    01-boxes.sql
run foodsave_users    02-users.sql
run foodsave_loyalty  03-loyalty.sql
run foodsave_partners 04-partners.sql
run foodsave_payments 05-payments.sql

run foodsave_reviews  08-reviews.sql
run foodsave_menu     11-menu.sql
run foodsave_boxes    12-boxes-templates.sql
run foodsave_partners 14-holidays.sql

# Заведения рядом (Шымкент + Алматы), в том числе закрытые и без боксов,
# их точки, боксы, промокоды, сторис с кнопками всех видов.
run foodsave_partners    16-venues.sql
run foodsave_geo         17-venues-geo.sql
run foodsave_boxes       18-venues-boxes.sql
run foodsave_loyalty     19-promos.sql
run foodsave_advertising 20-stories.sql
run foodsave_orders      21-orders.sql
run foodsave_notifications 22-notifications-texts.sql
run foodsave_partners    23-partner-covers.sql
run foodsave_partners    24-astana-venues.sql
run foodsave_geo         25-astana-geo.sql
run foodsave_boxes       26-astana-boxes.sql

# Рейтинг в карточке заведения денормализован и лежит в другой базе, чем
# сами отзывы. Считаем его из review-service и переносим, иначе карточка и
# список отзывов показывают разные числа.
echo "→ рейтинг partners ← reviews"
docker exec -i "$PG_CONTAINER" psql -tAX -U "$PG_USER" -d foodsave_reviews -c \
  "SELECT format('UPDATE partners.partners SET rating_cached=%s, rating_count=%s, updated_at=now() WHERE id=''%s'';',
                 round(avg(rating)::numeric, 2), count(*), partner_id)
     FROM reviews.reviews WHERE status = 'PUBLISHED' GROUP BY partner_id" \
  | docker exec -i "$PG_CONTAINER" psql -q -U "$PG_USER" -d foodsave_partners

# Демо-логин demo@foodsave.kz заводится обычной регистрацией, поэтому его
# keycloak_id в каждом окружении свой — достаём его, а не зашиваем в файл.
DEMO_KC="$(docker exec -i "$PG_CONTAINER" psql -tAX -U "$PG_USER" -d foodsave_users \
  -c "SELECT keycloak_id FROM users.users WHERE email = 'demo@foodsave.kz'" | tr -d '[:space:]')"

# Владелец Coffee Original — на него вешаются уведомления в колокольчике.
COFFEE_KC="$(docker exec -i "$PG_CONTAINER" psql -tAX -U "$PG_USER" -d foodsave_partners \
  -c "SELECT keycloak_user_id FROM partners.partners WHERE id = 'd0d00000-0000-0000-0000-0000000000a1'" \
  | tr -d '[:space:]')"
if [ -n "$DEMO_KC" ]; then
  echo "→ 06-demo-loyalty.sql → foodsave_loyalty (demo_kc=$DEMO_KC)"
  docker exec -i "$PG_CONTAINER" psql -v ON_ERROR_STOP=1 -v demo_kc="$DEMO_KC" \
    -U "$PG_USER" -d foodsave_loyalty < "$HERE/06-demo-loyalty.sql"
  run foodsave_users 07-demo-user.sql

  echo "→ 13-notifications.sql → foodsave_notifications"
  docker exec -i "$PG_CONTAINER" psql -v ON_ERROR_STOP=1 -v coffee_kc="$COFFEE_KC" \
    -U "$PG_USER" -d foodsave_notifications < "$HERE/13-notifications.sql"
else
  echo "! demo@foodsave.kz не найден — пропускаю 06/07."
  echo "  Заведите его через POST /api/v1/auth/register и повторите."
fi

# Карточки заведений кэшируются в Redis, иначе часы работы и рейтинг
# останутся старыми до истечения TTL. Пароль берём из самого контейнера:
# он задан флагом --requirepass, а не переменной окружения.
REDIS="${REDIS_CONTAINER:-foodsave-redis}"
REDIS_PASSWORD="${REDIS_PASSWORD:-$(docker inspect "$REDIS" \
  --format '{{json .Config.Cmd}}' 2>/dev/null \
  | tr ',' '\n' | grep -A1 requirepass | tail -1 | tr -d '"[] ')}"
docker exec "$REDIS" sh -c "redis-cli ${REDIS_PASSWORD:+-a '$REDIS_PASSWORD'} --no-auth-warning \
  --scan --pattern 'partner:brief:*' | xargs -r redis-cli ${REDIS_PASSWORD:+-a '$REDIS_PASSWORD'} --no-auth-warning del" \
  >/dev/null 2>&1 || echo "! кэш partner:brief не очищен — почистите вручную"

echo "готово"
