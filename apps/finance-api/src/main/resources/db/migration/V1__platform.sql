-- Platform: audit trail (append-only, hash-chained), idempotency keys, settings, job locks.
-- Compatible with PostgreSQL 16+. Run by Flyway as the schema owner.

CREATE EXTENSION IF NOT EXISTS btree_gist;
CREATE SCHEMA IF NOT EXISTS platform;

-- ------------------------------------------------------------------------------------------------
-- Audit trail. The id and hash are assigned by the trigger after an advisory lock, so rows are
-- chained in the order they were written: hash = sha256(previous hash | row contents).
CREATE SEQUENCE platform.audit_log_seq;

CREATE TABLE platform.audit_log (
  id           bigint       PRIMARY KEY,
  at           timestamptz  NOT NULL DEFAULT now(),
  actor_id     text,
  actor_name   text,
  roles        text,
  client_id    text,
  action       text         NOT NULL,
  entity_type  text         NOT NULL,
  entity_id    text,
  before_state jsonb,
  after_state  jsonb,
  ip           text,
  request_id   text,
  prev_hash    char(64)     NOT NULL,
  hash         char(64)     NOT NULL
);
CREATE INDEX ix_audit_entity ON platform.audit_log (entity_type, entity_id);
CREATE INDEX ix_audit_at ON platform.audit_log (at);
CREATE INDEX ix_audit_action ON platform.audit_log (action, at);

CREATE FUNCTION platform.audit_row_digest(r platform.audit_log, prev char(64)) RETURNS char(64)
LANGUAGE sql STABLE AS $$
  SELECT encode(sha256(convert_to(concat_ws('|',
    prev, r.id::text, to_char(r.at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
    coalesce(r.actor_id, ''), coalesce(r.actor_name, ''), coalesce(r.action, ''), coalesce(r.entity_type, ''),
    coalesce(r.entity_id, ''), coalesce(r.before_state::text, ''), coalesce(r.after_state::text, '')), 'UTF8')), 'hex')
$$;

CREATE FUNCTION platform.audit_chain() RETURNS trigger LANGUAGE plpgsql AS $$
DECLARE last_hash char(64);
BEGIN
  PERFORM pg_advisory_xact_lock(4711001);
  SELECT hash INTO last_hash FROM platform.audit_log ORDER BY id DESC LIMIT 1;
  NEW.id := nextval('platform.audit_log_seq');
  NEW.at := date_trunc('microseconds', coalesce(NEW.at, now()));
  NEW.prev_hash := coalesce(last_hash, repeat('0', 64));
  NEW.hash := platform.audit_row_digest(NEW, NEW.prev_hash);
  RETURN NEW;
END $$;

CREATE TRIGGER trg_audit_chain BEFORE INSERT ON platform.audit_log FOR EACH ROW EXECUTE FUNCTION platform.audit_chain();

CREATE FUNCTION platform.refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME
    USING ERRCODE = 'P0001';
END $$;

CREATE TRIGGER trg_audit_no_update BEFORE UPDATE OR DELETE ON platform.audit_log
  FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();
CREATE TRIGGER trg_audit_no_truncate BEFORE TRUNCATE ON platform.audit_log
  FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();

-- Returns the first row whose stored hash does not match a recomputation, or NULL when intact.
CREATE FUNCTION platform.verify_audit_chain() RETURNS bigint LANGUAGE plpgsql STABLE AS $$
DECLARE r platform.audit_log; prev char(64) := repeat('0', 64);
BEGIN
  FOR r IN SELECT * FROM platform.audit_log ORDER BY id LOOP
    IF r.prev_hash <> prev OR r.hash <> platform.audit_row_digest(r, prev) THEN
      RETURN r.id;
    END IF;
    prev := r.hash;
  END LOOP;
  RETURN NULL;
END $$;

-- ------------------------------------------------------------------------------------------------
CREATE TABLE platform.idempotency_keys (
  scope        text        NOT NULL,
  key          text        NOT NULL,
  request_hash char(64)    NOT NULL,
  response     jsonb,
  created_at   timestamptz NOT NULL DEFAULT now(),
  PRIMARY KEY (scope, key)
);

CREATE TABLE platform.settings (
  key        text        PRIMARY KEY,
  value      text        NOT NULL,
  updated_by text,
  updated_at timestamptz NOT NULL DEFAULT now()
);

-- Gapless document numbers per series and year (year 0 = series that never restart).
CREATE TABLE platform.number_series (
  series  text   NOT NULL,
  year    int    NOT NULL,
  next_no bigint NOT NULL DEFAULT 1,
  PRIMARY KEY (series, year)
);

CREATE TABLE platform.shedlock (
  name       varchar(64)  PRIMARY KEY,
  lock_until timestamp    NOT NULL,
  locked_at  timestamp    NOT NULL,
  locked_by  varchar(255) NOT NULL
);
