--liquibase formatted sql

--changeset foodsave:partner-contacts
-- Контакты и описание заведения из админской формы «Новое заведение».
-- Это не логин владельца (owner_email), а телефон и почта для связи.
ALTER TABLE partners.partners
    ADD COLUMN IF NOT EXISTS contact_phone VARCHAR(32),
    ADD COLUMN IF NOT EXISTS contact_email VARCHAR(255),
    ADD COLUMN IF NOT EXISTS description   TEXT;

--changeset foodsave:partner-documents-legacy-rename splitStatements:false
-- В v1.1.0 была заготовка partner_documents под документы онбординга
-- (doc_type, file_url, статус проверки). Код в неё никогда не писал.
-- Не удаляем её, а убираем с дороги: таблица с этим именем нужна
-- под договоры и акты. Индексы PK и UNIQUE переименовываем вместе с ней,
-- иначе новая таблица не создастся (имя partner_documents_pkey занято).
DO $$
BEGIN
    IF EXISTS (SELECT 1 FROM information_schema.tables
               WHERE table_schema = 'partners' AND table_name = 'partner_documents')
       AND NOT EXISTS (SELECT 1 FROM information_schema.columns
                       WHERE table_schema = 'partners' AND table_name = 'partner_documents'
                         AND column_name = 'file_key') THEN
        ALTER TABLE partners.partner_documents RENAME TO partner_onboarding_documents;
        IF EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                   WHERE n.nspname = 'partners' AND c.conname = 'partner_documents_pkey') THEN
            ALTER TABLE partners.partner_onboarding_documents
                RENAME CONSTRAINT partner_documents_pkey TO partner_onboarding_documents_pkey;
        END IF;
        IF EXISTS (SELECT 1 FROM pg_constraint c JOIN pg_namespace n ON n.oid = c.connamespace
                   WHERE n.nspname = 'partners' AND c.conname = 'partner_documents_partner_id_doc_type_key') THEN
            ALTER TABLE partners.partner_onboarding_documents
                RENAME CONSTRAINT partner_documents_partner_id_doc_type_key TO partner_onboarding_documents_partner_doc_key;
        END IF;
    END IF;
END $$;

--changeset foodsave:partner-documents
-- Договоры, акты и прочие документы заведения. Сам файл лежит в file-service,
-- здесь — его id (file_key), ссылка на скачивание и сроки действия.
CREATE TABLE IF NOT EXISTS partners.partner_documents (
    id           UUID PRIMARY KEY,
    partner_id   UUID         NOT NULL REFERENCES partners.partners(id) ON DELETE CASCADE,
    kind         VARCHAR(16)  NOT NULL,          -- CONTRACT | ACT | OTHER
    file_key     VARCHAR(255) NOT NULL,          -- id файла в file-service
    file_url     VARCHAR(1000),                  -- ссылка, которую вернул file-service
    file_name    VARCHAR(255) NOT NULL,
    signed_at    DATE,
    valid_until  DATE,
    uploaded_by  UUID,
    created_at   TIMESTAMPTZ  NOT NULL DEFAULT now()
);
CREATE INDEX IF NOT EXISTS ix_partner_documents_partner ON partners.partner_documents (partner_id, created_at DESC);
