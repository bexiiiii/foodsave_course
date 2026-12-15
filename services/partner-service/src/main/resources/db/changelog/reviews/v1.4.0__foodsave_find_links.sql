--liquibase formatted sql

--changeset foodsave:review-foodsave-find-links
ALTER TABLE reviews.foodsave_find_videos
    ALTER COLUMN video_file_id DROP NOT NULL;

ALTER TABLE reviews.foodsave_find_videos
    ADD COLUMN external_url VARCHAR(2048);

ALTER TABLE reviews.foodsave_find_videos
    ADD CONSTRAINT ck_foodsave_find_source
    CHECK (video_file_id IS NOT NULL OR external_url IS NOT NULL);
