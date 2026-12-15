--liquibase formatted sql

--changeset foodsave:box-postgis-extension dbms:postgresql
CREATE EXTENSION IF NOT EXISTS postgis;

--changeset foodsave:box-search-fields
-- §15.9: полнотекст + фильтры. tsvector — STORED generated, перестроится при
-- UPDATE title/description/partner_name. dietary_tags — массив slug'ов
-- (vegetarian, halal, nut_free, ...). geo_point — денорм-копия координат партнёра
-- (синк через partner.updated event; пока nullable — search и без geo работает).
ALTER TABLE boxes.boxes
    ADD COLUMN IF NOT EXISTS original_price NUMERIC(12,2),
    ADD COLUMN IF NOT EXISTS dietary_tags   TEXT[] NOT NULL DEFAULT '{}',
    ADD COLUMN IF NOT EXISTS partner_name   VARCHAR(255),
    ADD COLUMN IF NOT EXISTS geo_point      GEOGRAPHY(POINT, 4326),
    ADD COLUMN IF NOT EXISTS search_tsv     tsvector
        GENERATED ALWAYS AS (
            setweight(to_tsvector('simple', coalesce(title, '')), 'A') ||
            setweight(to_tsvector('simple', coalesce(partner_name, '')), 'B') ||
            setweight(to_tsvector('simple', coalesce(description, '')), 'C')
        ) STORED;

CREATE INDEX IF NOT EXISTS ix_boxes_search_tsv ON boxes.boxes USING GIN(search_tsv);
CREATE INDEX IF NOT EXISTS ix_boxes_geo        ON boxes.boxes USING GIST(geo_point);
CREATE INDEX IF NOT EXISTS ix_boxes_dietary    ON boxes.boxes USING GIN(dietary_tags);

-- Курсорная пагинация: cover-index на горячий путь (recent feed).
-- Partial index: только видимые AVAILABLE боксы → минимум I/O.
CREATE INDEX IF NOT EXISTS ix_boxes_cursor_recent
    ON boxes.boxes (created_at DESC, id DESC)
    WHERE hidden = FALSE AND status = 'AVAILABLE';

CREATE INDEX IF NOT EXISTS ix_boxes_cursor_price
    ON boxes.boxes (price ASC, id ASC)
    WHERE hidden = FALSE AND status = 'AVAILABLE';

CREATE INDEX IF NOT EXISTS ix_boxes_cursor_discount
    ON boxes.boxes (discount_percent DESC NULLS LAST, id ASC)
    WHERE hidden = FALSE AND status = 'AVAILABLE';
