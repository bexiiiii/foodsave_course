--liquibase formatted sql

--changeset foodsave:box-inventory-audit-reason
ALTER TABLE boxes.box_change_history
    ADD COLUMN IF NOT EXISTS reason VARCHAR(96);
