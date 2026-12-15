--liquibase formatted sql

--changeset foodsave:box-init-schema
CREATE SCHEMA IF NOT EXISTS boxes;

--changeset foodsave:box-init-tables
CREATE TABLE boxes.boxes (
    id                    UUID PRIMARY KEY,
    partner_id            UUID NOT NULL,
    title                 VARCHAR(255) NOT NULL,
    description           TEXT,
    price                 NUMERIC(12, 2) NOT NULL DEFAULT 0,
    quantity_available    INTEGER NOT NULL DEFAULT 0,
    pickup_window_start   TIMESTAMPTZ NOT NULL,
    pickup_window_end     TIMESTAMPTZ NOT NULL,
    pricing_mode          VARCHAR(16) NOT NULL DEFAULT 'MANUAL',
    discount_percent      NUMERIC(5, 2),
    image_url             VARCHAR(500),
    status                VARCHAR(16) NOT NULL DEFAULT 'AVAILABLE',
    hidden                BOOLEAN NOT NULL DEFAULT FALSE,
    created_at            TIMESTAMPTZ NOT NULL DEFAULT now(),
    updated_at            TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_boxes_partner ON boxes.boxes (partner_id);
CREATE INDEX ix_boxes_status ON boxes.boxes (status) WHERE hidden = FALSE;

CREATE TABLE boxes.box_items (
    id              UUID PRIMARY KEY,
    box_id          UUID NOT NULL REFERENCES boxes.boxes(id) ON DELETE CASCADE,
    menu_item_id    UUID NOT NULL,
    name_snapshot   VARCHAR(255) NOT NULL,
    price_snapshot  NUMERIC(12, 2) NOT NULL,
    quantity        INTEGER NOT NULL DEFAULT 1
);

CREATE INDEX ix_box_items_box ON boxes.box_items (box_id);

CREATE TABLE boxes.box_reservations (
    id              UUID PRIMARY KEY,
    box_id          UUID NOT NULL REFERENCES boxes.boxes(id) ON DELETE CASCADE,
    order_id        UUID NOT NULL,
    quantity        INTEGER NOT NULL,
    status          VARCHAR(16) NOT NULL DEFAULT 'ACTIVE',
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    released_at     TIMESTAMPTZ,
    CONSTRAINT uq_box_reservation_order UNIQUE (box_id, order_id)
);

CREATE INDEX ix_box_reservations_order ON boxes.box_reservations (order_id);
