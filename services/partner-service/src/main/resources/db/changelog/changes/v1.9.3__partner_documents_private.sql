--liquibase formatted sql

--changeset foodsave:partner-documents-private-storage
-- Договоры переехали в закрытый бакет file-service (partner-documents).
-- Новые записи хранят только ключ файла, тип и размер; постоянной ссылки
-- больше нет (file_url остаётся у старых записей — они в публичном бакете).
ALTER TABLE partners.partner_documents
    ADD COLUMN IF NOT EXISTS content_type VARCHAR(128),
    ADD COLUMN IF NOT EXISTS size_bytes   BIGINT;
