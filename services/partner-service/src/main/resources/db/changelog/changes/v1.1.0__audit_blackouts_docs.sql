--liquibase formatted sql

--changeset foodsave:partner-audit-log
CREATE TABLE partners.audit_log (
    id              UUID PRIMARY KEY,
    actor_user_id   UUID,
    actor_role      VARCHAR(50) NOT NULL,
    action          VARCHAR(100) NOT NULL,
    resource_type   VARCHAR(100),
    resource_id     UUID,
    before_data     JSONB,
    after_data      JSONB,
    ip_address      VARCHAR(45),
    user_agent      TEXT,
    success         BOOLEAN NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE INDEX ix_partner_audit_resource ON partners.audit_log (resource_type, resource_id, created_at DESC);
CREATE INDEX ix_partner_audit_actor    ON partners.audit_log (actor_user_id, created_at DESC);

--changeset foodsave:partner-onboarding-docs
CREATE TABLE partners.partner_documents (
    id             UUID PRIMARY KEY,
    partner_id     UUID NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    doc_type       VARCHAR(64) NOT NULL,             -- BIN_CERTIFICATE | LICENSE | LEGAL_REP_ID | BANK_STATEMENT
    file_url       VARCHAR(500) NOT NULL,
    status         VARCHAR(16) NOT NULL DEFAULT 'PENDING',  -- PENDING | APPROVED | REJECTED
    reviewer_id    UUID,
    review_note    TEXT,
    uploaded_at    TIMESTAMPTZ NOT NULL DEFAULT now(),
    reviewed_at    TIMESTAMPTZ,
    UNIQUE (partner_id, doc_type)
);

--changeset foodsave:partner-staff
CREATE TABLE partners.partner_staff (
    id                UUID PRIMARY KEY,
    partner_id        UUID NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    keycloak_user_id  UUID NOT NULL,
    role              VARCHAR(32) NOT NULL,                  -- PARTNER_OWNER | PARTNER_STAFF
    is_active         BOOLEAN NOT NULL DEFAULT TRUE,
    invited_by        UUID,
    invited_at        TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (partner_id, keycloak_user_id)
);
CREATE INDEX ix_partner_staff_partner ON partners.partner_staff (partner_id) WHERE is_active = TRUE;
