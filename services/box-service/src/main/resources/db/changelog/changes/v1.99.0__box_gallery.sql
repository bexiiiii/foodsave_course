--liquibase formatted sql

--changeset foodsave:box-gallery
ALTER TABLE boxes.boxes ADD COLUMN image_urls JSONB NOT NULL DEFAULT '[]'::jsonb;
UPDATE boxes.boxes SET image_urls = jsonb_build_array(image_url) WHERE image_url IS NOT NULL;
