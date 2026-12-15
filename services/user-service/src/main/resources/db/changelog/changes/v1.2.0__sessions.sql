--liquibase formatted sql

--changeset foodsave:user-sessions
CREATE TABLE users.user_sessions (
    id                   UUID PRIMARY KEY,
    user_id              UUID NOT NULL,
    keycloak_session_id  VARCHAR(64),
    device_name          VARCHAR(255),
    device_os            VARCHAR(64),
    app_version          VARCHAR(32),
    app_context          VARCHAR(16) NOT NULL,
    ip_address           VARCHAR(45),
    user_agent           TEXT,
    last_seen_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    created_at           TIMESTAMPTZ NOT NULL DEFAULT now(),
    revoked_at           TIMESTAMPTZ,
    revoke_reason        VARCHAR(64)
);
CREATE INDEX ix_user_sessions_active ON users.user_sessions (user_id) WHERE revoked_at IS NULL;
CREATE INDEX ix_user_sessions_lastseen ON users.user_sessions (user_id, last_seen_at DESC);
