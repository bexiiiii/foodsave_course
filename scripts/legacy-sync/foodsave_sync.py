#!/usr/bin/env python3
"""
FoodSave legacy -> new catalog synchronizer (v2).

Direction: OLD backend (Telegram mini-app, DB `foodsave` on <legacy-db-host>, reached through
the SSH tunnel) -> NEW platform (foodsave_partners / foodsave_geo / foodsave_boxes).

What it does every SYNC_INTERVAL_SEC (default 15s):
  * stores  -> partners.partners (+ hours, availability, category, ru translation, geo)
  * products -> boxes.boxes (price, photos, quantity = legacy available_quantity, pickup window,
    AVAILABLE / SOLD_OUT / hidden), using the same availability rules as the legacy
    ProductAvailability.isAvailable; anything no longer live in legacy is hidden.
  * Telegram notification to the admin chats for orders placed in the new app
    (claimed once via orders.order_notification_sent_at, same flag the legacy app uses).

Reverse direction (SYNC_PUSH_NATIVE_BOXES=true): a box created on the NEW platform by a venue
that also has a store in the old backend is written there as a product, so the mini-app sells
it too. From then on the old DB owns its stock like for any legacy box: order-service reserves
there (orders.legacy_box_links tells it which product), this script pulls the quantity back and
pushes the venue's edits (title, price, pickup window, hide) to the product.

What it does NOT do any more: push orders. Orders and stock reservation for legacy boxes
are handled synchronously by order-service (LegacyBridge, FOODSAVE legacy.enabled=true):
the old backend is the single source of truth for the stock of legacy-sourced boxes.

All credentials come from the environment (see docker-compose.prod.yml `legacy-sync`).
`--run-once` runs a single cycle; `--dry-run` rolls back every write (for verification).
"""

import html
import json
import logging
import os
import re
import signal
import sys
import time
import urllib.parse
import urllib.request
import uuid
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import psycopg2
from psycopg2.extras import RealDictCursor

logging.basicConfig(level=os.environ.get("LOG_LEVEL", "INFO"),
                    format="%(asctime)s [%(levelname)s] %(message)s",
                    handlers=[logging.StreamHandler(sys.stdout)])
log = logging.getLogger("foodsave-legacy-sync")

ALMATY = ZoneInfo("Asia/Almaty")
CITY_ID = os.environ.get("SYNC_CITY_ID", "d0d00000-0000-0000-0000-000000000002")  # Астана
PARTNER_PREFIX = "00000000-0000-0000-0001-"
BOX_PREFIX = "00000000-0000-0000-0002-"
TRANSLATION_NS = uuid.UUID("6f1c3a52-6a2b-4d0e-9a51-1e6d3c1b2a10")
INTERVAL = int(os.environ.get("SYNC_INTERVAL_SEC", "15"))
DRY_RUN = "--dry-run" in sys.argv
MAX_IMAGES = 5
# Магазины мини-аппа, которые на новой платформе заведены вручную (своё меню, логины, боксы):
# их не синхронизируем, иначе в приложении будут дубли. SYNC_EXCLUDE_STORE_IDS=12,32,33
EXCLUDE_STORES = {int(x) for x in os.environ.get("SYNC_EXCLUDE_STORE_IDS", "").replace(" ", "").split(",") if x}


def _partner_store_map(raw):
    """SYNC_PARTNER_STORE_MAP=<partner uuid>:<store id>,… — venues made by hand on the new platform
    that have a twin store in the old backend (their stores are in SYNC_EXCLUDE_STORE_IDS)."""
    out = {}
    for part in raw.replace(" ", "").split(","):
        pid, _, store = part.rpartition(":")
        try:
            out[str(uuid.UUID(pid))] = int(store)
        except ValueError:
            continue
    return out


PARTNER_STORE_MAP = _partner_store_map(os.environ.get("SYNC_PARTNER_STORE_MAP", ""))
PUSH_NATIVE = os.environ.get("SYNC_PUSH_NATIVE_BOXES", "false").strip().lower() == "true"
MAX_PUSH_PER_CYCLE = 20


def _coord_overrides(raw):
    """SYNC_COORD_OVERRIDES=14:51.168565:71.428581,20:51.1:71.4 → {14: (lat, lng)}."""
    out = {}
    for part in raw.replace(" ", "").split(","):
        bits = part.split(":")
        if len(bits) != 3:
            continue
        try:
            out[int(bits[0])] = (float(bits[1]), float(bits[2]))
        except ValueError:
            continue
    return out


# В мини-аппе у части магазинов точка на карте введена с ошибкой (например, долгота
# 70.43 вместо 71.43 — заведение оказывается в 70 км от города, маршрут не строится).
# Здесь точка задаётся вручную и переживает каждую синхронизацию.
COORD_OVERRIDES = _coord_overrides(os.environ.get("SYNC_COORD_OVERRIDES", ""))


def env(name, default=None, required=False):
    v = os.environ.get(name, default)
    if required and not v:
        raise SystemExit(f"missing env {name}")
    return v


LEGACY_DB = dict(host=env("LEGACY_DB_HOST", "host.docker.internal"),
                 port=int(env("LEGACY_DB_PORT", "5433")),
                 dbname=env("LEGACY_DB_NAME", "foodsave"),
                 user=env("LEGACY_DB_USERNAME", required=True),
                 password=env("LEGACY_DB_PASSWORD", required=True),
                 connect_timeout=5,
                 options="-c TimeZone=Asia/Almaty -c statement_timeout=20000",
                 application_name="foodsave-legacy-sync")
NEW_DB = dict(host=env("NEW_DB_HOST", "postgres"),
              port=int(env("NEW_DB_PORT", "5432")),
              user=env("NEW_DB_USERNAME", required=True),
              password=env("NEW_DB_PASSWORD", required=True),
              connect_timeout=5,
              application_name="foodsave-legacy-sync")
TELEGRAM_BOT_TOKEN = env("TELEGRAM_BOT_TOKEN", "")
# box.created для пушей «Новый бокс рядом» / «Любимое заведение выставило боксы»:
# боксы из старой системы пишутся в базу напрямую и мимо box-service события не было.
RABBIT_API = env("RABBITMQ_API", "http://rabbitmq:15672")
RABBIT_USER = env("RABBITMQ_USER", "")
RABBIT_PASSWORD = env("RABBITMQ_PASSWORD", "")
MAX_BOX_EVENTS = 30  # за цикл; сверх — в следующий раз бокс уже «старый», пуш не нужен
TELEGRAM_CHAT_IDS = [int(x) for x in env("TELEGRAM_ORDER_CHAT_IDS", "").replace(" ", "").split(",") if x]

# legacy categories.name -> new category slug
CATEGORY_RULES = [("пекар", "bakery"), ("кофе", "cafe"), ("ресторан", "restaurant"),
                  ("клубник", "confectionery"), ("сладост", "confectionery"), ("кондитер", "confectionery"),
                  ("быстр", "fastfood"), ("фаст", "fastfood"), ("маркет", "supermarket"),
                  ("магазин", "supermarket")]

# Основная категория еды заведения (partners.categories, kind = DISH) по тому, чем оно чаще всего
# торгует в старой системе. Без неё партнёр не может выкладывать боксы в новой панели.
DISH_RULES = [("клубник", "klubnika"), ("кондитер", "dessert"), ("сладост", "dessert"), ("пекар", "pastry"),
              ("хлеб", "bread"), ("кофе", "coffee"), ("быстр", "ready"), ("фаст", "ready"), ("ресторан", "ready")]

_stop = False


def _on_signal(*_):
    global _stop
    _stop = True


signal.signal(signal.SIGTERM, _on_signal)
signal.signal(signal.SIGINT, _on_signal)


def slugify(text):
    tr = {'а': 'a', 'б': 'b', 'в': 'v', 'г': 'g', 'д': 'd', 'е': 'e', 'ё': 'e', 'ж': 'zh', 'з': 'z', 'и': 'i',
          'й': 'y', 'к': 'k', 'л': 'l', 'м': 'm', 'н': 'n', 'о': 'o', 'п': 'p', 'р': 'r', 'с': 's', 'т': 't',
          'у': 'u', 'ф': 'f', 'х': 'h', 'ц': 'ts', 'ч': 'ch', 'ш': 'sh', 'щ': 'sch', 'ъ': '', 'ы': 'y', 'ь': '',
          'э': 'e', 'ю': 'yu', 'я': 'ya', 'ә': 'a', 'ғ': 'g', 'қ': 'q', 'ң': 'n', 'ө': 'o', 'ұ': 'u', 'ү': 'u',
          'һ': 'h', 'і': 'i'}
    out = [tr.get(ch, ch if ch.isalnum() else '-') for ch in (text or "").lower()]
    return re.sub(r'-+', '-', ''.join(out)).strip('-') or "store"


def map_category(name):
    c = (name or "").lower()
    for needle, slug in CATEGORY_RULES:
        if needle in c:
            return slug
    return "cafe"


def map_dish_category(*names):
    """First name that matches a rule wins: the store's most used product category, then its own category."""
    for name in names:
        c = (name or "").lower()
        for needle, slug in DISH_RULES:
            if needle in c:
                return slug
    return "ready"


def parse_hhmm(value, default):
    m = re.search(r"(\d{1,2}):(\d{2})", (value or "").strip())
    if not m:
        return default
    h, mn = int(m.group(1)), int(m.group(2))
    return (h, mn) if h < 24 and mn < 60 else default


def partner_id(store_id):
    return f"{PARTNER_PREFIX}{int(store_id):012d}"


def box_id(product_id):
    return f"{BOX_PREFIX}{int(product_id):012d}"


def legacy_conn():
    return psycopg2.connect(**LEGACY_DB)


def new_conn(dbname):
    schema = dbname.replace("foodsave_", "")
    return psycopg2.connect(dbname=dbname, options=f"-c search_path={schema},public", **NEW_DB)


def finish(conn):
    if DRY_RUN:
        conn.rollback()
    else:
        conn.commit()


_URL_OK = {}
# Проверяем только картинки с известных хранилищ: адреса пишет мини-апп, и
# произвольный URL не должен заставлять сервер ходить во внутреннюю сеть.
_IMAGE_HOSTS = ("foodsave.kz", "storage.yandexcloud.net")
_CHECKS_PER_CYCLE = 40
_checks_left = [_CHECKS_PER_CYCLE]


class _NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        return None


_OPENER = urllib.request.build_opener(_NoRedirect)


def _allowed_host(u):
    host = (urllib.parse.urlsplit(u).hostname or "").lower()
    return any(host == h or host.endswith("." + h) for h in _IMAGE_HOSTS)


def url_ok(u, ttl=6 * 3600):
    """Открывается ли картинка. Кэшируем, чтобы не дёргать сервер каждые 15 секунд."""
    if not u or not str(u).lower().startswith("https://") or not _allowed_host(u):
        return False
    hit = _URL_OK.get(u)
    if hit and time.time() - hit[1] < ttl:
        return hit[0]
    if _checks_left[0] <= 0:
        return hit[0] if hit else True  # проверим в следующем цикле, пока считаем рабочей
    _checks_left[0] -= 1
    try:
        req = urllib.request.Request(u, method="GET", headers={"Range": "bytes=0-0", "User-Agent": "FoodSave-sync"})
        with _OPENER.open(req, timeout=4) as r:
            ok = r.status in (200, 206)
    except Exception:
        ok = False
    _URL_OK[u] = (ok, time.time())
    return ok


def reset_url_checks():
    _checks_left[0] = _CHECKS_PER_CYCLE


# ───────────────────────────── stores ─────────────────────────────

def sync_stores(lc):
    with lc.cursor(cursor_factory=RealDictCursor) as cur:
        cur.execute("""
            SELECT s.id, s.name, s.description, s.address, s.latitude, s.longitude, s.active, s.status,
                   s.cover_image_url, s.logo_url, s.opening_hours, s.closing_hours, s.created_at,
                   c.name AS category_name,
                   (SELECT pc.name FROM products pr JOIN categories pc ON pc.id = pr.category_id
                     WHERE pr.store_id = s.id GROUP BY pc.name ORDER BY count(*) DESC LIMIT 1) AS top_product_category,
                   (SELECT u FROM (
                        SELECT g.image_url AS u, (g.image_type = 'COVER') AS cov, pr.updated_at AS t
                          FROM product_gallery_images g JOIN products pr ON pr.id = g.product_id
                         WHERE pr.store_id = s.id
                        UNION ALL
                        SELECT pi.image_url, false, pr.updated_at
                          FROM product_images pi JOIN products pr ON pr.id = pi.product_id
                         WHERE pr.store_id = s.id
                    ) x WHERE u ~* '^https?://' ORDER BY cov DESC, t DESC LIMIT 1) AS store_photo
              FROM stores s
              LEFT JOIN categories c ON c.id::text = s.category
             ORDER BY s.id""")
        stores = [s for s in cur.fetchall() if int(s["id"]) not in EXCLUDE_STORES]
    if not stores:
        log.warning("legacy returned 0 stores — skipping store sync (safety)")
        return {}

    store_state = {}
    pc, gc = new_conn("foodsave_partners"), new_conn("foodsave_geo")
    try:
        with pc.cursor() as p, gc.cursor() as g:
            for s in stores:
                sid = s["id"]
                pid = partner_id(sid)
                name = (s["name"] or f"Store {sid}").strip()
                # PENDING в мини-аппе тоже показываем: владелец хочет видеть все заведения.
                active = bool(s["active"]) and s["status"] in ("ACTIVE", "PENDING")
                store_state[sid] = active
                lat = float(s["latitude"]) if s["latitude"] is not None else None
                lng = float(s["longitude"]) if s["longitude"] is not None else None
                if int(sid) in COORD_OVERRIDES:
                    lat, lng = COORD_OVERRIDES[int(sid)]
                if lat is None or lng is None:
                    # В мини-аппе точки нет — берём уже сохранённую у нас (геокод по адресу),
                    # если это не заглушка «центр Астаны». Иначе заведение не показываем.
                    p.execute("SELECT latitude, longitude FROM partners.partners WHERE id = %s", (pid,))
                    row = p.fetchone()
                    if row and row[0] is not None and (float(row[0]), float(row[1])) != (51.1605, 71.4704):
                        lat, lng = float(row[0]), float(row[1])
                    else:
                        # Точки нет нигде — ставим центр Астаны, но заведение не прячем.
                        log.warning("store %s has no coordinates — using Astana centre", sid)
                        lat, lng = 51.1605, 71.4704
                photo = s.get("store_photo") if url_ok(s.get("store_photo")) else None
                logo = s["logo_url"] if url_ok(s["logo_url"]) else photo
                # Обложки в мини-аппе нет ни у кого — берём фото еды этого заведения.
                cover = s["cover_image_url"] if url_ok(s["cover_image_url"]) else (photo or logo)
                oh, om = parse_hhmm(s["opening_hours"], (8, 0))
                ch, cm = parse_hhmm(s["closing_hours"], (23, 0))
                p.execute("""
                    INSERT INTO partners.partners (id, keycloak_user_id, foodsave_id, name, slug, city_id, status,
                        address, latitude, longitude, geo_point, locale, is_active, logo_url, cover_url,
                        rating_cached, rating_count, created_at, updated_at)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s,
                            ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography, 'ru', %s, %s, %s,
                            NULL, 0, COALESCE(%s, now()), now())
                    ON CONFLICT (id) DO UPDATE SET
                        name = EXCLUDED.name, slug = EXCLUDED.slug, city_id = EXCLUDED.city_id,
                        status = EXCLUDED.status, is_active = EXCLUDED.is_active, address = EXCLUDED.address,
                        latitude = EXCLUDED.latitude, longitude = EXCLUDED.longitude, geo_point = EXCLUDED.geo_point,
                        logo_url = COALESCE(EXCLUDED.logo_url, partners.partners.logo_url),
                        cover_url = COALESCE(EXCLUDED.cover_url, partners.partners.cover_url),
                        updated_at = now()
                    WHERE (partners.partners.name, partners.partners.status, partners.partners.is_active,
                           partners.partners.address, partners.partners.latitude, partners.partners.longitude,
                           partners.partners.logo_url, partners.partners.cover_url)
                      IS DISTINCT FROM
                          (EXCLUDED.name, EXCLUDED.status, EXCLUDED.is_active, EXCLUDED.address,
                           EXCLUDED.latitude, EXCLUDED.longitude,
                           COALESCE(EXCLUDED.logo_url, partners.partners.logo_url),
                           COALESCE(EXCLUDED.cover_url, partners.partners.cover_url))
                """, (pid, f"e0e00000-0000-0000-0001-{sid:012d}", f"FS-{sid}", name, f"{slugify(name)}-{sid}",
                      CITY_ID, "ACTIVE" if active else "SUSPENDED", (s["address"] or "Астана").strip(),
                      lat, lng, lng, lat, active, logo, cover, s["created_at"]))
                for dow in range(1, 8):
                    p.execute("""
                        INSERT INTO partners.partner_hours (partner_id, day_of_week, working, open_time, close_time)
                        VALUES (%s, %s, true, %s::time, %s::time)
                        ON CONFLICT (partner_id, day_of_week) DO UPDATE SET
                            working = true, open_time = EXCLUDED.open_time, close_time = EXCLUDED.close_time
                        WHERE (partners.partner_hours.open_time, partners.partner_hours.close_time, partners.partner_hours.working)
                              IS DISTINCT FROM (EXCLUDED.open_time, EXCLUDED.close_time, true)
                    """, (pid, dow, f"{oh:02d}:{om:02d}", f"{ch:02d}:{cm:02d}"))
                p.execute("""
                    INSERT INTO partners.partner_availability (partner_id, accepting_orders, updated_at)
                    VALUES (%s, %s, now())
                    ON CONFLICT (partner_id) DO UPDATE SET accepting_orders = EXCLUDED.accepting_orders,
                        temp_close_until = NULL, updated_at = now()
                    WHERE partners.partner_availability.accepting_orders IS DISTINCT FROM EXCLUDED.accepting_orders
                       OR partners.partner_availability.temp_close_until IS NOT NULL
                """, (pid, active))
                # Только пустую: категорию, которую заведение выбрало само, не трогаем. Слаг должен быть
                # в справочнике блюд, иначе панель его не покажет.
                p.execute("""
                    UPDATE partners.partners SET main_food_category = %s, updated_at = now()
                     WHERE id = %s AND (main_food_category IS NULL OR main_food_category = '')
                       AND EXISTS (SELECT 1 FROM partners.categories c
                                    WHERE c.slug = %s AND upper(c.kind) = 'DISH' AND NOT c.hidden)""",
                          (map_dish_category(s["top_product_category"], s["category_name"]), pid,
                           map_dish_category(s["top_product_category"], s["category_name"])))
                slug = map_category(s["category_name"])
                p.execute("DELETE FROM partners.partner_categories WHERE partner_id = %s AND category_slug <> %s",
                          (pid, slug))
                p.execute("INSERT INTO partners.partner_categories (partner_id, category_slug) VALUES (%s, %s) "
                          "ON CONFLICT DO NOTHING", (pid, slug))
                p.execute("""
                    INSERT INTO partners.partner_translations (id, partner_id, locale, name, description)
                    VALUES (%s, %s, 'ru', %s, %s)
                    ON CONFLICT (partner_id, locale) DO UPDATE SET name = EXCLUDED.name, description = EXCLUDED.description
                    WHERE (partners.partner_translations.name, partners.partner_translations.description)
                          IS DISTINCT FROM (EXCLUDED.name, EXCLUDED.description)
                """, (str(uuid.uuid5(TRANSLATION_NS, pid + ":ru")), pid, name, (s["description"] or None)))
                g.execute("""
                    INSERT INTO geo.partner_locations (partner_id, city_id, latitude, longitude, is_active, updated_at)
                    VALUES (%s, %s, %s, %s, %s, now())
                    ON CONFLICT (partner_id) DO UPDATE SET city_id = EXCLUDED.city_id, latitude = EXCLUDED.latitude,
                        longitude = EXCLUDED.longitude, is_active = EXCLUDED.is_active, updated_at = now()
                    WHERE (geo.partner_locations.latitude, geo.partner_locations.longitude, geo.partner_locations.is_active)
                          IS DISTINCT FROM (EXCLUDED.latitude, EXCLUDED.longitude, EXCLUDED.is_active)
                """, (pid, CITY_ID, lat, lng, active))

            # stores deleted in legacy -> deactivate (never delete: orders/reviews reference them)
            live = [partner_id(s["id"]) for s in stores]
            p.execute("""UPDATE partners.partners SET status = 'SUSPENDED', is_active = false, updated_at = now()
                          WHERE id::text LIKE %s AND NOT (id::text = ANY(%s)) AND is_active""",
                      (PARTNER_PREFIX + "%", live))
            g.execute("""UPDATE geo.partner_locations SET is_active = false, updated_at = now()
                          WHERE partner_id::text LIKE %s AND NOT (partner_id::text = ANY(%s)) AND is_active""",
                      (PARTNER_PREFIX + "%", live))
        finish(pc)
        finish(gc)
    finally:
        pc.close()
        gc.close()
    return store_state


# ───────────────────────────── boxes ─────────────────────────────

def pickup_window(p, now):
    """Product pickup window if the venue set one, else today's store hours (rolled to tomorrow after close)."""
    if p["pickup_start_at"] and p["pickup_end_at"]:
        start = p["pickup_start_at"].replace(tzinfo=ALMATY)
        end = p["pickup_end_at"].replace(tzinfo=ALMATY)
        return start, end
    oh, om = parse_hhmm(p["opening_hours"], (8, 0))
    ch, cm = parse_hhmm(p["closing_hours"], (23, 0))
    today = now.date()
    start = datetime(today.year, today.month, today.day, oh, om, tzinfo=ALMATY)
    end = datetime(today.year, today.month, today.day, ch, cm, tzinfo=ALMATY)
    if end <= start:
        end += timedelta(days=1)
    if end <= now:
        start += timedelta(days=1)
        end += timedelta(days=1)
    if p["sales_end_at"]:
        end = min(end, p["sales_end_at"].replace(tzinfo=ALMATY))
    return start, end


def is_live(p, store_ok, now):
    """Mirrors legacy ProductAvailability.isAvailable, except that a sold-out box stays visible (SOLD_OUT)."""
    if not (p["active"] and p["status"] in ("AVAILABLE", "OUT_OF_STOCK") and store_ok):
        return False
    naive_now = now.replace(tzinfo=None)
    if p["expiry_date"] and not p["expiry_date"].date() > naive_now.date():
        return False
    if p["sales_end_at"] and not p["sales_end_at"] > naive_now:
        return False
    if p["pickup_end_at"] and not p["pickup_end_at"] > naive_now:
        return False
    return True


def sync_boxes(lc, store_state, linked_products=frozenset()):
    now = datetime.now(ALMATY)
    with lc.cursor(cursor_factory=RealDictCursor) as cur:
        # Картинки собираются одним проходом и присоединяются хэшем: коррелированный подзапрос
        # на каждый товар перебирал product_images целиком (индекса по product_id нет) и упирался
        # в statement_timeout.
        cur.execute("""
            WITH live AS (
                SELECT p.id, p.name, p.description, p.price, p.original_price, p.available_quantity,
                       p.total_quantity, p.active, p.status, p.store_id, p.expiry_date, p.sales_end_at,
                       p.pickup_start_at, p.pickup_end_at, p.created_at, p.updated_at,
                       s.name AS store_name, s.opening_hours, s.closing_hours, s.latitude, s.longitude,
                       s.logo_url AS store_logo
                  FROM products p JOIN stores s ON s.id = p.store_id
                 WHERE p.active AND p.status IN ('AVAILABLE', 'OUT_OF_STOCK')),
            raw AS (
                -- Обложка из галереи первой, затем фото «внутри», затем старые product_images.
                -- Только http(s): встречаются data:base64, их приложение не покажет.
                SELECT g.product_id, g.image_url AS u, CASE g.image_type WHEN 'COVER' THEN 0 ELSE 1 END AS k,
                       COALESCE(g.display_order, 0) AS o
                  FROM product_gallery_images g JOIN live l ON l.id = g.product_id
                UNION ALL
                SELECT pi.product_id, pi.image_url, 2, 0
                  FROM product_images pi JOIN live l ON l.id = pi.product_id),
            imgs AS (
                SELECT product_id, array_agg(u ORDER BY k, o) AS images
                  FROM (SELECT product_id, u, min(k) AS k, min(o) AS o FROM raw
                         WHERE left(u, 8) ~* '^https?://' GROUP BY product_id, u) d
                 GROUP BY product_id)
            SELECT l.*, COALESCE(i.images, ARRAY[]::text[]) AS images
              FROM live l LEFT JOIN imgs i ON i.product_id = l.id""")
        # Товар, который сам является выгруженным боксом новой платформы, обратно не импортируем:
        # иначе в приложении появился бы его двойник.
        products = [p for p in cur.fetchall()
                    if int(p["store_id"]) not in EXCLUDE_STORES and int(p["id"]) not in linked_products]

    live_ids, upserts, appeared = [], 0, []
    bc = new_conn("foodsave_boxes")
    try:
        with bc.cursor() as b:
            b.execute("SELECT id::text, hidden, status FROM boxes.boxes WHERE id::text LIKE %s", (BOX_PREFIX + "%",))
            shown_before = {r[0] for r in b.fetchall() if not r[1] and r[2] == "AVAILABLE"}
            for p in products:
                if not is_live(p, store_state.get(p["store_id"], False), now):
                    continue
                qty = max(0, p["available_quantity"] or 0)
                sold_out = p["status"] != "AVAILABLE" or qty == 0
                # a box sold out on an earlier day is just clutter in the app
                if sold_out and p["updated_at"].date() < now.date():
                    continue
                bid = box_id(p["id"])
                live_ids.append(bid)
                price = float(p["price"] or 0)
                orig = float(p["original_price"]) if p["original_price"] else 0.0
                if orig < price or orig <= 0:
                    orig = price  # no fake "-50%": show no discount when the venue gave none
                disc = round((1.0 - price / orig) * 100, 2) if orig > 0 else 0.0
                start, end = pickup_window(p, now)
                images = [u for u in (p["images"] or []) if url_ok(u)][:MAX_IMAGES]
                # Товар выложен без фото (или файл потерян) — показываем логотип заведения.
                if not images and url_ok(p.get("store_logo")):
                    images = [p["store_logo"]]
                lat = float(p["latitude"]) if p["latitude"] is not None else 51.1605
                lng = float(p["longitude"]) if p["longitude"] is not None else 71.4704
                if int(p["store_id"]) in COORD_OVERRIDES:
                    lat, lng = COORD_OVERRIDES[int(p["store_id"])]
                b.execute("""
                    INSERT INTO boxes.boxes (id, partner_id, title, description, price, original_price,
                        quantity_available, quantity_total, pickup_window_start, pickup_window_end,
                        pickup_from, pickup_to, pricing_mode, discount_percent, image_url, image_urls,
                        status, hidden, dietary_tags, food_categories, partner_name, geo_point,
                        created_at, updated_at)
                    VALUES (%s, %s, %s, %s, %s, %s, %s, %s, %s, %s, %s::time, %s::time, 'MANUAL', %s, %s,
                            %s::jsonb, %s, false, '{}', '{}', %s,
                            ST_SetSRID(ST_MakePoint(%s, %s), 4326)::geography, COALESCE(%s, now()), now())
                    ON CONFLICT (id) DO UPDATE SET
                        partner_id = EXCLUDED.partner_id, title = EXCLUDED.title, description = EXCLUDED.description,
                        price = EXCLUDED.price, original_price = EXCLUDED.original_price,
                        quantity_available = EXCLUDED.quantity_available, quantity_total = EXCLUDED.quantity_total,
                        pickup_window_start = EXCLUDED.pickup_window_start, pickup_window_end = EXCLUDED.pickup_window_end,
                        pickup_from = EXCLUDED.pickup_from, pickup_to = EXCLUDED.pickup_to,
                        discount_percent = EXCLUDED.discount_percent,
                        image_url = COALESCE(EXCLUDED.image_url, boxes.boxes.image_url),
                        image_urls = CASE WHEN EXCLUDED.image_url IS NOT NULL THEN EXCLUDED.image_urls ELSE boxes.boxes.image_urls END,
                        status = EXCLUDED.status, hidden = false, partner_name = EXCLUDED.partner_name,
                        geo_point = EXCLUDED.geo_point, updated_at = now()
                    WHERE (boxes.boxes.title, boxes.boxes.description, boxes.boxes.price, boxes.boxes.original_price,
                           boxes.boxes.quantity_available, boxes.boxes.quantity_total, boxes.boxes.pickup_window_start,
                           boxes.boxes.pickup_window_end, boxes.boxes.status, boxes.boxes.hidden,
                           boxes.boxes.image_urls, boxes.boxes.partner_name, boxes.boxes.partner_id)
                      IS DISTINCT FROM
                          (EXCLUDED.title, EXCLUDED.description, EXCLUDED.price, EXCLUDED.original_price,
                           EXCLUDED.quantity_available, EXCLUDED.quantity_total, EXCLUDED.pickup_window_start,
                           EXCLUDED.pickup_window_end, EXCLUDED.status, false,
                           CASE WHEN EXCLUDED.image_url IS NOT NULL THEN EXCLUDED.image_urls ELSE boxes.boxes.image_urls END,
                           EXCLUDED.partner_name, EXCLUDED.partner_id)
                """, (bid, partner_id(p["store_id"]), (p["name"] or f"Box {p['id']}").strip(),
                      (p["description"] or "").strip(), price, orig, qty, max(1, p["total_quantity"] or qty),
                      start, end, start.strftime("%H:%M"), end.strftime("%H:%M"), disc,
                      images[0] if images else None, json.dumps(images),
                      "SOLD_OUT" if sold_out else "AVAILABLE", (p["store_name"] or "").strip(),
                      lng, lat, p["created_at"]))
                upserts += b.rowcount
                if not sold_out and bid not in shown_before:
                    appeared.append(dict(boxId=bid, partnerId=partner_id(p["store_id"]), price=price, quantity=qty,
                                         pickupWindowStart=iso_utc(start), pickupWindowEnd=iso_utc(end),
                                         createdAt=iso_utc(datetime.now(ALMATY)),
                                         title=(p["name"] or "").strip(), partnerName=(p["store_name"] or "").strip()))

            # everything legacy no longer sells: hide (also fixes boxes stuck in SOLD_OUT forever)
            b.execute("""UPDATE boxes.boxes SET status = 'UNAVAILABLE', hidden = true, quantity_available = 0,
                                updated_at = now()
                          WHERE id::text LIKE %s AND NOT (id::text = ANY(%s))
                            AND (hidden = false OR status <> 'UNAVAILABLE')""",
                      (BOX_PREFIX + "%", live_ids))
            hidden = b.rowcount
        finish(bc)
    finally:
        bc.close()
    if not DRY_RUN:
        publish_box_created(appeared[:MAX_BOX_EVENTS])
    return len(live_ids), upserts, hidden


def push_mirrored_edits(lc):
    """Mirrored boxes (products of the old backend shown in the new platform) edited by the venue in the
    new app. The old DB is their source of truth, so without this the next cycle reverts the edit: the venue
    puts a box back on sale and it "falls out" seconds later. The edit is written to the product instead.

    Only user changes newer than the product's own updated_at are applied, and the product's updated_at is
    then moved just past them, so each edit is pushed once and a later change in the old backend still wins.
    Returns the number of products updated."""
    bc = new_conn("foodsave_boxes")
    try:
        with bc.cursor(cursor_factory=RealDictCursor) as b:
            b.execute("""
                SELECT h.box_id::text AS id, h.field, h.new_value, h.changed_at,
                       x.price, x.original_price, x.pickup_window_start, x.pickup_window_end
                  FROM boxes.box_change_history h JOIN boxes.boxes x ON x.id = h.box_id
                 WHERE h.changed_by IS NOT NULL AND h.changed_at > now() - interval '2 hours'
                   AND h.box_id::text LIKE %s
                 ORDER BY h.changed_at""", (BOX_PREFIX + "%",))
            rows = b.fetchall()
        bc.rollback()
    finally:
        bc.close()
    by_box = {}
    for r in rows:
        by_box.setdefault(r["id"], []).append(r)
    if not by_box:
        return 0

    now = datetime.now(ALMATY)
    naive_now = now.replace(tzinfo=None)
    done = 0
    product_ids = {int(bid[len(BOX_PREFIX):]): bid for bid in by_box}
    with lc.cursor(cursor_factory=RealDictCursor) as cur:
        cur.execute("""SELECT id, store_id, updated_at, expiry_date, reserved_quantity, sold_quantity,
                              available_quantity, deleted_at
                         FROM products WHERE id = ANY(%s)""", (list(product_ids),))
        products = {int(r["id"]): r for r in cur.fetchall()}
    lc.rollback()
    for pid, bid in product_ids.items():
        p = products.get(pid)
        if p is None or p["deleted_at"] is not None or int(p["store_id"]) in EXCLUDE_STORES:
            continue
        fresh = [r for r in by_box[bid] if _naive(r["changed_at"]) > p["updated_at"]]
        if not fresh:
            continue
        box = fresh[-1]
        stamp = _naive(box["changed_at"]) + timedelta(microseconds=1)
        last_status = next((r["new_value"] for r in reversed(fresh) if r["field"] == "STATUS"), None)
        last_qty = next((r["new_value"] for r in reversed(fresh) if r["field"] == "QUANTITY"), None)
        price_changed = any(r["field"] == "PRICE" for r in fresh)
        with lc.cursor() as cur:
            if fresh[-1]["field"] == "STATUS" and last_status in ("UNAVAILABLE", "ARCHIVED"):
                # the venue took the box off sale: stop sales in the old backend too, keep stock and status
                cur.execute("UPDATE products SET sales_end_at = %s, updated_at = %s WHERE id = %s",
                            (naive_now, stamp, pid))
                log.info("mirrored box %s: taken off sale by the venue -> product %s sales ended", bid, pid)
            else:
                try:
                    qty = max(0, int(float(last_qty))) if last_qty is not None else None
                except ValueError:
                    qty = None
                if qty is None:
                    qty = 0 if last_status == "SOLD_OUT" else max(0, int(p["available_quantity"] or 0))
                if qty == 0 and last_status == "AVAILABLE":
                    qty = 1  # "back on sale" with no stock set: one piece, the venue adjusts it in the app
                end = box["pickup_window_end"]
                if end is not None and end > now:
                    start_at, end_at = _naive(box["pickup_window_start"]), _naive(end)
                    last_day = end_at
                else:
                    start_at = end_at = None  # sync_boxes then uses today's store hours
                    last_day = naive_now
                expiry = datetime(last_day.year, last_day.month, last_day.day, 18, 59, 59, 999000) + timedelta(days=1)
                total = qty + int(p["reserved_quantity"] or 0) + int(p["sold_quantity"] or 0)
                cur.execute("""
                    UPDATE products SET active = true, status = %s, available_quantity = %s, stock_quantity = %s,
                           total_quantity = %s, pickup_start_at = %s, pickup_end_at = %s, sales_end_at = NULL,
                           expiry_date = GREATEST(COALESCE(expiry_date, %s), %s), updated_at = %s
                     WHERE id = %s""",
                            ("AVAILABLE" if qty > 0 else "OUT_OF_STOCK", qty, qty, total, start_at, end_at,
                             expiry, expiry, stamp, pid))
                if price_changed and box["price"] is not None:
                    price = float(box["price"])
                    orig = max(float(box["original_price"] or 0), price)
                    cur.execute("""UPDATE products SET price = %s, original_price = %s, discount_percentage = %s
                                    WHERE id = %s""",
                                (price, orig, round((1.0 - price / orig) * 100, 2) if orig > 0 else 0.0, pid))
                log.info("mirrored box %s: venue edit -> product %s qty=%d%s", bid, pid, qty,
                         " price" if price_changed else "")
        finish(lc)
        done += 1
    return done


def iso_utc(dt):
    return dt.astimezone(ZoneInfo("UTC")).strftime("%Y-%m-%dT%H:%M:%SZ")


def publish_box_created(boxes):
    """То же событие, что шлёт box-service при выкладке, — через HTTP API RabbitMQ."""
    if not boxes or not RABBIT_USER:
        return
    url = RABBIT_API.rstrip("/") + "/api/exchanges/%2F/box.events/publish"
    auth = "Basic " + __import__("base64").b64encode(f"{RABBIT_USER}:{RABBIT_PASSWORD}".encode()).decode()
    sent = 0
    for ev in boxes:
        envelope = {"eventId": str(uuid.uuid4()), "eventType": "BOX_CREATED", "version": "1.0",
                    "occurredAt": iso_utc(datetime.now(ALMATY)), "payload": ev}
        body = json.dumps({"properties": {"content_type": "application/json", "delivery_mode": 2},
                           "routing_key": "box.created", "payload": json.dumps(envelope),
                           "payload_encoding": "string"}).encode()
        req = urllib.request.Request(url, data=body, method="POST",
                                     headers={"Content-Type": "application/json", "Authorization": auth})
        try:
            with urllib.request.urlopen(req, timeout=5) as r:
                if json.load(r).get("routed"):
                    sent += 1
        except Exception as e:  # пуш — дополнение, синхронизацию не роняем
            log.warning("box.created for %s not published: %s", ev["boxId"], type(e).__name__)
    log.info("box.created published: %d of %d", sent, len(boxes))


# ─────────────── boxes created on the new platform -> legacy products ───────────────

def store_of_partner(pid):
    """Store in the old backend for a partner of the new platform, or None."""
    pid = str(pid)
    if pid.startswith(PARTNER_PREFIX):
        return int(pid[len(PARTNER_PREFIX):])
    return PARTNER_STORE_MAP.get(pid)


def _naive(dt):
    """timestamptz -> wall clock of Almaty without zone, the way the old DB stores time."""
    return dt.astimezone(ALMATY).replace(tzinfo=None)


def _box_hash(b):
    """Fingerprint of what the venue controls; a change means "push to the old DB"."""
    import hashlib
    parts = [b["title"] or "", b["description"] or "", str(b["price"]), str(b["original_price"]),
             _naive(b["pickup_window_start"]).isoformat(), _naive(b["pickup_window_end"]).isoformat(),
             "hidden" if b["hidden"] or b["status"] in ("UNAVAILABLE", "ARCHIVED") else "shown"]
    return hashlib.sha256("\x1f".join(parts).encode()).hexdigest()


def _product_values(b):
    price = float(b["price"] or 0)
    orig = float(b["original_price"] or 0)
    if orig < price:
        orig = price
    start, end = _naive(b["pickup_window_start"]), _naive(b["pickup_window_end"])
    # expiry_date in the old backend is "valid through the day before": day after pickup, 18:59:59.999
    expiry = datetime(end.year, end.month, end.day, 18, 59, 59, 999000) + timedelta(days=1)
    shown = not (b["hidden"] or b["status"] in ("UNAVAILABLE", "ARCHIVED"))
    return dict(name=(b["title"] or "Бокс").strip()[:255], description=(b["description"] or "").strip(),
                price=price, original_price=orig,
                discount=round((1.0 - price / orig) * 100, 2) if orig > 0 else 0.0,
                start=start, end=end, expiry=expiry, shown=shown)


def linked_product_ids():
    """Products of the old DB that are pushed new-platform boxes (never imported back)."""
    oc = new_conn("foodsave_orders")
    try:
        with oc.cursor() as o:
            o.execute("SELECT product_id FROM orders.legacy_box_links")
            return {int(r[0]) for r in o.fetchall()}
    finally:
        oc.close()


def sync_native_boxes(lc):
    """New-platform boxes of venues that also live in the old backend: create the product there,
    then keep the pair in step. Returns (pushed, updated, pulled, linked product ids)."""
    oc = new_conn("foodsave_orders")
    bc = new_conn("foodsave_boxes")
    pushed = updated = pulled = 0
    try:
        with oc.cursor() as o:
            o.execute("SELECT box_id::text, product_id, pushed_hash FROM orders.legacy_box_links")
            links = {r[0]: (int(r[1]), r[2]) for r in o.fetchall()}
        oc.rollback()

        with bc.cursor(cursor_factory=RealDictCursor) as b:
            b.execute("""
                SELECT id::text AS id, partner_id::text AS partner_id, title, description, price, original_price,
                       quantity_available, quantity_total, pickup_window_start, pickup_window_end,
                       status, hidden, image_urls, image_url
                  FROM boxes.boxes
                 WHERE id::text NOT LIKE %s
                   AND (partner_id::text LIKE %s OR partner_id::text = ANY(%s))
                   AND (id::text = ANY(%s)
                        OR (NOT hidden AND status = 'AVAILABLE' AND quantity_available > 0
                            AND pickup_window_end > now()))
                 ORDER BY created_at""",
                      (BOX_PREFIX + "%", PARTNER_PREFIX + "%", list(PARTNER_STORE_MAP), list(links)))
            boxes = b.fetchall()
        bc.rollback()

        # 1. new boxes -> products
        for box in boxes:
            if box["id"] in links or pushed >= MAX_PUSH_PER_CYCLE:
                continue
            store_id = store_of_partner(box["partner_id"])
            if store_id is None:
                continue
            v = _product_values(box)
            qty = max(0, int(box["quantity_available"] or 0))
            images = [u for u in (box["image_urls"] or ([box["image_url"]] if box["image_url"] else []))
                      if isinstance(u, str) and u.lower().startswith("http")][:MAX_IMAGES]
            with lc.cursor() as cur:
                cur.execute("SELECT active AND status = 'ACTIVE' FROM stores WHERE id = %s", (store_id,))
                row = cur.fetchone()
                if not row or not row[0]:
                    lc.rollback()
                    continue  # the store is off in the old backend: nothing to sell there
                # category: the one this store uses most; the mini-app needs some category
                cur.execute("""SELECT category_id FROM products WHERE store_id = %s
                                GROUP BY category_id ORDER BY count(*) DESC LIMIT 1""", (store_id,))
                row = cur.fetchone()
                if not row:
                    cur.execute("SELECT id FROM categories WHERE active ORDER BY id LIMIT 1")
                    row = cur.fetchone()
                category_id = row[0]
                cur.execute("""
                    INSERT INTO products (created_at, updated_at, active, description, discount_percentage,
                        expiry_date, name, original_price, price, status, stock_quantity, category_id, store_id,
                        sort_order, pickup_start_at, pickup_end_at, total_quantity, available_quantity,
                        reserved_quantity, sold_quantity)
                    VALUES (LOCALTIMESTAMP, LOCALTIMESTAMP, true, %s, %s, %s, %s, %s, %s, 'AVAILABLE', %s, %s, %s,
                            0, %s, %s, %s, %s, 0, 0)
                    RETURNING id""",
                            (v["description"], v["discount"], v["expiry"], v["name"], v["original_price"], v["price"],
                             qty, category_id, store_id, v["start"], v["end"],
                             max(qty, int(box["quantity_total"] or qty)), qty))
                product_id = cur.fetchone()[0]
                for i, url in enumerate(images):
                    cur.execute("INSERT INTO product_images (product_id, image_url) VALUES (%s, %s)", (product_id, url))
                    cur.execute("""INSERT INTO product_gallery_images (product_id, image_type, image_url, display_order)
                                   VALUES (%s, %s, %s, %s)""", (product_id, "COVER" if i == 0 else "INSIDE", url, i))
            if DRY_RUN:
                lc.rollback()
                log.info("dry-run: box %s '%s' -> store %s (qty %d, %.0f ₸, %s–%s, %d photos)", box["id"], v["name"],
                         store_id, qty, v["price"], v["start"], v["end"], len(images))
                pushed += 1
                continue
            lc.commit()
            try:
                with oc.cursor() as o:
                    o.execute("""INSERT INTO orders.legacy_box_links (box_id, product_id, pushed_hash)
                                 VALUES (%s, %s, %s)""", (box["id"], product_id, _box_hash(box)))
                oc.commit()
            except Exception:
                oc.rollback()
                # the link was not saved: take the product back, or the next cycle would create a second one
                with lc.cursor() as cur:
                    cur.execute("UPDATE products SET active = false, status = 'UNAVAILABLE', deleted_at = LOCALTIMESTAMP "
                                "WHERE id = %s", (product_id,))
                lc.commit()
                raise
            links[box["id"]] = (product_id, _box_hash(box))
            pushed += 1
            log.info("box %s '%s' -> legacy product %s (store %s)", box["id"], v["name"], product_id, store_id)

        # 2. linked pairs: venue's edits go to the old DB, stock comes back from it
        linked = [box for box in boxes if box["id"] in links]
        if linked:
            by_product = {links[box["id"]][0]: box for box in linked}
            with lc.cursor(cursor_factory=RealDictCursor) as cur:
                cur.execute("""SELECT id, active, status, available_quantity, total_quantity, updated_at,
                                      reserved_quantity, sold_quantity
                                 FROM products WHERE id = ANY(%s)""", (list(by_product),))
                legacy = {int(r["id"]): r for r in cur.fetchall()}
            lc.rollback()
            # The venue's own stock edits (put the box back on sale, changed the quantity). Stock otherwise
            # comes from the old DB, so without this the pull below reverts the edit within seconds: the box
            # the venue has just restocked "falls" into sold out with no order behind it.
            with bc.cursor() as b:
                b.execute("""SELECT box_id::text, max(changed_at) FROM boxes.box_change_history
                              WHERE changed_by IS NOT NULL AND field IN ('QUANTITY', 'STATUS')
                                AND changed_at > now() - interval '2 hours' AND box_id::text = ANY(%s)
                              GROUP BY box_id""", ([box["id"] for box in linked],))
                venue_edit = {r[0]: r[1] for r in b.fetchall()}
            bc.rollback()
            for product_id, box in by_product.items():
                p = legacy.get(product_id)
                edited_at = venue_edit.get(box["id"])
                if (p is not None and edited_at is not None and box["status"] in ("AVAILABLE", "SOLD_OUT")
                        and _naive(edited_at) > p["updated_at"]):
                    # Applied once: updated_at moves just past the edit, a later sale in the old backend wins.
                    qty = max(0, int(box["quantity_available"] or 0))
                    total = qty + int(p["reserved_quantity"] or 0) + int(p["sold_quantity"] or 0)
                    with lc.cursor() as cur:
                        cur.execute("""
                            UPDATE products SET active = true, status = %s, available_quantity = %s,
                                   stock_quantity = %s, total_quantity = %s, sales_end_at = NULL, updated_at = %s
                             WHERE id = %s""",
                                    ("AVAILABLE" if qty > 0 else "OUT_OF_STOCK", qty, qty, total,
                                     _naive(edited_at) + timedelta(microseconds=1), product_id))
                    finish(lc)
                    p = dict(p, active=True, status="AVAILABLE" if qty > 0 else "OUT_OF_STOCK",
                             available_quantity=qty)
                    legacy[product_id] = p
                    updated += 1
                    log.info("box %s: venue stock edit -> legacy product %s qty=%d", box["id"], product_id, qty)
                h = _box_hash(box)
                if h != links[box["id"]][1]:
                    v = _product_values(box)
                    with lc.cursor() as cur:
                        cur.execute("""
                            UPDATE products SET name = %s, description = %s, price = %s, original_price = %s,
                                   discount_percentage = %s, pickup_start_at = %s, pickup_end_at = %s,
                                   expiry_date = %s, active = %s, updated_at = LOCALTIMESTAMP
                             WHERE id = %s""",
                                    (v["name"], v["description"], v["price"], v["original_price"], v["discount"],
                                     v["start"], v["end"], v["expiry"], v["shown"], product_id))
                    finish(lc)
                    with oc.cursor() as o:
                        o.execute("UPDATE orders.legacy_box_links SET pushed_hash = %s, updated_at = now() "
                                  "WHERE box_id = %s", (h, box["id"]))
                    finish(oc)
                    updated += 1
                p = legacy.get(product_id)
                if p is None:
                    continue
                qty = max(0, int(p["available_quantity"] or 0)) if p["active"] else 0
                status = "AVAILABLE" if p["active"] and p["status"] == "AVAILABLE" and qty > 0 else "SOLD_OUT"
                if box["status"] in ("AVAILABLE", "SOLD_OUT") and (
                        int(box["quantity_available"] or 0) != qty or box["status"] != status):
                    with bc.cursor() as b:
                        b.execute("""UPDATE boxes.boxes SET quantity_available = %s, status = %s, updated_at = now()
                                      WHERE id = %s AND status IN ('AVAILABLE', 'SOLD_OUT')""", (qty, status, box["id"]))
                        pulled += b.rowcount
            finish(bc)
        return pushed, updated, pulled, {v[0] for v in links.values()}
    finally:
        oc.close()
        bc.close()


# ───────────────────── Telegram notification for app orders ─────────────────────

def notify_app_orders(lc):
    if not TELEGRAM_BOT_TOKEN or not TELEGRAM_CHAT_IDS:
        return 0
    with lc.cursor(cursor_factory=RealDictCursor) as cur:
        cur.execute("""
            SELECT o.id, o.order_number, o.total, o.contact_phone, o.delivery_notes, s.name AS store_name,
                   (SELECT string_agg(p.name || ' × ' || i.quantity, ', ')
                      FROM order_items i JOIN products p ON p.id = i.product_id WHERE i.order_id = o.id) AS items
              FROM orders o JOIN stores s ON s.id = o.store_id
             WHERE o.acquisition_source = 'Foodsave APP' AND o.order_notification_sent_at IS NULL
               AND o.status IN ('CONFIRMED', 'PREPARING', 'READY_FOR_PICKUP')
               AND o.created_at > LOCALTIMESTAMP - interval '1 day'
             ORDER BY o.id LIMIT 20""")
        rows = cur.fetchall()
    sent = 0
    for o in rows:
        with lc.cursor() as cur:  # claim once — same flag the legacy app uses
            cur.execute("UPDATE orders SET order_notification_sent_at = LOCALTIMESTAMP "
                        "WHERE id = %s AND order_notification_sent_at IS NULL RETURNING id", (o["id"],))
            claimed = cur.fetchone()
        finish(lc)
        if not claimed or DRY_RUN:
            continue
        # Все значения из заказа экранируем: сообщение уходит с parse_mode=HTML,
        # и название или комментарий с «<» не должны превращаться в разметку.
        e = lambda v: html.escape(str(v if v is not None else ""), quote=False)
        text = (f"<b>🆕 Новый заказ #{e(o['order_number'])}</b>\n📱 <b>Источник: приложение Foodsave APP</b>\n\n"
                f"<b>Заведение:</b> {e(o['store_name'])}\n<b>Состав:</b> {e(o['items'] or '-')}\n"
                f"<b>Итого:</b> {float(o['total'] or 0):,.0f} ₸\n<b>Телефон:</b> {e(o['contact_phone'])}\n"
                f"{e(o['delivery_notes'] or '')}")
        for chat in TELEGRAM_CHAT_IDS:
            try:
                req = urllib.request.Request(
                    f"https://api.telegram.org/bot{TELEGRAM_BOT_TOKEN}/sendMessage",
                    data=json.dumps({"chat_id": chat, "text": text, "parse_mode": "HTML"}).encode(),
                    headers={"Content-Type": "application/json"})
                urllib.request.urlopen(req, timeout=5).close()
            except Exception as e:  # never log the URL: it contains the bot token
                log.warning("telegram notify for order %s to chat %s failed: %s", o["id"], chat, type(e).__name__)
        sent += 1
    return sent


def cycle():
    lc = legacy_conn()
    try:
        lc.set_session(readonly=False, autocommit=False)
        reset_url_checks()
        store_state = sync_stores(lc)
        lc.rollback()  # end the read transaction
        live = upserts = hidden = 0
        pushed = updated = pulled = 0
        linked_products = set()
        if PUSH_NATIVE:
            # Обратное направление не должно ронять основное: упало — пишем в журнал и
            # продолжаем обычную синхронизацию. Связи при этом читаем отдельно, чтобы
            # уже выгруженные боксы не вернулись в приложение двойниками.
            try:
                pushed, updated, pulled, linked_products = sync_native_boxes(lc)
            except Exception as e:
                log.error("native box sync failed: %s", e, exc_info=True)
                linked_products = linked_product_ids()
            lc.rollback()
        edits = 0
        if store_state:
            # Правки заведения в зеркальных боксах — в старую базу, до зеркалирования: иначе оно их откатит.
            try:
                edits = push_mirrored_edits(lc)
            except Exception as e:
                log.error("mirrored edits push failed: %s", e, exc_info=True)
            lc.rollback()
            live, upserts, hidden = sync_boxes(lc, store_state, linked_products)
            lc.rollback()
        notified = notify_app_orders(lc)
        log.info("sync ok: stores=%d live_boxes=%d changed=%d hidden=%d edits=%d notified=%d native(pushed=%d updated=%d pulled=%d)%s",
                 len(store_state), live, upserts, hidden, edits, notified, pushed, updated, pulled,
                 " (dry-run)" if DRY_RUN else "")
    finally:
        lc.close()


def main():
    if "--run-once" in sys.argv or DRY_RUN:
        cycle()
        return
    log.info("legacy sync started, interval %ss", INTERVAL)
    failures = 0
    while not _stop:
        started = time.time()
        try:
            cycle()
            failures = 0
        except Exception as e:
            failures += 1
            log.error("sync cycle failed (%d in a row): %s", failures, e, exc_info=failures <= 3)
        wait = INTERVAL if failures == 0 else min(300, INTERVAL * (2 ** min(failures, 5)))
        while not _stop and time.time() - started < wait:
            time.sleep(1)


if __name__ == "__main__":
    main()
