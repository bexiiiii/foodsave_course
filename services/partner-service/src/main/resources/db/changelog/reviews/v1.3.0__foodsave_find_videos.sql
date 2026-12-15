--liquibase formatted sql

--changeset foodsave:review-foodsave-find-videos
CREATE TABLE reviews.foodsave_find_videos (
    id UUID PRIMARY KEY,
    order_id UUID NOT NULL UNIQUE,
    customer_id UUID NOT NULL,
    partner_id UUID NOT NULL,
    video_file_id UUID NOT NULL UNIQUE,
    caption VARCHAR(500),
    status VARCHAR(16) NOT NULL DEFAULT 'PENDING',
    moderation_note TEXT,
    moderated_by UUID,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at TIMESTAMPTZ
);
CREATE INDEX ix_find_videos_status_published ON reviews.foodsave_find_videos(status, published_at DESC);
CREATE INDEX ix_find_videos_customer ON reviews.foodsave_find_videos(customer_id, created_at DESC);

--changeset foodsave:review-foodsave-find-video-votes
CREATE TABLE reviews.foodsave_find_video_votes (
    id UUID PRIMARY KEY,
    video_id UUID NOT NULL REFERENCES reviews.foodsave_find_videos(id) ON DELETE CASCADE,
    customer_id UUID NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    CONSTRAINT uq_find_video_vote UNIQUE(video_id, customer_id)
);
CREATE INDEX ix_find_video_votes_video ON reviews.foodsave_find_video_votes(video_id);
