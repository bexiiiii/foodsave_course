--liquibase formatted sql

--changeset foodsave:box-template-items
-- Состав шаблона: позиции меню с количеством. Бокс из шаблона (вручную или по расписанию)
-- получает этот состав сразу, его не нужно собирать заново.
ALTER TABLE boxes.box_templates
    ADD COLUMN items_json TEXT NOT NULL DEFAULT '[]';
