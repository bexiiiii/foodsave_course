--liquibase formatted sql

--changeset foodsave:ledger-immutable splitStatements:false
-- Леджер партнёров — неизменяемая история, как банковская выписка.
--  * каждая запись получает порядковый номер seq и хеш: sha256(хеш предыдущей записи + поля записи);
--    правка или удаление строки в обход базы ломает цепочку, и проверка это показывает;
--  * UPDATE, DELETE и TRUNCATE запрещены триггерами — исправление только новой обратной записью;
--  * контрольные точки (ledger_checkpoints) фиксируют голову цепочки, чтобы было видно и удаление хвоста.

ALTER TABLE payments.partner_ledger
    ADD COLUMN seq BIGINT,
    ADD COLUMN prev_hash CHAR(64),
    ADD COLUMN row_hash CHAR(64);

CREATE SEQUENCE payments.partner_ledger_seq;

-- Канонический вид записи для хеша: время в UTC с микросекундами, суммы как numeric(12,2).
CREATE FUNCTION payments.ledger_row_hash(r payments.partner_ledger) RETURNS CHAR(64)
LANGUAGE sql IMMUTABLE AS $$
    SELECT encode(sha256(convert_to(concat_ws('|',
        r.prev_hash,
        r.seq::text,
        r.id::text,
        r.partner_id::text,
        r.entry_type,
        r.amount::text,
        r.direction,
        coalesce(r.related_order_id::text, ''),
        coalesce(r.related_payment_id::text, ''),
        coalesce(r.related_payout_id::text, ''),
        to_char(r.available_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
        to_char(r.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
        coalesce(r.note, '')
    ), 'UTF8')), 'hex')::char(64)
$$;

-- Уже существующие записи — в цепочку по времени создания.
DO $$
DECLARE
    rec payments.partner_ledger;
    prev CHAR(64) := repeat('0', 64);
BEGIN
    FOR rec IN SELECT * FROM payments.partner_ledger ORDER BY created_at, id LOOP
        rec.seq := nextval('payments.partner_ledger_seq');
        rec.prev_hash := prev;
        rec.row_hash := payments.ledger_row_hash(rec);
        UPDATE payments.partner_ledger SET seq = rec.seq, prev_hash = rec.prev_hash, row_hash = rec.row_hash WHERE id = rec.id;
        prev := rec.row_hash;
    END LOOP;
END $$;

ALTER TABLE payments.partner_ledger
    ALTER COLUMN seq SET NOT NULL,
    ALTER COLUMN prev_hash SET NOT NULL,
    ALTER COLUMN row_hash SET NOT NULL;
CREATE UNIQUE INDEX uq_ledger_seq ON payments.partner_ledger (seq);

-- Новая запись: номер и хеш ставит база, вставки идут строго по очереди (advisory lock до конца транзакции).
CREATE FUNCTION payments.ledger_chain() RETURNS trigger
LANGUAGE plpgsql AS $$
DECLARE
    prev CHAR(64);
BEGIN
    PERFORM pg_advisory_xact_lock(hashtext('payments.partner_ledger'));
    SELECT row_hash INTO prev FROM payments.partner_ledger ORDER BY seq DESC LIMIT 1;
    NEW.seq := nextval('payments.partner_ledger_seq');
    NEW.prev_hash := coalesce(prev, repeat('0', 64));
    NEW.row_hash := payments.ledger_row_hash(NEW);
    RETURN NEW;
END $$;

CREATE TRIGGER trg_ledger_chain BEFORE INSERT ON payments.partner_ledger
    FOR EACH ROW EXECUTE FUNCTION payments.ledger_chain();

CREATE FUNCTION payments.ledger_forbid() RETURNS trigger
LANGUAGE plpgsql AS $$
BEGIN
    RAISE EXCEPTION 'LEDGER_IMMUTABLE: % on % is forbidden, write a compensating entry instead', TG_OP, TG_TABLE_NAME
        USING ERRCODE = 'P0001';
END $$;

CREATE TRIGGER trg_ledger_no_change BEFORE UPDATE OR DELETE ON payments.partner_ledger
    FOR EACH ROW EXECUTE FUNCTION payments.ledger_forbid();
CREATE TRIGGER trg_ledger_no_truncate BEFORE TRUNCATE ON payments.partner_ledger
    FOR EACH STATEMENT EXECUTE FUNCTION payments.ledger_forbid();

-- Контрольные точки головы цепочки (тоже только добавление).
CREATE TABLE payments.ledger_checkpoints (
    id         BIGSERIAL PRIMARY KEY,
    seq        BIGINT NOT NULL,
    row_hash   CHAR(64) NOT NULL,
    entries    BIGINT NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT now()
);
CREATE TRIGGER trg_ckpt_no_change BEFORE UPDATE OR DELETE ON payments.ledger_checkpoints
    FOR EACH ROW EXECUTE FUNCTION payments.ledger_forbid();
CREATE TRIGGER trg_ckpt_no_truncate BEFORE TRUNCATE ON payments.ledger_checkpoints
    FOR EACH STATEMENT EXECUTE FUNCTION payments.ledger_forbid();

-- Новая контрольная точка, если голова сдвинулась с прошлой.
CREATE FUNCTION payments.ledger_checkpoint() RETURNS void
LANGUAGE plpgsql AS $$
DECLARE
    head payments.partner_ledger;
    n BIGINT;
BEGIN
    SELECT * INTO head FROM payments.partner_ledger ORDER BY seq DESC LIMIT 1;
    IF head.seq IS NULL THEN RETURN; END IF;
    IF EXISTS (SELECT 1 FROM payments.ledger_checkpoints WHERE seq = head.seq AND row_hash = head.row_hash) THEN RETURN; END IF;
    SELECT count(*) INTO n FROM payments.partner_ledger;
    INSERT INTO payments.ledger_checkpoints (seq, row_hash, entries) VALUES (head.seq, head.row_hash, n);
END $$;

-- Проверка: каждая запись ссылается на хеш предыдущей, хеш совпадает с пересчитанным,
-- каждая контрольная точка находит свою запись с тем же хешем.
CREATE FUNCTION payments.ledger_verify()
RETURNS TABLE (checked BIGINT, broken_seq BIGINT, reason TEXT, head_seq BIGINT, head_hash CHAR(64))
LANGUAGE plpgsql STABLE AS $$
DECLARE
    rec payments.partner_ledger;
    prev CHAR(64) := repeat('0', 64);
    n BIGINT := 0;
    cp RECORD;
BEGIN
    FOR rec IN SELECT * FROM payments.partner_ledger ORDER BY seq LOOP
        n := n + 1;
        IF rec.prev_hash <> prev THEN
            RETURN QUERY SELECT n, rec.seq, 'CHAIN_GAP'::text, rec.seq, rec.row_hash; RETURN;
        END IF;
        IF payments.ledger_row_hash(rec) <> rec.row_hash THEN
            RETURN QUERY SELECT n, rec.seq, 'ROW_TAMPERED'::text, rec.seq, rec.row_hash; RETURN;
        END IF;
        prev := rec.row_hash;
    END LOOP;
    FOR cp IN SELECT c.seq, c.row_hash FROM payments.ledger_checkpoints c ORDER BY c.id LOOP
        IF NOT EXISTS (SELECT 1 FROM payments.partner_ledger l WHERE l.seq = cp.seq AND l.row_hash = cp.row_hash) THEN
            RETURN QUERY SELECT n, cp.seq, 'CHECKPOINT_MISSING'::text, NULL::bigint, prev; RETURN;
        END IF;
    END LOOP;
    RETURN QUERY SELECT n, NULL::bigint, NULL::text,
        (SELECT max(l.seq) FROM payments.partner_ledger l), prev;
END $$;
