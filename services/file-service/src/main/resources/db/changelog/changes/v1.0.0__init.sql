--liquibase formatted sql

--changeset foodsave:file-init-schema
CREATE SCHEMA IF NOT EXISTS files;
SET search_path TO files;

CREATE TABLE files.file_metadata (
    id                 UUID PRIMARY KEY,
    owner_keycloak_id  UUID NOT NULL,
    bucket             VARCHAR(64) NOT NULL,
    object_key         VARCHAR(512) NOT NULL,
    thumbnail_key      VARCHAR(512),
    original_name      VARCHAR(512) NOT NULL,
    content_type       VARCHAR(128) NOT NULL,
    size_bytes         BIGINT NOT NULL,
    width_px           INT,
    height_px          INT,
    created_at         TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    deleted_at         TIMESTAMPTZ,
    UNIQUE(bucket, object_key)
);

CREATE INDEX idx_files_owner ON files.file_metadata(owner_keycloak_id);

--rollback DROP SCHEMA files CASCADE;
