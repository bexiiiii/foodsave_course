--liquibase formatted sql

--changeset foodsave:partner-invitations
CREATE TABLE partners.partner_invitations (
    id            UUID PRIMARY KEY,
    partner_id    UUID NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    email         VARCHAR(255) NOT NULL,
    role          VARCHAR(32) NOT NULL,         -- MANAGER | STAFF
    token         VARCHAR(64) NOT NULL UNIQUE,
    status        VARCHAR(16) NOT NULL DEFAULT 'PENDING',
                                                -- PENDING | ACCEPTED | EXPIRED | REVOKED
    expires_at    TIMESTAMPTZ NOT NULL,
    created_by    UUID NOT NULL,
    created_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    accepted_at   TIMESTAMPTZ,
    accepted_by   UUID
);
CREATE INDEX ix_partner_invitations_partner ON partners.partner_invitations (partner_id, status);
CREATE INDEX ix_partner_invitations_email   ON partners.partner_invitations (email, status);
