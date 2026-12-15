--liquibase formatted sql

--changeset foodsave:user-init-schema
CREATE SCHEMA IF NOT EXISTS users;
SET search_path TO users;

CREATE SEQUENCE IF NOT EXISTS users.foodsave_id_seq START 1 INCREMENT 1;

CREATE TABLE users.users (
    id              UUID PRIMARY KEY,
    keycloak_id     UUID NOT NULL UNIQUE,
    foodsave_id     VARCHAR(20) NOT NULL UNIQUE,
    phone           VARCHAR(32),
    email           VARCHAR(255),
    first_name      VARCHAR(100),
    last_name       VARCHAR(100),
    avatar_url      VARCHAR(500),
    locale          VARCHAR(5) NOT NULL DEFAULT 'ru',
    is_active       BOOLEAN NOT NULL DEFAULT TRUE,
    deleted_at      TIMESTAMPTZ,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT NOW(),
    updated_at      TIMESTAMPTZ NOT NULL DEFAULT NOW()
);

CREATE INDEX idx_users_phone ON users.users(phone);
CREATE INDEX idx_users_email ON users.users(email);

--rollback DROP TABLE users.users; DROP SEQUENCE users.foodsave_id_seq; DROP SCHEMA users CASCADE;
