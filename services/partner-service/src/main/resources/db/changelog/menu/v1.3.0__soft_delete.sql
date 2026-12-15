--liquibase formatted sql

--changeset foodsave:menu-items-soft-delete
-- Удаление позиции — мягкое: строка остаётся (is_archived = true), здесь кто, когда и почему.
ALTER TABLE menu.menu_items
    ADD COLUMN deleted_at      TIMESTAMPTZ,
    ADD COLUMN deleted_by      UUID,
    ADD COLUMN deleted_by_name VARCHAR(255),
    ADD COLUMN delete_reason   TEXT;
