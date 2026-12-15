--liquibase formatted sql

--changeset foodsave:order-status-history
CREATE TABLE orders.order_status_history (
    id          UUID PRIMARY KEY,
    order_id    UUID NOT NULL REFERENCES orders.orders(id),
    from_status VARCHAR(24),
    to_status   VARCHAR(24) NOT NULL,
    actor_type  VARCHAR(16) NOT NULL,
    reason_code VARCHAR(32),
    occurred_at TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX ix_order_status_history_order
    ON orders.order_status_history (order_id, occurred_at);
