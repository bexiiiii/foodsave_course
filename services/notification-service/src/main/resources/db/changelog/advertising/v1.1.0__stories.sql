--liquibase formatted sql

--changeset foodsave:promo-stories
-- Промо-сторис (формат Instagram Stories) для главного экрана приложения.
-- Создаются ADMIN (платформенные промо) или партнёром (свои акции, после модерации).
CREATE TABLE advertising.stories (
    id              UUID PRIMARY KEY,
    partner_id      UUID,                         -- NULL = платформенная сторис (от FoodSave)
    title           VARCHAR(255) NOT NULL,
    subtitle        VARCHAR(500),
    media_url       VARCHAR(1024) NOT NULL,       -- картинка/видео из file-service
    media_type      VARCHAR(16) NOT NULL DEFAULT 'IMAGE',  -- IMAGE | VIDEO
    cta_text        VARCHAR(64),                  -- "Открыть боксы"
    deep_link       VARCHAR(500),                 -- foodsave://box/{id} | partner/{id} | category/{slug}
    locale          VARCHAR(5),                   -- NULL = все
    city_id         UUID,                         -- NULL = все города
    sort_order      INTEGER NOT NULL DEFAULT 100,
    status          VARCHAR(16) NOT NULL DEFAULT 'DRAFT',
                                                  -- DRAFT | PENDING_MODERATION | ACTIVE | PAUSED | ENDED | REJECTED
    moderation_note TEXT,
    view_count      BIGINT NOT NULL DEFAULT 0,
    click_count     BIGINT NOT NULL DEFAULT 0,
    starts_at       TIMESTAMPTZ NOT NULL,
    ends_at         TIMESTAMPTZ NOT NULL,
    created_by      UUID NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT chk_story_range CHECK (ends_at > starts_at)
);
CREATE INDEX ix_stories_active ON advertising.stories (status, starts_at, ends_at)
    WHERE status = 'ACTIVE';
CREATE INDEX ix_stories_partner ON advertising.stories (partner_id, status);
CREATE INDEX ix_stories_feed ON advertising.stories (locale, city_id, sort_order)
    WHERE status = 'ACTIVE';

CREATE TABLE advertising.story_views (
    id          UUID PRIMARY KEY,
    story_id    UUID NOT NULL REFERENCES advertising.stories(id) ON DELETE CASCADE,
    user_id     UUID,
    event_type  VARCHAR(16) NOT NULL,             -- VIEW | CLICK
    created_at  TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_story_views_story ON advertising.story_views (story_id, created_at DESC);
