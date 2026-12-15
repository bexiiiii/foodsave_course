--liquibase formatted sql

--changeset foodsave:support-ticket-customer-seen
-- Админке нужно видеть, прочитал ли покупатель ответ поддержки:
-- когда владелец последний раз открыл обращение и какой ответ поддержки последний.
ALTER TABLE support.tickets
    ADD COLUMN IF NOT EXISTS customer_last_seen_at TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS last_support_message_id UUID,
    ADD COLUMN IF NOT EXISTS last_support_message_at TIMESTAMPTZ;

UPDATE support.tickets t
   SET last_support_message_id = m.id,
       last_support_message_at = m.created_at
  FROM (SELECT DISTINCT ON (ticket_id) ticket_id, id, created_at
          FROM support.ticket_messages
         WHERE author_type = 'SUPPORT' AND internal = FALSE
         ORDER BY ticket_id, created_at DESC) m
 WHERE m.ticket_id = t.id AND t.last_support_message_id IS NULL;
