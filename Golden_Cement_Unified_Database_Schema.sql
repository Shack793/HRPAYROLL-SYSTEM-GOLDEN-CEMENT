--
-- PostgreSQL database dump
--

\restrict 4eAYFG84PpxxJs0qyAVbC0E9Zlfg8c7AXxJNj4HruESPbaNX3XoNPYmJ1Bm5GrF

-- Dumped from database version 16.15 (Homebrew)
-- Dumped by pg_dump version 16.15 (Homebrew)

SET statement_timeout = 0;
SET lock_timeout = 0;
SET idle_in_transaction_session_timeout = 0;
SET client_encoding = 'UTF8';
SET standard_conforming_strings = on;
SELECT pg_catalog.set_config('search_path', '', false);
SET check_function_bodies = false;
SET xmloption = content;
SET client_min_messages = warning;
SET row_security = off;

--
-- Name: approvals; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA approvals;


--
-- Name: banking; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA banking;


--
-- Name: billing; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA billing;


--
-- Name: budgets; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA budgets;


--
-- Name: chat; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA chat;


--
-- Name: collections; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA collections;


--
-- Name: compliance; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA compliance;


--
-- Name: costing; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA costing;


--
-- Name: creditcontrol; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA creditcontrol;


--
-- Name: customers; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA customers;


--
-- Name: documents; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA documents;


--
-- Name: fleet; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA fleet;


--
-- Name: hr; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA hr;


--
-- Name: hse; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA hse;


--
-- Name: integration; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA integration;


--
-- Name: inventory; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA inventory;


--
-- Name: ledger; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA ledger;


--
-- Name: notifications; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA notifications;


--
-- Name: payables; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA payables;


--
-- Name: platform; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA platform;


--
-- Name: portal; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA portal;


--
-- Name: pricing; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA pricing;


--
-- Name: procurement; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA procurement;


--
-- Name: production; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA production;


--
-- Name: SCHEMA public; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON SCHEMA public IS '';


--
-- Name: quality; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA quality;


--
-- Name: receivables; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA receivables;


--
-- Name: sales; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA sales;


--
-- Name: staff; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA staff;


--
-- Name: supply; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA supply;


--
-- Name: wallets; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA wallets;


--
-- Name: weighbridge; Type: SCHEMA; Schema: -; Owner: -
--

CREATE SCHEMA weighbridge;


--
-- Name: btree_gist; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS btree_gist WITH SCHEMA public;


--
-- Name: EXTENSION btree_gist; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION btree_gist IS 'support for indexing common datatypes in GiST';


--
-- Name: pgcrypto; Type: EXTENSION; Schema: -; Owner: -
--

CREATE EXTENSION IF NOT EXISTS pgcrypto WITH SCHEMA public;


--
-- Name: EXTENSION pgcrypto; Type: COMMENT; Schema: -; Owner: -
--

COMMENT ON EXTENSION pgcrypto IS 'cryptographic functions';


--
-- Name: lock_decided(); Type: FUNCTION; Schema: approvals; Owner: -
--

CREATE FUNCTION approvals.lock_decided() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF OLD.status <> 'PENDING' THEN
    RAISE EXCEPTION 'Approval request % has already been decided', OLD.request_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: lock_issued_invoice(); Type: FUNCTION; Schema: billing; Owner: -
--

CREATE FUNCTION billing.lock_issued_invoice() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF OLD.status NOT IN ('DRAFT') AND (
       NEW.subtotal IS DISTINCT FROM OLD.subtotal OR NEW.tax_total IS DISTINCT FROM OLD.tax_total
    OR NEW.total IS DISTINCT FROM OLD.total OR NEW.customer_id IS DISTINCT FROM OLD.customer_id
    OR NEW.invoice_no IS DISTINCT FROM OLD.invoice_no OR NEW.invoice_date IS DISTINCT FROM OLD.invoice_date
    OR NEW.kind IS DISTINCT FROM OLD.kind OR NEW.currency IS DISTINCT FROM OLD.currency) THEN
    RAISE EXCEPTION 'Invoice % is issued and cannot be edited; correct it with a credit or debit note', OLD.invoice_no
      USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status IN ('VOID','DISCARDED','CANCELLED') AND NEW.status IS DISTINCT FROM OLD.status THEN
    RAISE EXCEPTION 'Invoice % is % and cannot change status', coalesce(OLD.invoice_no, OLD.id::text), lower(OLD.status)
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: lock_issued_lines(); Type: FUNCTION; Schema: billing; Owner: -
--

CREATE FUNCTION billing.lock_issued_lines() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE parent_status text;
BEGIN
  SELECT status INTO parent_status FROM billing.invoices WHERE id = OLD.invoice_id;
  IF TG_OP = 'DELETE' THEN
    IF parent_status <> 'DRAFT' THEN
      RAISE EXCEPTION 'Lines of an issued invoice cannot be removed' USING ERRCODE = 'P0001';
    END IF;
    RETURN OLD;
  END IF;
  IF parent_status <> 'DRAFT' AND (ROW(NEW.*) IS DISTINCT FROM ROW(OLD.*))
     AND NOT (NEW.active_item_id IS NULL AND (ROW(NEW.id, NEW.invoice_id, NEW.line_no, NEW.net_amount, NEW.tax_amount, NEW.line_total, NEW.description)
              IS NOT DISTINCT FROM ROW(OLD.id, OLD.invoice_id, OLD.line_no, OLD.net_amount, OLD.tax_amount, OLD.line_total, OLD.description))) THEN
    RAISE EXCEPTION 'Lines of an issued invoice cannot be edited' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: keep_licence_file(); Type: FUNCTION; Schema: compliance; Owner: -
--

CREATE FUNCTION compliance.keep_licence_file() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Licence files are never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_licence_term(); Type: FUNCTION; Schema: compliance; Owner: -
--

CREATE FUNCTION compliance.keep_licence_term() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Licence history is never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: compliance; Owner: -
--

CREATE FUNCTION compliance.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: consume_appointment_passes(); Type: FUNCTION; Schema: fleet; Owner: -
--

CREATE FUNCTION fleet.consume_appointment_passes() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
 IF NEW.status = 'BETWEEN_TRIPS' THEN
   NEW.outbound_used_at := NULL;
   NEW.inbound_used_at := NULL;
   RETURN NEW;
 END IF;
 IF NEW.status IN ('DEPARTED','RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.outbound_used_at := coalesce(NEW.outbound_used_at, now()); END IF;
 IF NEW.status IN ('RETURNED','COMPLETED','CANCELLED','REPLACED') THEN NEW.inbound_used_at := coalesce(NEW.inbound_used_at, now()); END IF;
 RETURN NEW;
END $$;


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: fleet; Owner: -
--

CREATE FUNCTION fleet.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_document(); Type: FUNCTION; Schema: hse; Owner: -
--

CREATE FUNCTION hse.keep_document() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Documents leave the register by being marked not in use' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_document_review(); Type: FUNCTION; Schema: hse; Owner: -
--

CREATE FUNCTION hse.keep_document_review() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Document reviews are kept as recorded' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_incident_comment(); Type: FUNCTION; Schema: hse; Owner: -
--

CREATE FUNCTION hse.keep_incident_comment() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Incident comments are never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_incident_notice(); Type: FUNCTION; Schema: hse; Owner: -
--

CREATE FUNCTION hse.keep_incident_notice() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Notices to the authorities are never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: hse; Owner: -
--

CREATE FUNCTION hse.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: apply_movement(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.apply_movement() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE it inventory.items; bal numeric(19,3); place text := lower(replace(NEW.location, '_', ' '));
BEGIN
  SELECT * INTO it FROM inventory.items WHERE id = NEW.item_id;
  IF (it.kind = 'FINISHED_GOOD') <> (NEW.location = 'FINISHED_GOODS') OR (it.kind = 'SPARE') <> (NEW.location = 'STORES') THEN
    RAISE EXCEPTION '% is not kept in %', it.name, place USING ERRCODE = 'P0001';
  END IF;
  INSERT INTO inventory.balances AS b (item_id, location, quantity) VALUES (NEW.item_id, NEW.location, NEW.quantity)
    ON CONFLICT (item_id, location) DO UPDATE SET quantity = b.quantity + EXCLUDED.quantity, updated_at = now()
    RETURNING b.quantity INTO bal;
  IF bal < 0 AND NEW.kind <> 'DISPATCH' THEN
    RAISE EXCEPTION 'Not enough % in %: % % short', it.name, place, trim_scale(-bal), lower(it.uom) USING ERRCODE = 'P0001';
  END IF;
  NEW.balance_after := bal;
  RETURN NEW;
END $$;


--
-- Name: guard_balance(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.guard_balance() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF pg_trigger_depth() < 2 THEN
    RAISE EXCEPTION 'Stock balances change only through stock movements' USING ERRCODE = 'P0001';
  END IF;
  RETURN CASE WHEN TG_OP = 'DELETE' THEN OLD ELSE NEW END;
END $$;


--
-- Name: keep_disposal(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.keep_disposal() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Dumping requests are never deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_forecast(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.keep_forecast() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Forecasts are kept as they were made, so their accuracy can be measured' USING ERRCODE = 'P0001';
END $$;


--
-- Name: keep_loading_photo(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.keep_loading_photo() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Photos of loaded trucks are never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: lock_count_lines(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.lock_count_lines() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'A submitted count cannot be changed; count again' USING ERRCODE = 'P0001';
END $$;


--
-- Name: lock_decided(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.lock_decided() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF TG_OP = 'DELETE' OR OLD.status IN ('APPROVED','REJECTED') THEN
    RAISE EXCEPTION 'A decided % cannot be changed', replace(rtrim(TG_TABLE_NAME, 's'), '_', ' ') USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: refuse_change(); Type: FUNCTION; Schema: inventory; Owner: -
--

CREATE FUNCTION inventory.refuse_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Stock movements are never changed or deleted; post a correction instead' USING ERRCODE = 'P0001';
END $$;


--
-- Name: check_entry_balanced(); Type: FUNCTION; Schema: ledger; Owner: -
--

CREATE FUNCTION ledger.check_entry_balanced() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE entry uuid; d numeric; c numeric; n int; header_total numeric;
BEGIN
  IF TG_TABLE_NAME = 'journal_entries' THEN
    entry := NEW.id;
  ELSE
    entry := NEW.entry_id;
  END IF;
  SELECT coalesce(sum(debit), 0), coalesce(sum(credit), 0), count(*) INTO d, c, n
    FROM ledger.journal_lines WHERE entry_id = entry;
  SELECT total INTO header_total FROM ledger.journal_entries WHERE id = entry;
  IF n < 2 OR d <> c OR d <> header_total THEN
    RAISE EXCEPTION 'Journal entry % does not balance (debits %, credits %, total %)', entry, d, c, header_total
      USING ERRCODE = 'P0001';
  END IF;
  RETURN NULL;
END $$;


--
-- Name: check_line_date(); Type: FUNCTION; Schema: ledger; Owner: -
--

CREATE FUNCTION ledger.check_line_date() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF NEW.entry_date <> (SELECT entry_date FROM ledger.journal_entries WHERE id = NEW.entry_id) THEN
    RAISE EXCEPTION 'A journal line must carry its entry''s date' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: check_period_open(); Type: FUNCTION; Schema: ledger; Owner: -
--

CREATE FUNCTION ledger.check_period_open() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF EXISTS (SELECT 1 FROM ledger.fiscal_periods WHERE period = NEW.period AND status = 'CLOSED') THEN
    RAISE EXCEPTION 'The month % is closed; post in an open month', NEW.period USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: lock_posted_bill(); Type: FUNCTION; Schema: payables; Owner: -
--

CREATE FUNCTION payables.lock_posted_bill() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF OLD.status NOT IN ('DRAFT','PENDING_APPROVAL') AND (
       NEW.total IS DISTINCT FROM OLD.total OR NEW.supplier_id IS DISTINCT FROM OLD.supplier_id
    OR NEW.bill_no IS DISTINCT FROM OLD.bill_no OR NEW.fx_rate IS DISTINCT FROM OLD.fx_rate
    OR NEW.currency IS DISTINCT FROM OLD.currency) THEN
    RAISE EXCEPTION 'Bill % is posted and cannot be edited', OLD.bill_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: audit_chain(); Type: FUNCTION; Schema: platform; Owner: -
--

CREATE FUNCTION platform.audit_chain() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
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


SET default_tablespace = '';

SET default_table_access_method = heap;

--
-- Name: audit_log; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.audit_log (
    id bigint NOT NULL,
    at timestamp with time zone DEFAULT now() NOT NULL,
    actor_id text,
    actor_name text,
    roles text,
    client_id text,
    action text NOT NULL,
    entity_type text NOT NULL,
    entity_id text,
    before_state jsonb,
    after_state jsonb,
    ip text,
    request_id text,
    prev_hash character(64) NOT NULL,
    hash character(64) NOT NULL
);


--
-- Name: audit_row_digest(platform.audit_log, character); Type: FUNCTION; Schema: platform; Owner: -
--

CREATE FUNCTION platform.audit_row_digest(r platform.audit_log, prev character) RETURNS character
    LANGUAGE sql STABLE
    AS $$
  SELECT encode(sha256(convert_to(concat_ws('|',
    prev, r.id::text, to_char(r.at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US'),
    coalesce(r.actor_id, ''), coalesce(r.actor_name, ''), coalesce(r.action, ''), coalesce(r.entity_type, ''),
    coalesce(r.entity_id, ''), coalesce(r.before_state::text, ''), coalesce(r.after_state::text, '')), 'UTF8')), 'hex')
$$;


--
-- Name: refuse_change(); Type: FUNCTION; Schema: platform; Owner: -
--

CREATE FUNCTION platform.refuse_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% rows cannot be changed or deleted', TG_TABLE_SCHEMA || '.' || TG_TABLE_NAME
    USING ERRCODE = 'P0001';
END $$;


--
-- Name: request_log_keep(); Type: FUNCTION; Schema: platform; Owner: -
--

CREATE FUNCTION platform.request_log_keep() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'request log rows are never changed' USING ERRCODE = 'P0001';
END $$;


--
-- Name: verify_audit_chain(); Type: FUNCTION; Schema: platform; Owner: -
--

CREATE FUNCTION platform.verify_audit_chain() RETURNS bigint
    LANGUAGE plpgsql STABLE
    AS $$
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


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: procurement; Owner: -
--

CREATE FUNCTION procurement.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: refuse_line_delete(); Type: FUNCTION; Schema: procurement; Owner: -
--

CREATE FUNCTION procurement.refuse_line_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF NOT EXISTS (SELECT 1 FROM procurement.requisitions WHERE id = OLD.requisition_id AND status = 'RETURNED') THEN
    RAISE EXCEPTION 'requisition lines are never deleted' USING ERRCODE = 'P0001';
  END IF;
  RETURN OLD;
END $$;


--
-- Name: guard_boq(); Type: FUNCTION; Schema: production; Owner: -
--

CREATE FUNCTION production.guard_boq() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF TG_OP = 'DELETE' AND OLD.status <> 'DRAFT' THEN
    RAISE EXCEPTION 'Only a draft bill of quantities can be removed' USING ERRCODE = 'P0001';
  END IF;
  IF TG_OP = 'UPDATE' AND (NEW.product_sku IS DISTINCT FROM OLD.product_sku OR NEW.version IS DISTINCT FROM OLD.version
                            OR OLD.status IN ('RETIRED','REJECTED')) THEN
    RAISE EXCEPTION 'This bill of quantities cannot be changed' USING ERRCODE = 'P0001';
  END IF;
  RETURN coalesce(NEW, OLD);
END $$;


--
-- Name: lock_boq_lines(); Type: FUNCTION; Schema: production; Owner: -
--

CREATE FUNCTION production.lock_boq_lines() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE st text;
BEGIN
  SELECT status INTO st FROM production.boqs WHERE id = coalesce(NEW.boq_id, OLD.boq_id);
  IF st <> 'DRAFT' THEN
    RAISE EXCEPTION 'A bill of quantities is fixed once submitted; start a new version' USING ERRCODE = 'P0001';
  END IF;
  RETURN coalesce(NEW, OLD);
END $$;


--
-- Name: mill_log_keep(); Type: FUNCTION; Schema: production; Owner: -
--

CREATE FUNCTION production.mill_log_keep() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Mill log entries are never deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: refuse_change(); Type: FUNCTION; Schema: production; Owner: -
--

CREATE FUNCTION production.refuse_change() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'Production records are never changed or deleted' USING ERRCODE = 'P0001';
END $$;


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: quality; Owner: -
--

CREATE FUNCTION quality.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: lock_decided_correction(); Type: FUNCTION; Schema: receivables; Owner: -
--

CREATE FUNCTION receivables.lock_decided_correction() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
DECLARE
  open_keys text[] := ARRAY['document_id','return_status','return_received_quantity','return_received_by',
                            'return_received_name','return_received_at','return_cost','return_entry_id'];
BEGIN
  IF OLD.status IN ('APPROVED','REJECTED','CANCELLED','PAID') AND TG_TABLE_NAME <> 'refunds' THEN
    IF NEW.status IS DISTINCT FROM OLD.status
       OR row_to_json(NEW)::jsonb - open_keys IS DISTINCT FROM row_to_json(OLD)::jsonb - open_keys THEN
      RAISE EXCEPTION 'A decided % cannot be changed', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
    END IF;
    IF TG_TABLE_NAME = 'credit_notes' AND OLD.return_status = 'RECEIVED'
       AND row_to_json(NEW)::jsonb - 'document_id' IS DISTINCT FROM row_to_json(OLD)::jsonb - 'document_id'
       AND (NEW.return_status IS DISTINCT FROM OLD.return_status
         OR NEW.return_received_quantity IS DISTINCT FROM OLD.return_received_quantity) THEN
      RAISE EXCEPTION 'This return has already been received' USING ERRCODE = 'P0001';
    END IF;
  END IF;
  RETURN NEW;
END $$;


--
-- Name: lock_receipt(); Type: FUNCTION; Schema: receivables; Owner: -
--

CREATE FUNCTION receivables.lock_receipt() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF NEW.receipt_no IS DISTINCT FROM OLD.receipt_no OR NEW.customer_id IS DISTINCT FROM OLD.customer_id
     OR NEW.amount IS DISTINCT FROM OLD.amount OR NEW.settled_amount IS DISTINCT FROM OLD.settled_amount
     OR NEW.method IS DISTINCT FROM OLD.method OR NEW.received_at IS DISTINCT FROM OLD.received_at THEN
    RAISE EXCEPTION 'Receipt % cannot be edited; reverse it instead', OLD.receipt_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status = 'REVERSED' AND NEW.status <> 'REVERSED' THEN
    RAISE EXCEPTION 'A reversed receipt stays reversed' USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: refuse_delete(); Type: FUNCTION; Schema: supply; Owner: -
--

CREATE FUNCTION supply.refuse_delete() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
END $$;


--
-- Name: guard_log(); Type: FUNCTION; Schema: weighbridge; Owner: -
--

CREATE FUNCTION weighbridge.guard_log() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  RAISE EXCEPTION 'The ticket history is never changed' USING ERRCODE = 'P0001';
END $$;


--
-- Name: guard_pass(); Type: FUNCTION; Schema: weighbridge; Owner: -
--

CREATE FUNCTION weighbridge.guard_pass() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Gate passes are never deleted' USING ERRCODE = 'P0001';
  END IF;
  IF OLD.status = 'LEFT' THEN
    RAISE EXCEPTION 'Gate pass % is closed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF NEW.entered_at IS DISTINCT FROM OLD.entered_at OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg THEN
    RAISE EXCEPTION 'Gate pass %: the entry is not changed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.broke_down_at IS NOT NULL AND (NEW.broke_down_at IS DISTINCT FROM OLD.broke_down_at
      OR NEW.breakdown_reason IS DISTINCT FROM OLD.breakdown_reason OR NEW.slip_id IS DISTINCT FROM OLD.slip_id) THEN
    RAISE EXCEPTION 'Gate pass %: the breakdown is recorded and stays as written', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  IF NEW.slip_id IS DISTINCT FROM OLD.slip_id
     AND NOT (OLD.status = 'ON_SITE' AND coalesce(current_setting('weighbridge.pass_follows_load', true), '') = 'on') THEN
    RAISE EXCEPTION 'Gate pass %: the entry is not changed', OLD.pass_no USING ERRCODE = 'P0001';
  END IF;
  RETURN NEW;
END $$;


--
-- Name: guard_scale_submission(); Type: FUNCTION; Schema: weighbridge; Owner: -
--

CREATE FUNCTION weighbridge.guard_scale_submission() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
    RAISE EXCEPTION 'Scale submissions are append-only' USING ERRCODE = 'P0001';
END $$;


--
-- Name: guard_ticket(); Type: FUNCTION; Schema: weighbridge; Owner: -
--

CREATE FUNCTION weighbridge.guard_ticket() RETURNS trigger
    LANGUAGE plpgsql
    AS $$
BEGIN
  IF TG_OP = 'DELETE' THEN
    RAISE EXCEPTION 'Weighbridge tickets are never deleted; void it with a reason' USING ERRCODE = 'P0001';
  END IF;
  IF NEW.ticket_no IS DISTINCT FROM OLD.ticket_no OR NEW.source IS DISTINCT FROM OLD.source
     OR NEW.operation IS DISTINCT FROM OLD.operation OR NEW.vehicle_reg IS DISTINCT FROM OLD.vehicle_reg
     OR (OLD.gross_kg IS NOT NULL AND NEW.gross_kg IS DISTINCT FROM OLD.gross_kg)
     OR (OLD.tare_kg IS NOT NULL AND NEW.tare_kg IS DISTINCT FROM OLD.tare_kg)
     OR (OLD.tare_at IS NOT NULL AND (NEW.tare_at IS DISTINCT FROM OLD.tare_at OR NEW.tare_bridge IS DISTINCT FROM OLD.tare_bridge
         OR NEW.tare_source IS DISTINCT FROM OLD.tare_source))
     OR (OLD.gross_at IS NOT NULL AND (NEW.gross_at IS DISTINCT FROM OLD.gross_at OR NEW.gross_bridge IS DISTINCT FROM OLD.gross_bridge
         OR NEW.gross_source IS DISTINCT FROM OLD.gross_source))
     OR (OLD.second_ticket_no IS NOT NULL AND NEW.second_ticket_no IS DISTINCT FROM OLD.second_ticket_no)
     OR NEW.weighed_at < OLD.weighed_at THEN
    RAISE EXCEPTION 'Ticket %: recorded weights never change; void it and log a correction', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  IF OLD.voided_at IS NOT NULL AND (NEW.voided_at IS DISTINCT FROM OLD.voided_at OR NEW.outcome IS DISTINCT FROM OLD.outcome) THEN
    RAISE EXCEPTION 'Ticket % is voided and stays that way', OLD.ticket_no USING ERRCODE = 'P0001';
  END IF;
  NEW.updated_at := now();
  RETURN NEW;
END $$;


--
-- Name: policies; Type: TABLE; Schema: approvals; Owner: -
--

CREATE TABLE approvals.policies (
    id uuid NOT NULL,
    action_type text NOT NULL,
    min_amount numeric(19,2) DEFAULT 0 NOT NULL,
    max_amount numeric(19,2),
    required_role text,
    require_step_up boolean DEFAULT true NOT NULL,
    description text,
    active boolean DEFAULT true NOT NULL,
    approvals_required integer DEFAULT 1 NOT NULL,
    co_signer_role text,
    alt_role text,
    CONSTRAINT policies_approvals_required_check CHECK (((approvals_required >= 1) AND (approvals_required <= 3))),
    CONSTRAINT policies_check CHECK (((max_amount IS NULL) OR (max_amount > min_amount)))
);


--
-- Name: requests; Type: TABLE; Schema: approvals; Owner: -
--

CREATE TABLE approvals.requests (
    id uuid NOT NULL,
    request_no text NOT NULL,
    action_type text NOT NULL,
    subject_type text NOT NULL,
    subject_id uuid,
    subject_ref text,
    amount numeric(19,2) DEFAULT 0 NOT NULL,
    summary text,
    payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    before_state jsonb,
    after_state jsonb,
    status text NOT NULL,
    required_role text,
    require_step_up boolean DEFAULT true NOT NULL,
    policy_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    approvals_required integer DEFAULT 1 NOT NULL,
    co_signer_role text,
    alt_role text,
    CONSTRAINT requests_check CHECK (((status = 'PENDING'::text) OR (decided_at IS NOT NULL))),
    CONSTRAINT requests_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: signatures; Type: TABLE; Schema: approvals; Owner: -
--

CREATE TABLE approvals.signatures (
    request_id uuid NOT NULL,
    signer_id text NOT NULL,
    signer_name text,
    as_approver boolean NOT NULL,
    note text,
    signed_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: bank_accounts; Type: TABLE; Schema: banking; Owner: -
--

CREATE TABLE banking.bank_accounts (
    id uuid NOT NULL,
    name text NOT NULL,
    bank_name text,
    account_number text,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    ledger_account text NOT NULL,
    kind text DEFAULT 'BANK'::text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT bank_accounts_kind_check CHECK ((kind = ANY (ARRAY['BANK'::text, 'MOMO'::text])))
);


--
-- Name: payment_matches; Type: TABLE; Schema: banking; Owner: -
--

CREATE TABLE banking.payment_matches (
    line_id uuid NOT NULL,
    kind text NOT NULL,
    payment_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    matched boolean DEFAULT false NOT NULL,
    CONSTRAINT payment_matches_kind_check CHECK ((kind = ANY (ARRAY['PAYMENT'::text, 'ADVANCE'::text])))
);


--
-- Name: statement_imports; Type: TABLE; Schema: banking; Owner: -
--

CREATE TABLE banking.statement_imports (
    id uuid NOT NULL,
    bank_account_id uuid NOT NULL,
    file_name text NOT NULL,
    file_sha256 character(64) NOT NULL,
    lines_total integer NOT NULL,
    imported_by text,
    imported_name text,
    imported_at timestamp with time zone DEFAULT now() NOT NULL,
    review_status text,
    review_request_id uuid,
    submitted_name text,
    submitted_at timestamp with time zone,
    reviewed_name text,
    reviewed_at timestamp with time zone,
    review_note text
);


--
-- Name: statement_lines; Type: TABLE; Schema: banking; Owner: -
--

CREATE TABLE banking.statement_lines (
    id uuid NOT NULL,
    import_id uuid NOT NULL,
    line_date date NOT NULL,
    description text NOT NULL,
    reference text,
    amount numeric(19,2) NOT NULL,
    direction text NOT NULL,
    status text NOT NULL,
    suggested_customer_id uuid,
    suggested_invoice_id uuid,
    receipt_id uuid,
    confidence integer DEFAULT 0 NOT NULL,
    match_reason text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    suggested_supplier_id uuid,
    payment_ref text,
    CONSTRAINT statement_lines_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT statement_lines_direction_check CHECK ((direction = ANY (ARRAY['IN'::text, 'OUT'::text]))),
    CONSTRAINT statement_lines_status_check CHECK ((status = ANY (ARRAY['UNMATCHED'::text, 'SUGGESTED'::text, 'MATCHED'::text, 'IGNORED'::text])))
);


--
-- Name: billable_items; Type: TABLE; Schema: billing; Owner: -
--

CREATE TABLE billing.billable_items (
    id uuid NOT NULL,
    source_module text NOT NULL,
    source_type text NOT NULL,
    source_ref text NOT NULL,
    line_no integer NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    delivery_date date NOT NULL,
    customer_id uuid NOT NULL,
    order_ref text,
    sku text NOT NULL,
    description text,
    quantity numeric(19,3) NOT NULL,
    uom text NOT NULL,
    tonnes numeric(19,3),
    net_kg numeric(19,3),
    vehicle text,
    weighbridge_ticket text,
    unit_price_override numeric(19,4),
    estimated_net numeric(19,2),
    estimated_total numeric(19,2),
    price_error text,
    attributes jsonb DEFAULT '{}'::jsonb NOT NULL,
    status text NOT NULL,
    invoice_id uuid,
    received_by text,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT billable_items_quantity_check CHECK ((quantity > (0)::numeric)),
    CONSTRAINT billable_items_status_check CHECK ((status = ANY (ARRAY['UNBILLED'::text, 'ON_DRAFT'::text, 'INVOICED'::text, 'CANCELLED'::text])))
);


--
-- Name: billing_runs; Type: TABLE; Schema: billing; Owner: -
--

CREATE TABLE billing.billing_runs (
    id uuid NOT NULL,
    run_no text NOT NULL,
    date_from date,
    date_to date NOT NULL,
    scope jsonb,
    status text NOT NULL,
    drafts_created integer,
    items_billed integer,
    total numeric(19,2),
    exceptions jsonb,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_at timestamp with time zone,
    CONSTRAINT billing_runs_status_check CHECK ((status = ANY (ARRAY['RUNNING'::text, 'COMPLETED'::text, 'FAILED'::text])))
);


--
-- Name: invoice_lines; Type: TABLE; Schema: billing; Owner: -
--

CREATE TABLE billing.invoice_lines (
    id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    line_no integer NOT NULL,
    billable_item_id uuid,
    active_item_id uuid,
    sku text,
    description text NOT NULL,
    quantity numeric(19,3) NOT NULL,
    uom text NOT NULL,
    tonnes numeric(19,3),
    unit_price numeric(19,4) NOT NULL,
    net_amount numeric(19,2) NOT NULL,
    tax_code text,
    tax_amount numeric(19,2) DEFAULT 0 NOT NULL,
    line_total numeric(19,2) NOT NULL,
    revenue_account text NOT NULL,
    source_ref text,
    order_ref text,
    delivery_date date
);


--
-- Name: invoice_taxes; Type: TABLE; Schema: billing; Owner: -
--

CREATE TABLE billing.invoice_taxes (
    invoice_id uuid NOT NULL,
    component text NOT NULL,
    rate numeric(7,4) NOT NULL,
    base numeric(19,2) NOT NULL,
    amount numeric(19,2) NOT NULL,
    output_account text NOT NULL
);


--
-- Name: invoices; Type: TABLE; Schema: billing; Owner: -
--

CREATE TABLE billing.invoices (
    id uuid NOT NULL,
    invoice_no text,
    kind text NOT NULL,
    customer_id uuid NOT NULL,
    billing_policy text,
    group_key text,
    order_ref text,
    bill_date date NOT NULL,
    invoice_date date,
    due_date date,
    valid_until date,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    subtotal numeric(19,2) DEFAULT 0 NOT NULL,
    tax_total numeric(19,2) DEFAULT 0 NOT NULL,
    total numeric(19,2) DEFAULT 0 NOT NULL,
    paid_total numeric(19,2) DEFAULT 0 NOT NULL,
    credited_total numeric(19,2) DEFAULT 0 NOT NULL,
    written_off_total numeric(19,2) DEFAULT 0 NOT NULL,
    status text NOT NULL,
    billing_run_id uuid,
    related_invoice_id uuid,
    notes text,
    verify_token character(32),
    evat_status text DEFAULT 'NOT_REQUIRED'::text NOT NULL,
    evat_reference text,
    evat_signature text,
    evat_qr text,
    evat_signed_at timestamp with time zone,
    evat_error text,
    document_id uuid,
    posted_entry_id uuid,
    cogs_entry_id uuid,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    issued_by text,
    issued_name text,
    issued_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT invoices_check CHECK ((total = (subtotal + tax_total))),
    CONSTRAINT invoices_check1 CHECK ((((paid_total + credited_total) + written_off_total) <= total)),
    CONSTRAINT invoices_check2 CHECK (((status = 'DRAFT'::text) OR (status = 'DISCARDED'::text) OR (invoice_no IS NOT NULL))),
    CONSTRAINT invoices_credited_total_check CHECK ((credited_total >= (0)::numeric)),
    CONSTRAINT invoices_evat_status_check CHECK ((evat_status = ANY (ARRAY['NOT_REQUIRED'::text, 'PENDING'::text, 'SIGNED'::text, 'FAILED'::text]))),
    CONSTRAINT invoices_kind_check CHECK ((kind = ANY (ARRAY['INVOICE'::text, 'DEBIT_NOTE'::text, 'PROFORMA'::text]))),
    CONSTRAINT invoices_paid_total_check CHECK ((paid_total >= (0)::numeric)),
    CONSTRAINT invoices_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'ISSUED'::text, 'PART_PAID'::text, 'PAID'::text, 'CREDITED'::text, 'WRITTEN_OFF'::text, 'VOID'::text, 'DISCARDED'::text, 'OPEN'::text, 'CANCELLED'::text, 'EXPIRED'::text]))),
    CONSTRAINT invoices_written_off_total_check CHECK ((written_off_total >= (0)::numeric))
);


--
-- Name: budgets; Type: TABLE; Schema: budgets; Owner: -
--

CREATE TABLE budgets.budgets (
    id uuid NOT NULL,
    fiscal_year integer NOT NULL,
    name text NOT NULL,
    version integer NOT NULL,
    status text NOT NULL,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    approved_name text,
    approved_at timestamp with time zone,
    CONSTRAINT budgets_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'PENDING_APPROVAL'::text, 'APPROVED'::text])))
);


--
-- Name: lines; Type: TABLE; Schema: budgets; Owner: -
--

CREATE TABLE budgets.lines (
    budget_id uuid NOT NULL,
    account_code text NOT NULL,
    period character(7) NOT NULL,
    amount numeric(19,2) NOT NULL
);


--
-- Name: attachments; Type: TABLE; Schema: chat; Owner: -
--

CREATE TABLE chat.attachments (
    id uuid NOT NULL,
    uploaded_by text NOT NULL,
    conversation_id uuid,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    data bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT attachments_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'application/pdf'::text]))),
    CONSTRAINT attachments_size_bytes_check CHECK (((size_bytes > 0) AND (size_bytes <= 5242880)))
);


--
-- Name: conversations; Type: TABLE; Schema: chat; Owner: -
--

CREATE TABLE chat.conversations (
    id uuid NOT NULL,
    kind text NOT NULL,
    pair_key text NOT NULL,
    topic_type text,
    topic_id uuid,
    topic_ref text,
    topic_detail text,
    status text DEFAULT 'OPEN'::text NOT NULL,
    resolved_by text,
    resolved_name text,
    resolved_at timestamp with time zone,
    created_by text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    last_message_id bigint,
    last_message_at timestamp with time zone,
    CONSTRAINT conversations_check CHECK (((topic_type IS NULL) = (topic_id IS NULL))),
    CONSTRAINT conversations_kind_check CHECK ((kind = ANY (ARRAY['DESK'::text, 'RETAILER'::text, 'DIRECT'::text]))),
    CONSTRAINT conversations_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'RESOLVED'::text]))),
    CONSTRAINT conversations_topic_type_check CHECK ((topic_type = ANY (ARRAY['SLIP'::text, 'ORDER'::text])))
);


--
-- Name: messages; Type: TABLE; Schema: chat; Owner: -
--

CREATE TABLE chat.messages (
    id bigint NOT NULL,
    conversation_id uuid NOT NULL,
    client_id uuid,
    side character(1),
    sender_id text NOT NULL,
    sender_name text NOT NULL,
    kind text DEFAULT 'TEXT'::text NOT NULL,
    body text NOT NULL,
    attachment_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT messages_body_check CHECK ((char_length(body) <= 4000)),
    CONSTRAINT messages_check CHECK (((kind = 'SYSTEM'::text) OR (side IS NOT NULL))),
    CONSTRAINT messages_kind_check CHECK ((kind = ANY (ARRAY['TEXT'::text, 'SYSTEM'::text]))),
    CONSTRAINT messages_side_check CHECK ((side = ANY (ARRAY['A'::bpchar, 'B'::bpchar])))
);


--
-- Name: messages_id_seq; Type: SEQUENCE; Schema: chat; Owner: -
--

CREATE SEQUENCE chat.messages_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: messages_id_seq; Type: SEQUENCE OWNED BY; Schema: chat; Owner: -
--

ALTER SEQUENCE chat.messages_id_seq OWNED BY chat.messages.id;


--
-- Name: parties; Type: TABLE; Schema: chat; Owner: -
--

CREATE TABLE chat.parties (
    conversation_id uuid NOT NULL,
    side character(1) NOT NULL,
    party_type text NOT NULL,
    party_key text NOT NULL,
    label text NOT NULL,
    assignee_id text,
    assignee_name text,
    assigned_at timestamp with time zone,
    nudged_through bigint,
    CONSTRAINT parties_party_type_check CHECK ((party_type = ANY (ARRAY['DESK'::text, 'CUSTOMER'::text, 'USER'::text]))),
    CONSTRAINT parties_side_check CHECK ((side = ANY (ARRAY['A'::bpchar, 'B'::bpchar])))
);


--
-- Name: reads; Type: TABLE; Schema: chat; Owner: -
--

CREATE TABLE chat.reads (
    conversation_id uuid NOT NULL,
    user_id text NOT NULL,
    side character(1) NOT NULL,
    last_read_id bigint NOT NULL,
    read_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT reads_side_check CHECK ((side = ANY (ARRAY['A'::bpchar, 'B'::bpchar])))
);


--
-- Name: assignments; Type: TABLE; Schema: collections; Owner: -
--

CREATE TABLE collections.assignments (
    customer_id uuid NOT NULL,
    collector_id text NOT NULL,
    collector_name text,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: notes; Type: TABLE; Schema: collections; Owner: -
--

CREATE TABLE collections.notes (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    kind text NOT NULL,
    body text NOT NULL,
    follow_up_on date,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT notes_kind_check CHECK ((kind = ANY (ARRAY['NOTE'::text, 'CALL'::text, 'VISIT'::text, 'EMAIL'::text, 'SMS'::text])))
);


--
-- Name: promises; Type: TABLE; Schema: collections; Owner: -
--

CREATE TABLE collections.promises (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    invoice_id uuid,
    amount numeric(19,2) NOT NULL,
    promised_date date NOT NULL,
    status text NOT NULL,
    note text,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    resolved_at timestamp with time zone,
    CONSTRAINT promises_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT promises_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'KEPT'::text, 'BROKEN'::text])))
);


--
-- Name: reminder_policies; Type: TABLE; Schema: collections; Owner: -
--

CREATE TABLE collections.reminder_policies (
    id uuid NOT NULL,
    name text NOT NULL,
    days_after_due integer NOT NULL,
    channel text NOT NULL,
    message text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT reminder_policies_channel_check CHECK ((channel = ANY (ARRAY['EMAIL'::text, 'SMS'::text, 'BOTH'::text])))
);


--
-- Name: reminders; Type: TABLE; Schema: collections; Owner: -
--

CREATE TABLE collections.reminders (
    invoice_id uuid NOT NULL,
    policy_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    channel text NOT NULL,
    sent_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: events; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.events (
    id uuid NOT NULL,
    request_id uuid NOT NULL,
    step text NOT NULL,
    note text,
    actor_id text NOT NULL,
    actor_name text NOT NULL,
    at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT events_step_check CHECK ((step = ANY (ARRAY['SUBMITTED'::text, 'CHANGED'::text, 'RETURNED'::text, 'RESUBMITTED'::text, 'APPROVED'::text, 'ACTION_DONE'::text, 'EVIDENCE_FILED'::text, 'COMPLETED'::text, 'CANCELLED'::text])))
);


--
-- Name: evidence; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.evidence (
    id uuid NOT NULL,
    request_id uuid NOT NULL,
    kind text NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    sha256 text NOT NULL,
    data bytea NOT NULL,
    uploaded_by text NOT NULL,
    uploaded_name text NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT evidence_content_type_check CHECK ((content_type = ANY (ARRAY['application/pdf'::text, 'image/jpeg'::text, 'image/png'::text, 'image/webp'::text]))),
    CONSTRAINT evidence_file_name_check CHECK (((length(file_name) >= 1) AND (length(file_name) <= 120))),
    CONSTRAINT evidence_kind_check CHECK ((kind = ANY (ARRAY['MINUTES'::text, 'PHOTO'::text, 'RECEIPT'::text, 'LETTER'::text, 'REPORT'::text, 'OTHER'::text]))),
    CONSTRAINT evidence_size_bytes_check CHECK (((size_bytes >= 1) AND (size_bytes <= 5242880)))
);


--
-- Name: licence_files; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.licence_files (
    id uuid NOT NULL,
    licence_id uuid NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    sha256 text NOT NULL,
    data bytea NOT NULL,
    uploaded_by text NOT NULL,
    uploaded_name text NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    kind text DEFAULT 'EVIDENCE'::text NOT NULL,
    CONSTRAINT licence_files_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text, 'application/pdf'::text]))),
    CONSTRAINT licence_files_file_name_check CHECK (((length(file_name) >= 1) AND (length(file_name) <= 200))),
    CONSTRAINT licence_files_kind_check CHECK ((kind = ANY (ARRAY['EVIDENCE'::text, 'LEGAL'::text]))),
    CONSTRAINT licence_files_size_bytes_check CHECK (((size_bytes >= 1) AND (size_bytes <= 5242880)))
);


--
-- Name: licence_terms; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.licence_terms (
    id uuid NOT NULL,
    licence_id uuid NOT NULL,
    reference_no text,
    issued_on date,
    expires_on date,
    renewed_at timestamp with time zone NOT NULL,
    renewed_by text NOT NULL,
    renewed_name text NOT NULL,
    note text,
    CONSTRAINT licence_terms_note_check CHECK (((note IS NULL) OR (length(note) <= 500))),
    CONSTRAINT licence_terms_reference_no_check CHECK (((reference_no IS NULL) OR (length(reference_no) <= 80)))
);


--
-- Name: licence_types; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.licence_types (
    id uuid NOT NULL,
    department text NOT NULL,
    name text NOT NULL,
    authority text NOT NULL,
    purpose text,
    supporting text,
    law text,
    "position" integer NOT NULL,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT licence_types_authority_check CHECK (((length(authority) >= 2) AND (length(authority) <= 160))),
    CONSTRAINT licence_types_department_check CHECK ((department = ANY (ARRAY['HSE'::text, 'QUALITY'::text, 'PRODUCTION'::text, 'LOGISTICS'::text, 'HR'::text, 'FINANCE'::text, 'IT'::text, 'CORPORATE'::text, 'INSURANCE'::text]))),
    CONSTRAINT licence_types_law_check CHECK (((law IS NULL) OR (length(law) <= 200))),
    CONSTRAINT licence_types_name_check CHECK (((length(name) >= 2) AND (length(name) <= 160))),
    CONSTRAINT licence_types_purpose_check CHECK (((purpose IS NULL) OR (length(purpose) <= 1000))),
    CONSTRAINT licence_types_supporting_check CHECK (((supporting IS NULL) OR (length(supporting) <= 200)))
);


--
-- Name: licences; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.licences (
    id uuid NOT NULL,
    name text NOT NULL,
    authority text NOT NULL,
    law text,
    reference_no text,
    issued_on date,
    expires_on date,
    renew_days_before integer DEFAULT 60 NOT NULL,
    owner_name text,
    note text,
    active boolean DEFAULT true NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    department text,
    type_id uuid,
    about text,
    CONSTRAINT licences_about_check CHECK (((about IS NULL) OR (length(about) <= 1000))),
    CONSTRAINT licences_authority_check CHECK (((length(authority) >= 2) AND (length(authority) <= 160))),
    CONSTRAINT licences_check CHECK (((expires_on IS NULL) OR (issued_on IS NULL) OR (expires_on >= issued_on))),
    CONSTRAINT licences_department_check CHECK (((department IS NULL) OR (department = ANY (ARRAY['HSE'::text, 'QUALITY'::text, 'PRODUCTION'::text, 'LOGISTICS'::text, 'HR'::text, 'FINANCE'::text, 'IT'::text, 'CORPORATE'::text, 'INSURANCE'::text])))),
    CONSTRAINT licences_law_check CHECK ((length(law) <= 200)),
    CONSTRAINT licences_name_check CHECK (((length(name) >= 2) AND (length(name) <= 160))),
    CONSTRAINT licences_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT licences_owner_name_check CHECK ((length(owner_name) <= 120)),
    CONSTRAINT licences_reference_no_check CHECK ((length(reference_no) <= 80)),
    CONSTRAINT licences_renew_days_before_check CHECK (((renew_days_before >= 0) AND (renew_days_before <= 365)))
);


--
-- Name: pillars; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.pillars (
    pillar text NOT NULL,
    label text NOT NULL,
    weight_pct integer NOT NULL,
    "position" integer NOT NULL,
    approver_id text,
    approver_name text,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone,
    description text,
    active boolean DEFAULT true NOT NULL,
    CONSTRAINT pillars_check CHECK (((approver_id IS NULL) = (approver_name IS NULL))),
    CONSTRAINT pillars_description_check CHECK (((description IS NULL) OR (length(description) <= 500))),
    CONSTRAINT pillars_label_check CHECK (((length(label) >= 2) AND (length(label) <= 80))),
    CONSTRAINT pillars_pillar_check CHECK ((pillar ~ '^[A-Z][A-Z0-9_]{1,39}$'::text)),
    CONSTRAINT pillars_weight_pct_check CHECK (((weight_pct >= 1) AND (weight_pct <= 100)))
);


--
-- Name: requests; Type: TABLE; Schema: compliance; Owner: -
--

CREATE TABLE compliance.requests (
    id uuid NOT NULL,
    request_no text NOT NULL,
    pillar text NOT NULL,
    trigger text NOT NULL,
    title text NOT NULL,
    details text NOT NULL,
    owner_id text NOT NULL,
    owner_name text NOT NULL,
    approver_id text,
    approver_name text,
    due_on date NOT NULL,
    status text DEFAULT 'AWAITING_APPROVAL'::text NOT NULL,
    licence_id uuid,
    return_reason text,
    approved_at timestamp with time zone,
    approval_note text,
    action_note text,
    action_at timestamp with time zone,
    completed_at timestamp with time zone,
    completed_by text,
    completed_name text,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    done_on date,
    CONSTRAINT requests_approver_check CHECK ((((approver_id IS NULL) = (approver_name IS NULL)) AND ((approver_id IS NOT NULL) OR (done_on IS NOT NULL)))),
    CONSTRAINT requests_check CHECK (((approver_id IS NULL) OR ((approver_id <> created_by) AND (approver_id <> owner_id)))),
    CONSTRAINT requests_check1 CHECK (((status <> 'RETURNED'::text) OR (return_reason IS NOT NULL))),
    CONSTRAINT requests_check2 CHECK (((status <> ALL (ARRAY['IN_PROGRESS'::text, 'EVIDENCE_NEEDED'::text, 'COMPLETED'::text])) OR (approved_at IS NOT NULL) OR (done_on IS NOT NULL))),
    CONSTRAINT requests_check3 CHECK (((status <> ALL (ARRAY['EVIDENCE_NEEDED'::text, 'COMPLETED'::text])) OR ((action_note IS NOT NULL) AND (action_at IS NOT NULL)))),
    CONSTRAINT requests_check4 CHECK (((status <> 'COMPLETED'::text) OR ((completed_at IS NOT NULL) AND (completed_by IS NOT NULL)))),
    CONSTRAINT requests_check5 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT requests_details_check CHECK (((length(details) >= 5) AND (length(details) <= 4000))),
    CONSTRAINT requests_done_check CHECK (((done_on IS NULL) OR (status = ANY (ARRAY['EVIDENCE_NEEDED'::text, 'COMPLETED'::text, 'CANCELLED'::text])))),
    CONSTRAINT requests_status_check CHECK ((status = ANY (ARRAY['AWAITING_APPROVAL'::text, 'RETURNED'::text, 'IN_PROGRESS'::text, 'EVIDENCE_NEEDED'::text, 'COMPLETED'::text, 'CANCELLED'::text]))),
    CONSTRAINT requests_title_check CHECK (((length(title) >= 3) AND (length(title) <= 200))),
    CONSTRAINT requests_trigger_check CHECK ((trigger = ANY (ARRAY['ALERT'::text, 'PLAN'::text, 'REQUEST'::text, 'ISSUE'::text])))
);


--
-- Name: cogs_lines; Type: TABLE; Schema: costing; Owner: -
--

CREATE TABLE costing.cogs_lines (
    id uuid NOT NULL,
    kind text NOT NULL,
    on_date date NOT NULL,
    invoice_id uuid NOT NULL,
    invoice_no text,
    customer_id uuid NOT NULL,
    credit_note_id uuid,
    sku text NOT NULL,
    tonnes numeric(14,3) NOT NULL,
    quantity numeric(14,3),
    uom text,
    cost_per_tonne numeric(14,4) NOT NULL,
    standard_cost_per_tonne numeric(14,2),
    amount numeric(16,2) NOT NULL,
    method text NOT NULL,
    entry_id uuid,
    reversed boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT cogs_lines_amount_check CHECK ((amount >= (0)::numeric)),
    CONSTRAINT cogs_lines_check CHECK (((kind <> 'RETURN'::text) OR (credit_note_id IS NOT NULL))),
    CONSTRAINT cogs_lines_cost_per_tonne_check CHECK ((cost_per_tonne >= (0)::numeric)),
    CONSTRAINT cogs_lines_kind_check CHECK ((kind = ANY (ARRAY['SALE'::text, 'RETURN'::text]))),
    CONSTRAINT cogs_lines_method_check CHECK ((method = ANY (ARRAY['WEIGHTED_AVERAGE'::text, 'STANDARD'::text, 'INVOICE'::text]))),
    CONSTRAINT cogs_lines_tonnes_check CHECK ((tonnes > (0)::numeric))
);


--
-- Name: cogs_postings; Type: TABLE; Schema: costing; Owner: -
--

CREATE TABLE costing.cogs_postings (
    invoice_id uuid NOT NULL,
    invoice_no text,
    customer_id uuid,
    entry_id uuid,
    reversed_entry_id uuid,
    tonnes numeric(19,3) DEFAULT 0 NOT NULL,
    amount numeric(19,2) DEFAULT 0 NOT NULL,
    missing_costs text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: production_inputs; Type: TABLE; Schema: costing; Owner: -
--

CREATE TABLE costing.production_inputs (
    id uuid NOT NULL,
    period character(7) NOT NULL,
    sku text NOT NULL,
    input_type text NOT NULL,
    description text,
    quantity numeric(19,3),
    uom text,
    amount numeric(19,2) NOT NULL,
    source_ref text NOT NULL,
    created_by text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT production_inputs_input_type_check CHECK ((input_type = ANY (ARRAY['MATERIAL'::text, 'ENERGY'::text, 'PACKAGING'::text, 'LABOUR'::text, 'OVERHEAD'::text])))
);


--
-- Name: production_output; Type: TABLE; Schema: costing; Owner: -
--

CREATE TABLE costing.production_output (
    period character(7) NOT NULL,
    sku text NOT NULL,
    tonnes numeric(19,3) NOT NULL,
    source_ref text,
    entry_id uuid,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    overhead_in_cost boolean DEFAULT false NOT NULL,
    CONSTRAINT production_output_tonnes_check CHECK ((tonnes > (0)::numeric))
);


--
-- Name: standard_costs; Type: TABLE; Schema: costing; Owner: -
--

CREATE TABLE costing.standard_costs (
    id uuid NOT NULL,
    period character(7) NOT NULL,
    sku text NOT NULL,
    tonnes numeric(19,3) NOT NULL,
    total_cost numeric(19,2) NOT NULL,
    cost_per_tonne numeric(19,2) NOT NULL,
    components jsonb NOT NULL,
    computed_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: checks; Type: TABLE; Schema: creditcontrol; Owner: -
--

CREATE TABLE creditcontrol.checks (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    order_ref text,
    amount numeric(19,2) NOT NULL,
    decision text NOT NULL,
    reasons text,
    credit_limit numeric(19,2),
    exposure numeric(19,2),
    available numeric(19,2),
    reservation_id uuid,
    requested_by text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT checks_decision_check CHECK ((decision = ANY (ARRAY['APPROVED'::text, 'HOLD'::text, 'REJECTED'::text])))
);


--
-- Name: hold_releases; Type: TABLE; Schema: creditcontrol; Owner: -
--

CREATE TABLE creditcontrol.hold_releases (
    id uuid NOT NULL,
    hold_id uuid NOT NULL,
    reason text NOT NULL,
    status text DEFAULT 'REQUESTED'::text NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: holds; Type: TABLE; Schema: creditcontrol; Owner: -
--

CREATE TABLE creditcontrol.holds (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    reason text NOT NULL,
    note text,
    active boolean DEFAULT true NOT NULL,
    placed_by text,
    placed_name text,
    placed_at timestamp with time zone DEFAULT now() NOT NULL,
    released_by text,
    released_name text,
    released_at timestamp with time zone,
    release_note text,
    CONSTRAINT holds_reason_check CHECK ((reason = ANY (ARRAY['MANUAL'::text, 'OVERDUE'::text, 'OVER_LIMIT'::text])))
);


--
-- Name: overrides; Type: TABLE; Schema: creditcontrol; Owner: -
--

CREATE TABLE creditcontrol.overrides (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    order_ref text,
    amount numeric(19,2) NOT NULL,
    reason text NOT NULL,
    valid_hours integer DEFAULT 24 NOT NULL,
    status text NOT NULL,
    valid_until timestamp with time zone,
    approval_request_id uuid,
    requested_by text,
    requested_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_name text,
    decided_at timestamp with time zone,
    used_at timestamp with time zone,
    CONSTRAINT overrides_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT overrides_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'APPROVED'::text, 'REJECTED'::text, 'CANCELLED'::text, 'USED'::text])))
);


--
-- Name: reservations; Type: TABLE; Schema: creditcontrol; Owner: -
--

CREATE TABLE creditcontrol.reservations (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    order_ref text,
    amount numeric(19,2) NOT NULL,
    remaining numeric(19,2) NOT NULL,
    status text NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    created_by text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    consumed_at timestamp with time zone,
    funding text NOT NULL,
    released_at timestamp with time zone,
    release_reason text,
    CONSTRAINT reservations_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT reservations_funding_check CHECK ((funding = ANY (ARRAY['CREDIT'::text, 'DEPOSIT'::text]))),
    CONSTRAINT reservations_remaining_check CHECK ((remaining >= (0)::numeric)),
    CONSTRAINT reservations_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'CONSUMED'::text, 'RELEASED'::text, 'EXPIRED'::text])))
);


--
-- Name: contacts; Type: TABLE; Schema: customers; Owner: -
--

CREATE TABLE customers.contacts (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    name text NOT NULL,
    role text,
    email text,
    phone text,
    receives_statements boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: customers; Type: TABLE; Schema: customers; Owner: -
--

CREATE TABLE customers.customers (
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    tin text,
    segment text NOT NULL,
    account_type text NOT NULL,
    terms_days integer DEFAULT 30 NOT NULL,
    credit_limit numeric(19,2) DEFAULT 0 NOT NULL,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    billing_policy text DEFAULT 'ORDER_ELSE_DAILY'::text NOT NULL,
    price_list_id uuid,
    vat_registered boolean DEFAULT false NOT NULL,
    wht_agent boolean DEFAULT false NOT NULL,
    vat_withholding_agent boolean DEFAULT false NOT NULL,
    email text,
    phone text,
    address text,
    region text,
    external_ref text,
    wallet_low_threshold numeric(19,2) DEFAULT 20000 NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    category text NOT NULL,
    trade_name text,
    gps_address text,
    tax_class text DEFAULT 'STANDARD'::text NOT NULL,
    approval_request_id uuid,
    submitted_by_name text,
    submitted_at timestamp with time zone,
    approved_by_name text,
    approved_at timestamp with time zone,
    CONSTRAINT customers_account_type_check CHECK ((account_type = ANY (ARRAY['ACCOUNT'::text, 'CASH'::text, 'PREPAID'::text]))),
    CONSTRAINT customers_billing_policy_check CHECK ((billing_policy = ANY (ARRAY['PER_DELIVERY'::text, 'PER_ORDER'::text, 'ORDER_ELSE_DAILY'::text, 'DAILY'::text, 'WEEKLY'::text, 'MONTHLY'::text]))),
    CONSTRAINT customers_category_check CHECK ((category = ANY (ARRAY['DISTRIBUTOR'::text, 'WHOLESALER'::text, 'RETAILER'::text, 'CONSTRUCTION'::text, 'REAL_ESTATE'::text, 'FACTORY'::text, 'NGO'::text, 'GOVERNMENT'::text, 'INDIVIDUAL'::text]))),
    CONSTRAINT customers_credit_limit_check CHECK ((credit_limit >= (0)::numeric)),
    CONSTRAINT customers_segment_check CHECK ((segment = ANY (ARRAY['DISTRIBUTOR'::text, 'RETAILER'::text, 'CONTRACTOR'::text, 'INSTITUTION'::text, 'WALK_IN'::text]))),
    CONSTRAINT customers_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'ACTIVE'::text, 'BLOCKED'::text, 'CLOSED'::text]))),
    CONSTRAINT customers_tax_class_check CHECK ((tax_class = ANY (ARRAY['STANDARD'::text, 'EXEMPT'::text, 'ZERO_RATED'::text]))),
    CONSTRAINT customers_terms_days_check CHECK (((terms_days >= 0) AND (terms_days <= 365))),
    CONSTRAINT customers_wht_category_check CHECK (((NOT wht_agent) OR (category = ANY (ARRAY['CONSTRUCTION'::text, 'REAL_ESTATE'::text, 'FACTORY'::text, 'NGO'::text, 'GOVERNMENT'::text]))))
);


--
-- Name: documents; Type: TABLE; Schema: documents; Owner: -
--

CREATE TABLE documents.documents (
    id uuid NOT NULL,
    doc_type text NOT NULL,
    subject_id uuid NOT NULL,
    doc_no text NOT NULL,
    version integer DEFAULT 1 NOT NULL,
    storage_key text NOT NULL,
    sha256 character(64) NOT NULL,
    size_bytes bigint NOT NULL,
    content_type text DEFAULT 'application/pdf'::text NOT NULL,
    customer_id uuid,
    verify_token character(32),
    verification jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    layout smallint DEFAULT 1 NOT NULL
);


--
-- Name: appointment_trips; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.appointment_trips (
    id uuid NOT NULL,
    appointment_id uuid NOT NULL,
    trip_no integer NOT NULL,
    status text NOT NULL,
    departed_at timestamp with time zone,
    loaded_at timestamp with time zone,
    waybill_no text,
    waybill_tonnes numeric(10,3),
    returned_at timestamp with time zone,
    ticket_no text,
    note text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT appointment_trips_check CHECK (((status <> 'IN'::text) OR (returned_at IS NOT NULL))),
    CONSTRAINT appointment_trips_status_check CHECK ((status = ANY (ARRAY['OUT'::text, 'LOADED'::text, 'IN'::text, 'ABANDONED'::text]))),
    CONSTRAINT appointment_trips_trip_no_check CHECK (((trip_no >= 1) AND (trip_no <= 60))),
    CONSTRAINT appointment_trips_waybill_tonnes_check CHECK ((waybill_tonnes > (0)::numeric))
);


--
-- Name: appointments; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.appointments (
    id uuid NOT NULL,
    appt_no text NOT NULL,
    purpose text NOT NULL,
    vehicle_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    depart_at timestamp with time zone NOT NULL,
    return_by timestamp with time zone NOT NULL,
    status text DEFAULT 'SCHEDULED'::text NOT NULL,
    supplier_id uuid,
    supplier_name text,
    item_code text,
    expected_tonnes numeric(10,3),
    pickup_location text,
    order_id uuid,
    order_no text,
    customer_name text,
    destination text,
    note text,
    trip_ref text,
    departed_at timestamp with time zone,
    returned_at timestamp with time zone,
    completed_at timestamp with time zone,
    cancelled_at timestamp with time zone,
    cancel_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    outbound_token text DEFAULT encode(public.gen_random_bytes(16), 'hex'::text) NOT NULL,
    inbound_token text DEFAULT encode(public.gen_random_bytes(16), 'hex'::text) NOT NULL,
    outbound_used_at timestamp with time zone,
    inbound_used_at timestamp with time zone,
    replaces_id uuid,
    replaced_at timestamp with time zone,
    place_id uuid,
    trips_planned integer DEFAULT 1 NOT NULL,
    trips_done integer DEFAULT 0 NOT NULL,
    discharge_id uuid,
    discharge_no text,
    finished_note text,
    delivered_at timestamp with time zone,
    delivered_lat numeric(9,6),
    delivered_lng numeric(9,6),
    received_by text,
    receiver_phone text,
    delivery_note text,
    bulk_id uuid,
    bulk_no text,
    disposal_id uuid,
    disposal_no text,
    CONSTRAINT appointments_check CHECK ((return_by > depart_at)),
    CONSTRAINT appointments_check1 CHECK (((purpose <> 'RAW_MATERIAL_PICKUP'::text) OR ((supplier_name IS NOT NULL) AND (item_code IS NOT NULL) AND (expected_tonnes IS NOT NULL)))),
    CONSTRAINT appointments_check2 CHECK (((purpose <> 'FINISHED_PRODUCT_DELIVERY'::text) OR ((order_id IS NOT NULL) AND (order_no IS NOT NULL)))),
    CONSTRAINT appointments_check3 CHECK (((purpose <> 'OTHER'::text) OR (note IS NOT NULL))),
    CONSTRAINT appointments_check4 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT appointments_check5 CHECK (((status <> ALL (ARRAY['DEPARTED'::text, 'RETURNED'::text, 'COMPLETED'::text])) OR (departed_at IS NOT NULL))),
    CONSTRAINT appointments_delivered CHECK (((delivered_at IS NULL) OR (received_by IS NOT NULL))),
    CONSTRAINT appointments_dumping_check CHECK (((purpose <> 'RAW_MATERIAL_DUMPING'::text) OR ((disposal_id IS NOT NULL) AND (item_code IS NOT NULL) AND (expected_tonnes IS NOT NULL)))),
    CONSTRAINT appointments_expected_tonnes_check CHECK ((expected_tonnes > (0)::numeric)),
    CONSTRAINT appointments_multi_trip CHECK (((trips_planned = 1) OR (purpose = 'RAW_MATERIAL_PICKUP'::text))),
    CONSTRAINT appointments_purpose_check CHECK ((purpose = ANY (ARRAY['RAW_MATERIAL_PICKUP'::text, 'FINISHED_PRODUCT_DELIVERY'::text, 'RAW_MATERIAL_DUMPING'::text, 'OTHER'::text]))),
    CONSTRAINT appointments_replaced_at CHECK (((status <> 'REPLACED'::text) OR (replaced_at IS NOT NULL))),
    CONSTRAINT appointments_status_check CHECK ((status = ANY (ARRAY['SCHEDULED'::text, 'DEPARTED'::text, 'BETWEEN_TRIPS'::text, 'RETURNED'::text, 'COMPLETED'::text, 'CANCELLED'::text, 'REPLACED'::text]))),
    CONSTRAINT appointments_trips_done CHECK ((trips_done <= trips_planned)),
    CONSTRAINT appointments_trips_done_check CHECK ((trips_done >= 0)),
    CONSTRAINT appointments_trips_planned_check CHECK (((trips_planned >= 1) AND (trips_planned <= 60)))
);


--
-- Name: breakdowns; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.breakdowns (
    id uuid NOT NULL,
    breakdown_no text NOT NULL,
    vehicle_id uuid NOT NULL,
    appointment_id uuid,
    occurred_at timestamp with time zone NOT NULL,
    location text NOT NULL,
    description text NOT NULL,
    odometer_km integer,
    status text DEFAULT 'OPEN'::text NOT NULL,
    relief_appointment_id uuid,
    resolution text,
    repair_cost numeric(14,2),
    returned_status text,
    resolved_at timestamp with time zone,
    resolved_by text,
    resolved_name text,
    reported_by text NOT NULL,
    reported_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    kind text DEFAULT 'BREAKDOWN'::text NOT NULL,
    CONSTRAINT breakdowns_check CHECK (((status <> 'RESOLVED'::text) OR ((resolution IS NOT NULL) AND (resolved_at IS NOT NULL) AND (returned_status IS NOT NULL)))),
    CONSTRAINT breakdowns_description_check CHECK (((length(description) >= 3) AND (length(description) <= 1000))),
    CONSTRAINT breakdowns_kind_check CHECK ((kind = ANY (ARRAY['BREAKDOWN'::text, 'ACCIDENT'::text, 'TYRE'::text, 'OTHER'::text]))),
    CONSTRAINT breakdowns_location_check CHECK (((length(location) >= 2) AND (length(location) <= 200))),
    CONSTRAINT breakdowns_odometer_km_check CHECK ((odometer_km >= 0)),
    CONSTRAINT breakdowns_repair_cost_check CHECK ((repair_cost >= (0)::numeric)),
    CONSTRAINT breakdowns_returned_status_check CHECK ((returned_status = ANY (ARRAY['AVAILABLE'::text, 'MAINTENANCE'::text, 'RETIRED'::text]))),
    CONSTRAINT breakdowns_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'RESOLVED'::text])))
);


--
-- Name: bulk_bookings; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.bulk_bookings (
    id uuid NOT NULL,
    bulk_no text NOT NULL,
    purpose text NOT NULL,
    discharge_id uuid,
    discharge_no text,
    order_id uuid,
    order_no text,
    customer_name text,
    supplier_id uuid,
    supplier_name text,
    item_code text,
    item_name text,
    trucks integer NOT NULL,
    loads_per_truck integer NOT NULL,
    depart_at timestamp with time zone NOT NULL,
    return_by timestamp with time zone NOT NULL,
    note text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT bulk_bookings_check CHECK ((return_by > depart_at)),
    CONSTRAINT bulk_bookings_check1 CHECK ((((purpose = 'RAW_MATERIAL_PICKUP'::text) AND (discharge_id IS NOT NULL) AND (order_id IS NULL)) OR ((purpose = 'FINISHED_PRODUCT_DELIVERY'::text) AND (order_id IS NOT NULL) AND (discharge_id IS NULL) AND (loads_per_truck = 1)))),
    CONSTRAINT bulk_bookings_loads_per_truck_check CHECK (((loads_per_truck >= 1) AND (loads_per_truck <= 60))),
    CONSTRAINT bulk_bookings_purpose_check CHECK ((purpose = ANY (ARRAY['RAW_MATERIAL_PICKUP'::text, 'FINISHED_PRODUCT_DELIVERY'::text]))),
    CONSTRAINT bulk_bookings_trucks_check CHECK (((trucks >= 1) AND (trucks <= 60)))
);


--
-- Name: delivery_photos; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.delivery_photos (
    appointment_id uuid NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT delivery_photos_bytes_check CHECK ((octet_length(bytes) <= 5242880)),
    CONSTRAINT delivery_photos_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text])))
);


--
-- Name: driver_events; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.driver_events (
    id uuid NOT NULL,
    driver_id uuid NOT NULL,
    kind text NOT NULL,
    happened_on date NOT NULL,
    title text NOT NULL,
    detail text,
    appointment_id uuid,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT driver_events_kind_check CHECK ((kind = ANY (ARRAY['INCIDENT'::text, 'WARNING'::text, 'TRAINING'::text, 'COMMENDATION'::text, 'LICENCE'::text, 'MEDICAL'::text, 'STATUS'::text, 'NOTE'::text]))),
    CONSTRAINT driver_events_title_check CHECK (((length(title) >= 3) AND (length(title) <= 200)))
);


--
-- Name: drivers; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.drivers (
    id uuid NOT NULL,
    name text NOT NULL,
    phone text,
    licence_no text NOT NULL,
    licence_class text,
    licence_until date NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    staff_no text,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    status_reason text,
    status_until date,
    user_id text,
    user_name text,
    national_id text,
    address text,
    emergency_name text,
    emergency_phone text,
    hired_on date,
    medical_until date,
    default_vehicle_id uuid,
    notes text,
    active boolean GENERATED ALWAYS AS ((status = 'ACTIVE'::text)) STORED,
    CONSTRAINT drivers_licence_no_check CHECK (((length(licence_no) >= 3) AND (length(licence_no) <= 40))),
    CONSTRAINT drivers_name_check CHECK (((length(name) >= 2) AND (length(name) <= 120))),
    CONSTRAINT drivers_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'ON_LEAVE'::text, 'SUSPENDED'::text, 'LEFT'::text]))),
    CONSTRAINT drivers_status_reason CHECK (((status = ANY (ARRAY['ACTIVE'::text, 'LEFT'::text])) OR (status_reason IS NOT NULL)))
);


--
-- Name: fuel_photos; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.fuel_photos (
    request_id uuid NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT fuel_photos_bytes_check CHECK (((octet_length(bytes) >= 1) AND (octet_length(bytes) <= 5242880))),
    CONSTRAINT fuel_photos_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text])))
);


--
-- Name: fuel_requests; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.fuel_requests (
    id uuid NOT NULL,
    request_no text NOT NULL,
    vehicle_id uuid NOT NULL,
    driver_id uuid,
    appointment_id uuid,
    fuel_type text NOT NULL,
    litres numeric(7,1) NOT NULL,
    odometer_km integer NOT NULL,
    reason text NOT NULL,
    station text,
    status text DEFAULT 'PENDING'::text NOT NULL,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    approved_litres numeric(7,1),
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    issued_litres numeric(7,1),
    price_per_litre numeric(8,3),
    amount numeric(14,2),
    receipt_no text,
    issued_odometer_km integer,
    issued_by text,
    issued_name text,
    issued_at timestamp with time zone,
    issue_note text,
    cancelled_by text,
    cancelled_at timestamp with time zone,
    cancel_reason text,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT fuel_requests_amount_check CHECK ((amount >= (0)::numeric)),
    CONSTRAINT fuel_requests_approved_litres_check CHECK ((approved_litres > (0)::numeric)),
    CONSTRAINT fuel_requests_check CHECK (((decided_by IS NULL) OR (decided_by <> requested_by))),
    CONSTRAINT fuel_requests_check1 CHECK (((status <> ALL (ARRAY['APPROVED'::text, 'ISSUED'::text])) OR ((approved_litres IS NOT NULL) AND (decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT fuel_requests_check2 CHECK (((status <> 'REJECTED'::text) OR ((decided_by IS NOT NULL) AND (decision_note IS NOT NULL)))),
    CONSTRAINT fuel_requests_check3 CHECK (((status <> 'ISSUED'::text) OR ((issued_litres IS NOT NULL) AND (issued_by IS NOT NULL) AND (issued_at IS NOT NULL) AND (issued_litres <= approved_litres)))),
    CONSTRAINT fuel_requests_check4 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT fuel_requests_fuel_type_check CHECK ((fuel_type = ANY (ARRAY['DIESEL'::text, 'PETROL'::text]))),
    CONSTRAINT fuel_requests_issued_litres_check CHECK ((issued_litres > (0)::numeric)),
    CONSTRAINT fuel_requests_issued_odometer_km_check CHECK ((issued_odometer_km >= 0)),
    CONSTRAINT fuel_requests_litres_check CHECK (((litres > (0)::numeric) AND (litres <= (2000)::numeric))),
    CONSTRAINT fuel_requests_odometer_km_check CHECK ((odometer_km >= 0)),
    CONSTRAINT fuel_requests_price_per_litre_check CHECK ((price_per_litre > (0)::numeric)),
    CONSTRAINT fuel_requests_reason_check CHECK (((length(reason) >= 3) AND (length(reason) <= 500))),
    CONSTRAINT fuel_requests_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text, 'ISSUED'::text, 'CANCELLED'::text])))
);


--
-- Name: incident_photos; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.incident_photos (
    id uuid NOT NULL,
    breakdown_id uuid NOT NULL,
    seq smallint NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT incident_photos_bytes_check CHECK (((octet_length(bytes) >= 1) AND (octet_length(bytes) <= 3145728))),
    CONSTRAINT incident_photos_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text]))),
    CONSTRAINT incident_photos_seq_check CHECK (((seq >= 1) AND (seq <= 3)))
);


--
-- Name: places; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.places (
    id uuid NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    lat numeric(9,6) NOT NULL,
    lng numeric(9,6) NOT NULL,
    address text,
    active boolean DEFAULT true NOT NULL,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT places_kind_check CHECK ((kind = ANY (ARRAY['PLANT'::text, 'PORT'::text, 'QUARRY'::text, 'SUPPLIER'::text, 'CUSTOMER'::text, 'DEPOT'::text, 'FUEL_STATION'::text, 'OTHER'::text]))),
    CONSTRAINT places_lat_check CHECK (((lat >= ('-90'::integer)::numeric) AND (lat <= (90)::numeric))),
    CONSTRAINT places_lng_check CHECK (((lng >= ('-180'::integer)::numeric) AND (lng <= (180)::numeric))),
    CONSTRAINT places_name_check CHECK (((length(name) >= 2) AND (length(name) <= 120)))
);


--
-- Name: positions; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.positions (
    id bigint NOT NULL,
    appointment_id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    driver_id uuid NOT NULL,
    lat numeric(9,6) NOT NULL,
    lng numeric(9,6) NOT NULL,
    accuracy_m numeric(8,1),
    speed_kmh numeric(6,1),
    heading numeric(5,1),
    off_route_m integer,
    recorded_at timestamp with time zone NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT positions_accuracy_m_check CHECK ((accuracy_m >= (0)::numeric)),
    CONSTRAINT positions_heading_check CHECK (((heading >= (0)::numeric) AND (heading < (360)::numeric))),
    CONSTRAINT positions_lat_check CHECK (((lat >= ('-90'::integer)::numeric) AND (lat <= (90)::numeric))),
    CONSTRAINT positions_lng_check CHECK (((lng >= ('-180'::integer)::numeric) AND (lng <= (180)::numeric))),
    CONSTRAINT positions_off_route_m_check CHECK ((off_route_m >= 0)),
    CONSTRAINT positions_speed_kmh_check CHECK ((speed_kmh >= (0)::numeric))
);


--
-- Name: positions_id_seq; Type: SEQUENCE; Schema: fleet; Owner: -
--

CREATE SEQUENCE fleet.positions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: positions_id_seq; Type: SEQUENCE OWNED BY; Schema: fleet; Owner: -
--

ALTER SEQUENCE fleet.positions_id_seq OWNED BY fleet.positions.id;


--
-- Name: routes; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.routes (
    id uuid NOT NULL,
    route_no text NOT NULL,
    name text NOT NULL,
    origin_id uuid NOT NULL,
    destination_id uuid NOT NULL,
    via jsonb DEFAULT '[]'::jsonb NOT NULL,
    path jsonb NOT NULL,
    source text NOT NULL,
    distance_km numeric(8,2) NOT NULL,
    duration_min integer NOT NULL,
    notes text,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT routes_check CHECK ((origin_id <> destination_id)),
    CONSTRAINT routes_distance_km_check CHECK ((distance_km > (0)::numeric)),
    CONSTRAINT routes_duration_min_check CHECK ((duration_min > 0)),
    CONSTRAINT routes_name_check CHECK (((length(name) >= 3) AND (length(name) <= 120))),
    CONSTRAINT routes_path_check CHECK (((jsonb_typeof(path) = 'array'::text) AND (jsonb_array_length(path) >= 2))),
    CONSTRAINT routes_source_check CHECK ((source = ANY (ARRAY['ROAD'::text, 'DRAWN'::text]))),
    CONSTRAINT routes_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'RETIRED'::text])))
);


--
-- Name: service_records; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.service_records (
    id uuid NOT NULL,
    vehicle_id uuid NOT NULL,
    kind text NOT NULL,
    done_on date NOT NULL,
    odometer_km integer,
    workshop text,
    cost numeric(14,2),
    description text NOT NULL,
    next_due_on date,
    breakdown_id uuid,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT service_records_check CHECK (((next_due_on IS NULL) OR (next_due_on > done_on))),
    CONSTRAINT service_records_cost_check CHECK ((cost >= (0)::numeric)),
    CONSTRAINT service_records_description_check CHECK (((length(description) >= 3) AND (length(description) <= 1000))),
    CONSTRAINT service_records_kind_check CHECK ((kind = ANY (ARRAY['SERVICE'::text, 'REPAIR'::text, 'TYRES'::text, 'INSPECTION'::text, 'OTHER'::text]))),
    CONSTRAINT service_records_odometer_km_check CHECK ((odometer_km >= 0))
);


--
-- Name: trip_events; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.trip_events (
    id uuid NOT NULL,
    appointment_id uuid NOT NULL,
    kind text NOT NULL,
    at timestamp with time zone NOT NULL,
    lat numeric(9,6),
    lng numeric(9,6),
    detail text,
    actor_id text,
    actor_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT trip_events_kind_check CHECK ((kind = ANY (ARRAY['ROUTE_PROPOSED'::text, 'ROUTE_APPROVED'::text, 'ROUTE_REJECTED'::text, 'ROUTE_WITHDRAWN'::text, 'TRACKING_STARTED'::text, 'OFF_ROUTE'::text, 'BACK_ON_ROUTE'::text, 'LOADED'::text, 'DELIVERED'::text, 'ERRAND_DONE'::text, 'TRIP_OUT'::text, 'TRIP_IN'::text, 'FINISHED'::text, 'LEFT_WITHOUT_ROUTE'::text, 'FUEL'::text, 'BREAKDOWN'::text, 'NOTE'::text, 'TRUCK_CHANGED'::text])))
);


--
-- Name: trip_routes; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.trip_routes (
    id uuid NOT NULL,
    appointment_id uuid NOT NULL,
    route_id uuid,
    name text NOT NULL,
    path jsonb NOT NULL,
    distance_km numeric(8,2) NOT NULL,
    duration_min integer NOT NULL,
    source text NOT NULL,
    status text DEFAULT 'PROPOSED'::text NOT NULL,
    proposed_by text NOT NULL,
    proposed_name text NOT NULL,
    proposed_at timestamp with time zone DEFAULT now() NOT NULL,
    proposer_note text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    CONSTRAINT trip_routes_check CHECK (((status = ANY (ARRAY['PROPOSED'::text, 'WITHDRAWN'::text])) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT trip_routes_check1 CHECK (((status <> 'REJECTED'::text) OR (decision_note IS NOT NULL))),
    CONSTRAINT trip_routes_check2 CHECK (((decided_by IS NULL) OR (decided_by <> proposed_by))),
    CONSTRAINT trip_routes_distance_km_check CHECK ((distance_km > (0)::numeric)),
    CONSTRAINT trip_routes_duration_min_check CHECK ((duration_min > 0)),
    CONSTRAINT trip_routes_name_check CHECK (((length(name) >= 2) AND (length(name) <= 160))),
    CONSTRAINT trip_routes_path_check CHECK (((jsonb_typeof(path) = 'array'::text) AND (jsonb_array_length(path) >= 2))),
    CONSTRAINT trip_routes_source_check CHECK ((source = ANY (ARRAY['LIBRARY'::text, 'ROAD'::text, 'DRAWN'::text]))),
    CONSTRAINT trip_routes_status_check CHECK ((status = ANY (ARRAY['PROPOSED'::text, 'APPROVED'::text, 'REJECTED'::text, 'WITHDRAWN'::text])))
);


--
-- Name: trip_tracking; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.trip_tracking (
    appointment_id uuid NOT NULL,
    started_at timestamp with time zone NOT NULL,
    last_lat numeric(9,6),
    last_lng numeric(9,6),
    last_accuracy_m numeric(8,1),
    last_speed_kmh numeric(6,1),
    last_heading numeric(5,1),
    last_seen_at timestamp with time zone,
    points integer DEFAULT 0 NOT NULL,
    distance_km numeric(9,3) DEFAULT 0 NOT NULL,
    off_route_m integer,
    off_route_since timestamp with time zone,
    device text
);


--
-- Name: truck_changes; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.truck_changes (
    id uuid NOT NULL,
    appointment_id uuid NOT NULL,
    from_vehicle_id uuid NOT NULL,
    to_vehicle_id uuid NOT NULL,
    from_reg text NOT NULL,
    to_reg text NOT NULL,
    from_driver text NOT NULL,
    to_driver text NOT NULL,
    reason text NOT NULL,
    changed_by text NOT NULL,
    changed_name text NOT NULL,
    changed_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT truck_changes_reason_check CHECK (((length(reason) >= 3) AND (length(reason) <= 300)))
);


--
-- Name: vehicles; Type: TABLE; Schema: fleet; Owner: -
--

CREATE TABLE fleet.vehicles (
    id uuid NOT NULL,
    fleet_no text NOT NULL,
    reg_no text NOT NULL,
    reg_key text GENERATED ALWAYS AS (upper(regexp_replace(reg_no, '[\s-]'::text, ''::text, 'g'::text))) STORED,
    kind text NOT NULL,
    make_model text,
    capacity_t numeric(8,2) NOT NULL,
    status text DEFAULT 'AVAILABLE'::text NOT NULL,
    roadworthy_until date,
    insurance_until date,
    stored_tare_kg numeric(12,1),
    stored_tare_at timestamp with time zone,
    notes text,
    version integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    fuel_type text DEFAULT 'DIESEL'::text NOT NULL,
    tank_litres numeric(6,1),
    odometer_km integer,
    odometer_at timestamp with time zone,
    hold_reason text,
    held_at timestamp with time zone,
    held_by text,
    held_name text,
    CONSTRAINT vehicles_capacity_t_check CHECK (((capacity_t > (0)::numeric) AND (capacity_t <= (100)::numeric))),
    CONSTRAINT vehicles_fuel_type_check CHECK ((fuel_type = ANY (ARRAY['DIESEL'::text, 'PETROL'::text]))),
    CONSTRAINT vehicles_hold_check CHECK (((status <> 'ON_HOLD'::text) OR ((hold_reason IS NOT NULL) AND (held_at IS NOT NULL)))),
    CONSTRAINT vehicles_hold_reason_check CHECK (((hold_reason IS NULL) OR ((length(hold_reason) >= 3) AND (length(hold_reason) <= 300)))),
    CONSTRAINT vehicles_kind_check CHECK ((kind = ANY (ARRAY['TIPPER'::text, 'FLATBED'::text, 'TANKER'::text]))),
    CONSTRAINT vehicles_odometer_km_check CHECK ((odometer_km >= 0)),
    CONSTRAINT vehicles_reg_no_check CHECK (((length(reg_no) >= 3) AND (length(reg_no) <= 20))),
    CONSTRAINT vehicles_status_check CHECK ((status = ANY (ARRAY['AVAILABLE'::text, 'MAINTENANCE'::text, 'BROKEN_DOWN'::text, 'ON_HOLD'::text, 'RETIRED'::text]))),
    CONSTRAINT vehicles_stored_tare_kg_check CHECK (((stored_tare_kg > (0)::numeric) AND (stored_tare_kg < (100000)::numeric))),
    CONSTRAINT vehicles_tank_litres_check CHECK (((tank_litres > (0)::numeric) AND (tank_litres <= (2000)::numeric)))
);


--
-- Name: action_items; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.action_items (
    id bigint NOT NULL,
    meeting_id bigint NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    assigned_to bigint NOT NULL,
    due_date date NOT NULL,
    priority character varying(255) DEFAULT 'Medium'::character varying NOT NULL,
    status character varying(255) DEFAULT 'Not Started'::character varying NOT NULL,
    progress_percentage integer DEFAULT 0 NOT NULL,
    notes text,
    completed_date date,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT action_items_priority_check CHECK (((priority)::text = ANY ((ARRAY['Low'::character varying, 'Medium'::character varying, 'High'::character varying, 'Critical'::character varying])::text[]))),
    CONSTRAINT action_items_status_check CHECK (((status)::text = ANY ((ARRAY['Not Started'::character varying, 'In Progress'::character varying, 'Completed'::character varying, 'Overdue'::character varying])::text[])))
);


--
-- Name: action_items_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.action_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: action_items_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.action_items_id_seq OWNED BY hr.action_items.id;


--
-- Name: announcement_branch; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.announcement_branch (
    id bigint NOT NULL,
    announcement_id bigint NOT NULL,
    branch_id bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: announcement_branch_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.announcement_branch_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: announcement_branch_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.announcement_branch_id_seq OWNED BY hr.announcement_branch.id;


--
-- Name: announcement_department; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.announcement_department (
    id bigint NOT NULL,
    announcement_id bigint NOT NULL,
    department_id bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: announcement_department_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.announcement_department_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: announcement_department_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.announcement_department_id_seq OWNED BY hr.announcement_department.id;


--
-- Name: announcement_views; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.announcement_views (
    id bigint NOT NULL,
    announcement_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    viewed_at timestamp(0) without time zone NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: announcement_views_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.announcement_views_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: announcement_views_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.announcement_views_id_seq OWNED BY hr.announcement_views.id;


--
-- Name: announcements; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.announcements (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    category character varying(255) NOT NULL,
    description text,
    content text NOT NULL,
    start_date date NOT NULL,
    end_date date,
    attachments character varying(255),
    is_featured boolean DEFAULT false NOT NULL,
    is_high_priority boolean DEFAULT false NOT NULL,
    is_company_wide boolean DEFAULT true NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: announcements_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.announcements_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: announcements_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.announcements_id_seq OWNED BY hr.announcements.id;


--
-- Name: approval_steps; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.approval_steps (
    id bigint NOT NULL,
    approvable_type character varying(255) NOT NULL,
    approvable_id bigint NOT NULL,
    company_id bigint,
    department_id bigint,
    action character varying(20) DEFAULT 'approval'::character varying NOT NULL,
    stage character varying(20) NOT NULL,
    approver_id bigint,
    status character varying(20) DEFAULT 'pending'::character varying NOT NULL,
    requested_by bigint,
    request_note text,
    comments text,
    decided_at timestamp(0) without time zone,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: approval_steps_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.approval_steps_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: approval_steps_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.approval_steps_id_seq OWNED BY hr.approval_steps.id;


--
-- Name: asset_assignments; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.asset_assignments (
    id bigint NOT NULL,
    asset_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    checkout_date date NOT NULL,
    expected_return_date date,
    checkin_date date,
    checkout_condition character varying(255),
    checkin_condition character varying(255),
    notes text,
    is_acknowledged boolean DEFAULT false NOT NULL,
    acknowledged_at timestamp(0) without time zone,
    assigned_by bigint NOT NULL,
    received_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    policy_snapshot text,
    checklist_snapshot json,
    checklist_acknowledgments json
);


--
-- Name: asset_assignments_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.asset_assignments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_assignments_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.asset_assignments_id_seq OWNED BY hr.asset_assignments.id;


--
-- Name: asset_depreciations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.asset_depreciations (
    id bigint NOT NULL,
    asset_id bigint NOT NULL,
    method character varying(255) NOT NULL,
    useful_life_years integer NOT NULL,
    salvage_value numeric(15,2),
    current_value numeric(15,2) NOT NULL,
    last_calculated_date date NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: asset_depreciations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.asset_depreciations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_depreciations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.asset_depreciations_id_seq OWNED BY hr.asset_depreciations.id;


--
-- Name: asset_maintenances; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.asset_maintenances (
    id bigint NOT NULL,
    asset_id bigint NOT NULL,
    maintenance_type character varying(255) NOT NULL,
    start_date date NOT NULL,
    end_date date,
    cost numeric(15,2),
    status character varying(255) DEFAULT 'scheduled'::character varying NOT NULL,
    details text,
    completion_notes text,
    supplier character varying(255),
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: asset_maintenances_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.asset_maintenances_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_maintenances_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.asset_maintenances_id_seq OWNED BY hr.asset_maintenances.id;


--
-- Name: asset_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.asset_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    policy_text text,
    policy_checklist json
);


--
-- Name: asset_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.asset_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: asset_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.asset_types_id_seq OWNED BY hr.asset_types.id;


--
-- Name: assets; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.assets (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    asset_type_id bigint,
    serial_number character varying(255),
    asset_code character varying(255),
    purchase_date date,
    purchase_cost numeric(15,2),
    status character varying(255) DEFAULT 'available'::character varying NOT NULL,
    condition character varying(255),
    description text,
    location character varying(255),
    supplier character varying(255),
    warranty_info character varying(255),
    warranty_expiry_date date,
    images character varying(255),
    documents character varying(255),
    qr_code character varying(255),
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: assets_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.assets_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: assets_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.assets_id_seq OWNED BY hr.assets.id;


--
-- Name: attendance_breaks; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.attendance_breaks (
    id bigint NOT NULL,
    attendance_record_id bigint NOT NULL,
    started_at timestamp(0) without time zone NOT NULL,
    start_ip character varying(45) NOT NULL,
    start_user_agent text,
    resumed_at timestamp(0) without time zone,
    resume_ip character varying(45),
    resume_user_agent text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: attendance_breaks_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.attendance_breaks_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_breaks_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.attendance_breaks_id_seq OWNED BY hr.attendance_breaks.id;


--
-- Name: attendance_face_verifications; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.attendance_face_verifications (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    attendance_record_id bigint,
    action character varying(20) NOT NULL,
    image_path character varying(255) NOT NULL,
    distance numeric(6,4),
    matched boolean DEFAULT true NOT NULL,
    ip_address character varying(45),
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: attendance_face_verifications_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.attendance_face_verifications_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_face_verifications_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.attendance_face_verifications_id_seq OWNED BY hr.attendance_face_verifications.id;


--
-- Name: attendance_policies; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.attendance_policies (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    late_arrival_grace integer DEFAULT 15 NOT NULL,
    early_departure_grace integer DEFAULT 15 NOT NULL,
    half_day_threshold numeric(5,2) DEFAULT '4'::numeric NOT NULL,
    overtime_rate_per_hour numeric(8,2) DEFAULT '150'::numeric NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT attendance_policies_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: attendance_policies_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.attendance_policies_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_policies_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.attendance_policies_id_seq OWNED BY hr.attendance_policies.id;


--
-- Name: attendance_records; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.attendance_records (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    shift_id bigint,
    attendance_policy_id bigint,
    date date NOT NULL,
    clock_in time(0) without time zone,
    clock_out time(0) without time zone,
    total_hours numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    break_hours numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    overtime_hours numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    overtime_amount numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    is_late boolean DEFAULT false NOT NULL,
    is_early_departure boolean DEFAULT false NOT NULL,
    is_absent boolean DEFAULT false NOT NULL,
    is_holiday boolean DEFAULT false NOT NULL,
    is_weekend boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'present'::character varying NOT NULL,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    biometric_id character varying(255),
    clock_in_ip character varying(45),
    clock_in_user_agent text,
    CONSTRAINT attendance_records_status_check CHECK (((status)::text = ANY ((ARRAY['present'::character varying, 'absent'::character varying, 'half_day'::character varying, 'on_leave'::character varying, 'holiday'::character varying])::text[])))
);


--
-- Name: attendance_records_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.attendance_records_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_records_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.attendance_records_id_seq OWNED BY hr.attendance_records.id;


--
-- Name: attendance_regularizations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.attendance_regularizations (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    attendance_record_id bigint NOT NULL,
    date date NOT NULL,
    requested_clock_in time(0) without time zone,
    requested_clock_out time(0) without time zone,
    original_clock_in time(0) without time zone,
    original_clock_out time(0) without time zone,
    reason text NOT NULL,
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    manager_comments text,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT attendance_regularizations_status_check CHECK (((status)::text = ANY ((ARRAY['pending'::character varying, 'approved'::character varying, 'rejected'::character varying])::text[])))
);


--
-- Name: attendance_regularizations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.attendance_regularizations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: attendance_regularizations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.attendance_regularizations_id_seq OWNED BY hr.attendance_regularizations.id;


--
-- Name: award_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.award_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: award_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.award_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: award_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.award_types_id_seq OWNED BY hr.award_types.id;


--
-- Name: awards; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.awards (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    award_type_id bigint NOT NULL,
    award_date date NOT NULL,
    gift character varying(255),
    monetary_value numeric(15,2),
    description text,
    certificate character varying(255),
    photo character varying(255),
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: awards_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.awards_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: awards_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.awards_id_seq OWNED BY hr.awards.id;


--
-- Name: branches; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.branches (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    address text,
    city character varying(255),
    state character varying(255),
    country character varying(255),
    zip_code character varying(255),
    phone character varying(255),
    email character varying(255),
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT branches_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: branches_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.branches_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: branches_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.branches_id_seq OWNED BY hr.branches.id;


--
-- Name: cache; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.cache (
    key character varying(255) NOT NULL,
    value text NOT NULL,
    expiration integer NOT NULL
);


--
-- Name: cache_locks; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.cache_locks (
    key character varying(255) NOT NULL,
    owner character varying(255) NOT NULL,
    expiration integer NOT NULL
);


--
-- Name: candidate_assessments; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.candidate_assessments (
    id bigint NOT NULL,
    candidate_id bigint NOT NULL,
    assessment_name character varying(255) NOT NULL,
    score integer,
    max_score integer,
    pass_fail_status character varying(255) DEFAULT 'Pending'::character varying NOT NULL,
    comments text,
    conducted_by bigint NOT NULL,
    assessment_date date NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    assessment_type_id bigint,
    CONSTRAINT candidate_assessments_pass_fail_status_check CHECK (((pass_fail_status)::text = ANY ((ARRAY['Pass'::character varying, 'Fail'::character varying, 'Pending'::character varying])::text[])))
);


--
-- Name: candidate_assessments_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.candidate_assessments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: candidate_assessments_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.candidate_assessments_id_seq OWNED BY hr.candidate_assessments.id;


--
-- Name: candidate_onboarding; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.candidate_onboarding (
    id bigint NOT NULL,
    candidate_id bigint,
    checklist_id bigint NOT NULL,
    start_date date NOT NULL,
    buddy_employee_id bigint,
    status character varying(255) DEFAULT 'Pending'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    employee_id bigint,
    CONSTRAINT candidate_onboarding_status_check CHECK (((status)::text = ANY ((ARRAY['Pending'::character varying, 'In Progress'::character varying, 'Completed'::character varying])::text[])))
);


--
-- Name: candidate_onboarding_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.candidate_onboarding_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: candidate_onboarding_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.candidate_onboarding_id_seq OWNED BY hr.candidate_onboarding.id;


--
-- Name: candidate_sources; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.candidate_sources (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: candidate_sources_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.candidate_sources_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: candidate_sources_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.candidate_sources_id_seq OWNED BY hr.candidate_sources.id;


--
-- Name: candidates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.candidates (
    id bigint NOT NULL,
    job_id bigint NOT NULL,
    source_id bigint NOT NULL,
    first_name character varying(255) NOT NULL,
    last_name character varying(255) NOT NULL,
    email character varying(255) NOT NULL,
    phone character varying(255),
    current_company character varying(255),
    current_position character varying(255),
    experience_years integer DEFAULT 0 NOT NULL,
    current_salary numeric(15,2),
    expected_salary numeric(15,2),
    notice_period character varying(255),
    resume_path character varying(255),
    cover_letter_path character varying(255),
    skills text,
    education text,
    portfolio_url character varying(255),
    linkedin_url character varying(255),
    referral_employee_id bigint,
    status character varying(255) DEFAULT 'New'::character varying NOT NULL,
    application_date date NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    gender character varying(255),
    date_of_birth date,
    address character varying(255),
    city character varying(255),
    state character varying(255),
    zip_code character varying(255),
    country character varying(255),
    coverletter_message text,
    rating integer,
    is_archive boolean,
    is_employee boolean DEFAULT false,
    custom_question json,
    terms_condition_check character varying(255),
    final_salary numeric(15,2),
    branch_id bigint,
    department_id bigint,
    CONSTRAINT candidates_gender_check CHECK (((gender)::text = ANY ((ARRAY['male'::character varying, 'female'::character varying, 'other'::character varying])::text[]))),
    CONSTRAINT candidates_status_check CHECK (((status)::text = ANY ((ARRAY['New'::character varying, 'Screening'::character varying, 'Interview'::character varying, 'Offer'::character varying, 'Hired'::character varying, 'Rejected'::character varying])::text[]))),
    CONSTRAINT candidates_terms_condition_check_check CHECK (((terms_condition_check)::text = ANY ((ARRAY['on'::character varying, 'off'::character varying])::text[])))
);


--
-- Name: candidates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.candidates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: candidates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.candidates_id_seq OWNED BY hr.candidates.id;


--
-- Name: checklist_items; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.checklist_items (
    id bigint NOT NULL,
    checklist_id bigint NOT NULL,
    task_name character varying(255) NOT NULL,
    description text,
    category character varying(255) DEFAULT 'Other'::character varying NOT NULL,
    assigned_to_role character varying(255),
    due_day integer DEFAULT 1 NOT NULL,
    is_required boolean DEFAULT true NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT checklist_items_category_check CHECK (((category)::text = ANY ((ARRAY['Documentation'::character varying, 'IT Setup'::character varying, 'Training'::character varying, 'HR'::character varying, 'Facilities'::character varying, 'Other'::character varying])::text[])))
);


--
-- Name: checklist_items_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.checklist_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: checklist_items_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.checklist_items_id_seq OWNED BY hr.checklist_items.id;


--
-- Name: complaints; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.complaints (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    against_employee_id bigint,
    complaint_type character varying(255) NOT NULL,
    subject character varying(255) NOT NULL,
    complaint_date date NOT NULL,
    description text,
    status character varying(255) DEFAULT 'submitted'::character varying NOT NULL,
    documents character varying(255),
    is_anonymous boolean DEFAULT false NOT NULL,
    assigned_to bigint,
    resolution_deadline date,
    investigation_notes text,
    resolution_action text,
    resolution_date date,
    follow_up_action text,
    follow_up_date date,
    feedback text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    complaint_type_id bigint
);


--
-- Name: complaints_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.complaints_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: complaints_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.complaints_id_seq OWNED BY hr.complaints.id;


--
-- Name: contacts; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.contacts (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    email character varying(255) NOT NULL,
    subject character varying(255) NOT NULL,
    message text NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    created_by bigint,
    status character varying(255) DEFAULT 'New'::character varying NOT NULL,
    CONSTRAINT contacts_status_check CHECK (((status)::text = ANY ((ARRAY['New'::character varying, 'Contacted'::character varying, 'Qualified'::character varying, 'Converted'::character varying, 'Closed'::character varying])::text[])))
);


--
-- Name: contacts_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.contacts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: contacts_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.contacts_id_seq OWNED BY hr.contacts.id;


--
-- Name: contract_renewals; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.contract_renewals (
    id bigint NOT NULL,
    contract_id bigint NOT NULL,
    renewal_number character varying(255) NOT NULL,
    current_end_date date NOT NULL,
    new_start_date date NOT NULL,
    new_end_date date NOT NULL,
    new_basic_salary numeric(10,2) NOT NULL,
    new_allowances json,
    new_benefits json,
    new_terms_conditions text,
    changes_summary text,
    status character varying(255) DEFAULT 'Pending'::character varying NOT NULL,
    reason text,
    requested_by bigint NOT NULL,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    approval_notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT contract_renewals_status_check CHECK (((status)::text = ANY ((ARRAY['Pending'::character varying, 'Approved'::character varying, 'Rejected'::character varying, 'Processed'::character varying])::text[])))
);


--
-- Name: contract_renewals_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.contract_renewals_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: contract_renewals_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.contract_renewals_id_seq OWNED BY hr.contract_renewals.id;


--
-- Name: contract_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.contract_templates (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    contract_type_id bigint NOT NULL,
    template_content text NOT NULL,
    variables json,
    clauses json,
    is_default boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: contract_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.contract_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: contract_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.contract_templates_id_seq OWNED BY hr.contract_templates.id;


--
-- Name: contract_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.contract_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    default_duration_months integer,
    probation_period_months integer DEFAULT 3 NOT NULL,
    notice_period_days integer DEFAULT 30 NOT NULL,
    is_renewable boolean DEFAULT true NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: contract_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.contract_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: contract_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.contract_types_id_seq OWNED BY hr.contract_types.id;


--
-- Name: currencies; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.currencies (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    code character varying(10) NOT NULL,
    symbol character varying(10),
    description text,
    is_default boolean DEFAULT false NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: currencies_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.currencies_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: currencies_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.currencies_id_seq OWNED BY hr.currencies.id;


--
-- Name: custom_questions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.custom_questions (
    id bigint NOT NULL,
    question text NOT NULL,
    required boolean DEFAULT false NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: custom_questions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.custom_questions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: custom_questions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.custom_questions_id_seq OWNED BY hr.custom_questions.id;


--
-- Name: departments; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.departments (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    branch_id bigint NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    leave_approver_id bigint,
    CONSTRAINT departments_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: departments_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.departments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: departments_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.departments_id_seq OWNED BY hr.departments.id;


--
-- Name: designations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.designations (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    department_id bigint NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT designations_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: designations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.designations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: designations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.designations_id_seq OWNED BY hr.designations.id;


--
-- Name: document_acknowledgments; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.document_acknowledgments (
    id bigint NOT NULL,
    document_id bigint NOT NULL,
    user_id bigint NOT NULL,
    status character varying(255) DEFAULT 'Pending'::character varying NOT NULL,
    acknowledged_at timestamp(0) without time zone,
    due_date date,
    acknowledgment_note text,
    ip_address character varying(255),
    user_agent character varying(255),
    assigned_by bigint NOT NULL,
    assigned_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT document_acknowledgments_status_check CHECK (((status)::text = ANY ((ARRAY['Pending'::character varying, 'Acknowledged'::character varying, 'Overdue'::character varying, 'Exempted'::character varying])::text[])))
);


--
-- Name: document_acknowledgments_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.document_acknowledgments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: document_acknowledgments_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.document_acknowledgments_id_seq OWNED BY hr.document_acknowledgments.id;


--
-- Name: document_categories; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.document_categories (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    color character varying(7) DEFAULT '#3B82F6'::character varying NOT NULL,
    icon character varying(255) DEFAULT 'FileText'::character varying NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    is_mandatory boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: document_categories_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.document_categories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: document_categories_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.document_categories_id_seq OWNED BY hr.document_categories.id;


--
-- Name: document_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.document_templates (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    category_id bigint NOT NULL,
    template_content text NOT NULL,
    placeholders json,
    default_values json,
    is_default boolean DEFAULT false NOT NULL,
    file_format character varying(255) DEFAULT 'pdf'::character varying NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: document_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.document_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: document_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.document_templates_id_seq OWNED BY hr.document_templates.id;


--
-- Name: document_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.document_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    is_required boolean DEFAULT false NOT NULL,
    description text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: document_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.document_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: document_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.document_types_id_seq OWNED BY hr.document_types.id;


--
-- Name: email_template_langs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.email_template_langs (
    id bigint NOT NULL,
    parent_id bigint NOT NULL,
    lang character varying(255) NOT NULL,
    subject character varying(255) NOT NULL,
    content text NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: email_template_langs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.email_template_langs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: email_template_langs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.email_template_langs_id_seq OWNED BY hr.email_template_langs.id;


--
-- Name: email_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.email_templates (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    "from" character varying(255),
    user_id bigint DEFAULT '1'::bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: email_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.email_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: email_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.email_templates_id_seq OWNED BY hr.email_templates.id;


--
-- Name: employee_assessment_results; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_assessment_results (
    id bigint NOT NULL,
    employee_training_id bigint NOT NULL,
    training_assessment_id bigint NOT NULL,
    score numeric(5,2) NOT NULL,
    is_passed boolean NOT NULL,
    feedback text,
    assessment_date date NOT NULL,
    assessed_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_assessment_results_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_assessment_results_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_assessment_results_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_assessment_results_id_seq OWNED BY hr.employee_assessment_results.id;


--
-- Name: employee_contracts; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_contracts (
    id bigint NOT NULL,
    contract_number character varying(255) NOT NULL,
    employee_id bigint NOT NULL,
    contract_type_id bigint NOT NULL,
    start_date date NOT NULL,
    end_date date,
    basic_salary numeric(10,2) NOT NULL,
    allowances json,
    benefits json,
    terms_conditions text,
    status character varying(255) DEFAULT 'Draft'::character varying NOT NULL,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT employee_contracts_status_check CHECK (((status)::text = ANY ((ARRAY['Draft'::character varying, 'Pending Approval'::character varying, 'Active'::character varying, 'Expired'::character varying, 'Terminated'::character varying, 'Renewed'::character varying])::text[])))
);


--
-- Name: employee_contracts_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_contracts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_contracts_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_contracts_id_seq OWNED BY hr.employee_contracts.id;


--
-- Name: employee_documents; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_documents (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    document_type_id bigint NOT NULL,
    file_path character varying(255) NOT NULL,
    expiry_date date,
    verification_status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT employee_documents_verification_status_check CHECK (((verification_status)::text = ANY ((ARRAY['pending'::character varying, 'verified'::character varying, 'rejected'::character varying])::text[])))
);


--
-- Name: employee_documents_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_documents_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_documents_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_documents_id_seq OWNED BY hr.employee_documents.id;


--
-- Name: employee_face_descriptors; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_face_descriptors (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    descriptor json NOT NULL,
    sample_count smallint DEFAULT '1'::smallint NOT NULL,
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    image_path character varying(255)
);


--
-- Name: employee_face_descriptors_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_face_descriptors_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_face_descriptors_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_face_descriptors_id_seq OWNED BY hr.employee_face_descriptors.id;


--
-- Name: employee_goals; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_goals (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    goal_type_id bigint NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    start_date date NOT NULL,
    end_date date NOT NULL,
    target character varying(255),
    progress integer DEFAULT 0 NOT NULL,
    status character varying(255) DEFAULT 'not_started'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_goals_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_goals_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_goals_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_goals_id_seq OWNED BY hr.employee_goals.id;


--
-- Name: employee_resources; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_resources (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    file_name character varying(255) NOT NULL,
    file_path character varying(255) NOT NULL,
    mime_type character varying(150) NOT NULL,
    file_size bigint NOT NULL,
    role_names json NOT NULL,
    status character varying(255) DEFAULT 'draft'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    department_ids json,
    CONSTRAINT employee_resources_status_check CHECK (((status)::text = ANY ((ARRAY['draft'::character varying, 'published'::character varying])::text[])))
);


--
-- Name: employee_resources_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_resources_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_resources_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_resources_id_seq OWNED BY hr.employee_resources.id;


--
-- Name: employee_review_ratings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_review_ratings (
    id bigint NOT NULL,
    employee_review_id bigint NOT NULL,
    performance_indicator_id bigint NOT NULL,
    rating numeric(3,1) NOT NULL,
    comments text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_review_ratings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_review_ratings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_review_ratings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_review_ratings_id_seq OWNED BY hr.employee_review_ratings.id;


--
-- Name: employee_reviews; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_reviews (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    reviewer_id bigint NOT NULL,
    review_cycle_id bigint NOT NULL,
    review_date date NOT NULL,
    completion_date date,
    overall_rating numeric(3,1),
    comments text,
    status character varying(255) DEFAULT 'scheduled'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_reviews_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_reviews_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_reviews_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_reviews_id_seq OWNED BY hr.employee_reviews.id;


--
-- Name: employee_salaries; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_salaries (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    basic_salary numeric(10,2),
    components json,
    is_active boolean DEFAULT true NOT NULL,
    calculation_status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT employee_salaries_calculation_status_check CHECK (((calculation_status)::text = ANY ((ARRAY['pending'::character varying, 'calculated'::character varying])::text[])))
);


--
-- Name: employee_salaries_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_salaries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_salaries_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_salaries_id_seq OWNED BY hr.employee_salaries.id;


--
-- Name: employee_trainings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_trainings (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    training_program_id bigint NOT NULL,
    status character varying(255) DEFAULT 'assigned'::character varying NOT NULL,
    assigned_date date NOT NULL,
    completion_date date,
    certification character varying(255),
    score numeric(5,2),
    is_passed boolean,
    feedback text,
    notes text,
    assigned_by bigint NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_trainings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_trainings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_trainings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_trainings_id_seq OWNED BY hr.employee_trainings.id;


--
-- Name: employee_transfers; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employee_transfers (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    from_branch_id bigint,
    to_branch_id bigint,
    from_department_id bigint,
    to_department_id bigint,
    from_designation_id bigint,
    to_designation_id bigint,
    transfer_date date NOT NULL,
    effective_date date NOT NULL,
    reason text,
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    documents character varying(255),
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: employee_transfers_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employee_transfers_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employee_transfers_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employee_transfers_id_seq OWNED BY hr.employee_transfers.id;


--
-- Name: employees; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.employees (
    id bigint NOT NULL,
    employee_id character varying(255) NOT NULL,
    phone character varying(255),
    date_of_birth date,
    gender character varying(255),
    branch_id bigint,
    department_id bigint,
    designation_id bigint,
    shift_id bigint,
    attendance_policy_id bigint,
    date_of_joining date,
    employment_type character varying(255),
    address_line_1 character varying(255),
    address_line_2 character varying(255),
    city character varying(255),
    state character varying(255),
    country character varying(255),
    postal_code character varying(255),
    emergency_contact_name character varying(255),
    emergency_contact_relationship character varying(255),
    emergency_contact_number character varying(255),
    bank_name character varying(255),
    account_holder_name character varying(255),
    account_number character varying(255),
    bank_identifier_code character varying(255),
    bank_branch character varying(255),
    tax_payer_id character varying(255),
    user_id bigint NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    base_salary numeric(10,2),
    employee_status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    biometric_emp_id character varying(255),
    CONSTRAINT employees_employee_status_check CHECK (((employee_status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying, 'terminated'::character varying, 'probation'::character varying])::text[]))),
    CONSTRAINT employees_gender_check CHECK (((gender)::text = ANY ((ARRAY['male'::character varying, 'female'::character varying, 'other'::character varying])::text[])))
);


--
-- Name: employees_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.employees_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: employees_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.employees_id_seq OWNED BY hr.employees.id;


--
-- Name: experience_certificate_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.experience_certificate_templates (
    id bigint NOT NULL,
    language character varying(10) NOT NULL,
    content text NOT NULL,
    variables json,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: experience_certificate_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.experience_certificate_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: experience_certificate_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.experience_certificate_templates_id_seq OWNED BY hr.experience_certificate_templates.id;


--
-- Name: failed_jobs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.failed_jobs (
    id bigint NOT NULL,
    uuid character varying(255) NOT NULL,
    connection text NOT NULL,
    queue text NOT NULL,
    payload text NOT NULL,
    exception text NOT NULL,
    failed_at timestamp(0) without time zone DEFAULT CURRENT_TIMESTAMP NOT NULL
);


--
-- Name: failed_jobs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.failed_jobs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: failed_jobs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.failed_jobs_id_seq OWNED BY hr.failed_jobs.id;


--
-- Name: goal_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.goal_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: goal_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.goal_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: goal_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.goal_types_id_seq OWNED BY hr.goal_types.id;


--
-- Name: holiday_branch; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.holiday_branch (
    id bigint NOT NULL,
    holiday_id bigint NOT NULL,
    branch_id bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: holiday_branch_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.holiday_branch_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: holiday_branch_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.holiday_branch_id_seq OWNED BY hr.holiday_branch.id;


--
-- Name: holidays; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.holidays (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    start_date date NOT NULL,
    end_date date,
    category character varying(255) NOT NULL,
    description text,
    is_recurring boolean DEFAULT false NOT NULL,
    is_paid boolean DEFAULT true NOT NULL,
    is_half_day boolean DEFAULT false NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: holidays_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.holidays_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: holidays_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.holidays_id_seq OWNED BY hr.holidays.id;


--
-- Name: hr_documents; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.hr_documents (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    category_id bigint NOT NULL,
    file_name character varying(255) NOT NULL,
    file_path character varying(255) NOT NULL,
    file_type character varying(255) NOT NULL,
    file_size integer NOT NULL,
    version character varying(10) DEFAULT '1.0'::character varying NOT NULL,
    status character varying(255) DEFAULT 'Draft'::character varying NOT NULL,
    effective_date date,
    expiry_date date,
    requires_acknowledgment boolean DEFAULT false NOT NULL,
    download_count integer DEFAULT 0 NOT NULL,
    uploaded_by bigint NOT NULL,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT hr_documents_status_check CHECK (((status)::text = ANY ((ARRAY['Draft'::character varying, 'Under Review'::character varying, 'Approved'::character varying, 'Published'::character varying, 'Archived'::character varying, 'Expired'::character varying])::text[])))
);


--
-- Name: hr_documents_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.hr_documents_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: hr_documents_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.hr_documents_id_seq OWNED BY hr.hr_documents.id;


--
-- Name: hr_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.hr_types (
    id bigint NOT NULL,
    category character varying(50) NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: hr_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.hr_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: hr_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.hr_types_id_seq OWNED BY hr.hr_types.id;


--
-- Name: interview_feedback; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.interview_feedback (
    id bigint NOT NULL,
    interview_id bigint NOT NULL,
    interviewer_id character varying(255),
    technical_rating numeric(3,1),
    communication_rating numeric(3,1),
    cultural_fit_rating numeric(3,1),
    overall_rating numeric(3,1),
    strengths text,
    weaknesses text,
    comments text,
    recommendation character varying(255),
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT interview_feedback_recommendation_check CHECK (((recommendation)::text = ANY ((ARRAY['Strong Hire'::character varying, 'Hire'::character varying, 'Maybe'::character varying, 'Reject'::character varying, 'Strong Reject'::character varying])::text[])))
);


--
-- Name: interview_feedback_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.interview_feedback_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: interview_feedback_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.interview_feedback_id_seq OWNED BY hr.interview_feedback.id;


--
-- Name: interview_rounds; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.interview_rounds (
    id bigint NOT NULL,
    job_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    sequence_number integer NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: interview_rounds_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.interview_rounds_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: interview_rounds_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.interview_rounds_id_seq OWNED BY hr.interview_rounds.id;


--
-- Name: interview_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.interview_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: interview_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.interview_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: interview_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.interview_types_id_seq OWNED BY hr.interview_types.id;


--
-- Name: interviews; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.interviews (
    id bigint NOT NULL,
    candidate_id bigint NOT NULL,
    job_id bigint NOT NULL,
    round_id bigint NOT NULL,
    interview_type_id bigint NOT NULL,
    scheduled_date date NOT NULL,
    scheduled_time time(0) without time zone NOT NULL,
    duration integer DEFAULT 60 NOT NULL,
    location character varying(255),
    meeting_link character varying(255),
    interviewers json NOT NULL,
    status character varying(255) DEFAULT 'Scheduled'::character varying NOT NULL,
    feedback_submitted boolean DEFAULT false NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT interviews_status_check CHECK (((status)::text = ANY ((ARRAY['Scheduled'::character varying, 'Completed'::character varying, 'Cancelled'::character varying, 'No-show'::character varying])::text[])))
);


--
-- Name: interviews_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.interviews_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: interviews_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.interviews_id_seq OWNED BY hr.interviews.id;


--
-- Name: ip_restrictions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.ip_restrictions (
    id bigint NOT NULL,
    ip_address character varying(255) NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: ip_restrictions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.ip_restrictions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: ip_restrictions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.ip_restrictions_id_seq OWNED BY hr.ip_restrictions.id;


--
-- Name: job_batches; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_batches (
    id character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    total_jobs integer NOT NULL,
    pending_jobs integer NOT NULL,
    failed_jobs integer NOT NULL,
    failed_job_ids text NOT NULL,
    options text,
    cancelled_at integer,
    created_at integer NOT NULL,
    finished_at integer
);


--
-- Name: job_categories; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_categories (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: job_categories_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.job_categories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: job_categories_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.job_categories_id_seq OWNED BY hr.job_categories.id;


--
-- Name: job_locations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_locations (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    address text,
    city character varying(255),
    state character varying(255),
    country character varying(255),
    postal_code character varying(255),
    is_remote boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: job_locations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.job_locations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: job_locations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.job_locations_id_seq OWNED BY hr.job_locations.id;


--
-- Name: job_postings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_postings (
    id bigint NOT NULL,
    job_code character varying(255) NOT NULL,
    title character varying(255) NOT NULL,
    job_type_id bigint NOT NULL,
    location_id bigint NOT NULL,
    department_id bigint,
    min_experience numeric(3,1) DEFAULT '0'::numeric NOT NULL,
    max_experience numeric(3,1),
    min_salary numeric(15,2),
    max_salary numeric(15,2),
    description text,
    requirements text,
    benefits text,
    application_deadline date,
    is_published boolean DEFAULT false NOT NULL,
    publish_date timestamp(0) without time zone,
    is_featured boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'Draft'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    branch_id bigint,
    priority character varying(255) DEFAULT 'Medium'::character varying NOT NULL,
    skills json,
    start_date date,
    positions integer DEFAULT 1 NOT NULL,
    applicant json,
    visibility json,
    code character varying(255),
    custom_question json,
    application_type character varying(255) DEFAULT 'existing'::character varying NOT NULL,
    application_url character varying(255),
    CONSTRAINT job_postings_application_type_check CHECK (((application_type)::text = ANY ((ARRAY['existing'::character varying, 'custom'::character varying])::text[]))),
    CONSTRAINT job_postings_priority_check CHECK (((priority)::text = ANY ((ARRAY['Low'::character varying, 'Medium'::character varying, 'High'::character varying])::text[]))),
    CONSTRAINT job_postings_status_check CHECK (((status)::text = ANY ((ARRAY['Draft'::character varying, 'Published'::character varying, 'Closed'::character varying])::text[])))
);


--
-- Name: job_postings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.job_postings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: job_postings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.job_postings_id_seq OWNED BY hr.job_postings.id;


--
-- Name: job_requisitions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_requisitions (
    id bigint NOT NULL,
    requisition_code character varying(255) NOT NULL,
    title character varying(255) NOT NULL,
    job_category_id bigint NOT NULL,
    department_id bigint,
    positions_count integer DEFAULT 1 NOT NULL,
    budget_min numeric(15,2),
    budget_max numeric(15,2),
    skills_required text,
    education_required text,
    experience_required text,
    description text,
    responsibilities text,
    status character varying(255) DEFAULT 'Draft'::character varying NOT NULL,
    approved_by bigint,
    approval_date timestamp(0) without time zone,
    priority character varying(255) DEFAULT 'Medium'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT job_requisitions_priority_check CHECK (((priority)::text = ANY ((ARRAY['Low'::character varying, 'Medium'::character varying, 'High'::character varying])::text[]))),
    CONSTRAINT job_requisitions_status_check CHECK (((status)::text = ANY ((ARRAY['Draft'::character varying, 'Pending Approval'::character varying, 'Approved'::character varying, 'On Hold'::character varying, 'Closed'::character varying])::text[])))
);


--
-- Name: job_requisitions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.job_requisitions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: job_requisitions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.job_requisitions_id_seq OWNED BY hr.job_requisitions.id;


--
-- Name: job_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.job_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: job_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.job_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: job_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.job_types_id_seq OWNED BY hr.job_types.id;


--
-- Name: jobs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.jobs (
    id bigint NOT NULL,
    queue character varying(255) NOT NULL,
    payload text NOT NULL,
    attempts smallint NOT NULL,
    reserved_at integer,
    available_at integer NOT NULL,
    created_at integer NOT NULL
);


--
-- Name: jobs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.jobs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: jobs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.jobs_id_seq OWNED BY hr.jobs.id;


--
-- Name: joining_letter_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.joining_letter_templates (
    id bigint NOT NULL,
    language character varying(10) NOT NULL,
    content text NOT NULL,
    variables json,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: joining_letter_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.joining_letter_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: joining_letter_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.joining_letter_templates_id_seq OWNED BY hr.joining_letter_templates.id;


--
-- Name: keycloak_sessions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.keycloak_sessions (
    id bigint NOT NULL,
    sid character varying(255) NOT NULL,
    session_id character varying(255) NOT NULL,
    user_id bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: keycloak_sessions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.keycloak_sessions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: keycloak_sessions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.keycloak_sessions_id_seq OWNED BY hr.keycloak_sessions.id;


--
-- Name: landing_page_custom_pages; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.landing_page_custom_pages (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    slug character varying(255) NOT NULL,
    content text NOT NULL,
    meta_title character varying(255),
    meta_description text,
    is_active boolean DEFAULT true NOT NULL,
    sort_order integer DEFAULT 0 NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: landing_page_custom_pages_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.landing_page_custom_pages_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: landing_page_custom_pages_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.landing_page_custom_pages_id_seq OWNED BY hr.landing_page_custom_pages.id;


--
-- Name: landing_page_settings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.landing_page_settings (
    id bigint NOT NULL,
    company_name character varying(255) DEFAULT 'HRM'::character varying,
    contact_email character varying(255) DEFAULT 'support@hrm.com'::character varying,
    contact_phone character varying(255) DEFAULT '+1 (555) 123-4567'::character varying,
    contact_address character varying(255) DEFAULT 'San Francisco, CA'::character varying,
    config_sections json,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: landing_page_settings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.landing_page_settings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: landing_page_settings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.landing_page_settings_id_seq OWNED BY hr.landing_page_settings.id;


--
-- Name: leave_application_approvals; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_application_approvals (
    id bigint NOT NULL,
    leave_application_id bigint NOT NULL,
    stage character varying(20) NOT NULL,
    approver_id bigint,
    status character varying(20) DEFAULT 'waiting'::character varying NOT NULL,
    comments text,
    decided_at timestamp(0) without time zone,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: leave_application_approvals_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_application_approvals_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_application_approvals_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_application_approvals_id_seq OWNED BY hr.leave_application_approvals.id;


--
-- Name: leave_applications; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_applications (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    leave_type_id bigint NOT NULL,
    leave_policy_id bigint NOT NULL,
    start_date date NOT NULL,
    end_date date NOT NULL,
    total_days integer NOT NULL,
    reason text NOT NULL,
    attachment character varying(255),
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    manager_comments text,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    reliever_id bigint,
    service_eligibility_overridden_by bigint,
    service_eligibility_override_reason text,
    CONSTRAINT leave_applications_status_check CHECK (((status)::text = ANY ((ARRAY['pending'::character varying, 'approved'::character varying, 'rejected'::character varying])::text[])))
);


--
-- Name: leave_applications_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_applications_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_applications_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_applications_id_seq OWNED BY hr.leave_applications.id;


--
-- Name: leave_balance_syncs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_balance_syncs (
    id bigint NOT NULL,
    created_by bigint NOT NULL,
    year integer NOT NULL,
    synced_at timestamp(0) without time zone,
    synced_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: leave_balance_syncs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_balance_syncs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_balance_syncs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_balance_syncs_id_seq OWNED BY hr.leave_balance_syncs.id;


--
-- Name: leave_balances; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_balances (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    leave_type_id bigint NOT NULL,
    leave_policy_id bigint NOT NULL,
    year integer NOT NULL,
    allocated_days numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    used_days numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    remaining_days numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    carried_forward numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    manual_adjustment numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    adjustment_reason text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: leave_balances_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_balances_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_balances_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_balances_id_seq OWNED BY hr.leave_balances.id;


--
-- Name: leave_policies; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_policies (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    leave_type_id bigint NOT NULL,
    accrual_type character varying(255) DEFAULT 'yearly'::character varying NOT NULL,
    accrual_rate numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    carry_forward_limit integer DEFAULT 0 NOT NULL,
    min_days_per_application integer DEFAULT 1 NOT NULL,
    max_days_per_application integer DEFAULT 30 NOT NULL,
    requires_approval boolean DEFAULT true NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    minimum_service_months smallint DEFAULT '12'::smallint NOT NULL,
    prorate_entitlement boolean DEFAULT true NOT NULL,
    CONSTRAINT leave_policies_accrual_type_check CHECK (((accrual_type)::text = ANY ((ARRAY['monthly'::character varying, 'yearly'::character varying])::text[]))),
    CONSTRAINT leave_policies_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: leave_policies_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_policies_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_policies_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_policies_id_seq OWNED BY hr.leave_policies.id;


--
-- Name: leave_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    max_days_per_year integer DEFAULT 0 NOT NULL,
    is_paid boolean DEFAULT true NOT NULL,
    color character varying(7) DEFAULT '#3B82F6'::character varying NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT leave_types_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: leave_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_types_id_seq OWNED BY hr.leave_types.id;


--
-- Name: leave_workflow_settings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.leave_workflow_settings (
    id bigint NOT NULL,
    company_id bigint NOT NULL,
    hr_approver_ids json,
    email_notifications_enabled boolean DEFAULT true NOT NULL,
    sms_notifications_enabled boolean DEFAULT false NOT NULL,
    twilio_account_sid character varying(255),
    twilio_auth_token text,
    twilio_from_number character varying(255),
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: leave_workflow_settings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.leave_workflow_settings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: leave_workflow_settings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.leave_workflow_settings_id_seq OWNED BY hr.leave_workflow_settings.id;


--
-- Name: login_histories; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.login_histories (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    ip character varying(255) NOT NULL,
    date character varying(255) NOT NULL,
    "Details" text NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: login_histories_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.login_histories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: login_histories_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.login_histories_id_seq OWNED BY hr.login_histories.id;


--
-- Name: meal_menu_schedules; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meal_menu_schedules (
    id bigint NOT NULL,
    meal_menu_id bigint NOT NULL,
    schedule_scope character varying(10) NOT NULL,
    schedule_date date NOT NULL,
    created_by bigint NOT NULL,
    created_by_user_id bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: meal_menu_schedules_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meal_menu_schedules_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meal_menu_schedules_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meal_menu_schedules_id_seq OWNED BY hr.meal_menu_schedules.id;


--
-- Name: meal_menus; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meal_menus (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    image_path character varying(255),
    is_active boolean DEFAULT true NOT NULL,
    created_by bigint NOT NULL,
    created_by_user_id bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: meal_menus_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meal_menus_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meal_menus_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meal_menus_id_seq OWNED BY hr.meal_menus.id;


--
-- Name: meal_selections; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meal_selections (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    meal_menu_id bigint,
    created_by bigint NOT NULL,
    service_date date NOT NULL,
    selection_type character varying(16) NOT NULL,
    selected_at timestamp(0) without time zone NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: meal_selections_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meal_selections_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meal_selections_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meal_selections_id_seq OWNED BY hr.meal_selections.id;


--
-- Name: media; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.media (
    id bigint NOT NULL,
    model_type character varying(255) NOT NULL,
    model_id bigint NOT NULL,
    uuid uuid,
    collection_name character varying(255) NOT NULL,
    name character varying(255) NOT NULL,
    file_name character varying(255) NOT NULL,
    mime_type character varying(255),
    disk character varying(255) NOT NULL,
    conversions_disk character varying(255),
    size bigint NOT NULL,
    manipulations json NOT NULL,
    custom_properties json NOT NULL,
    generated_conversions json NOT NULL,
    responsive_images json NOT NULL,
    order_column integer,
    directory_id bigint,
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: media_directories; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.media_directories (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    slug character varying(255) NOT NULL,
    parent_id bigint,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: media_directories_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.media_directories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: media_directories_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.media_directories_id_seq OWNED BY hr.media_directories.id;


--
-- Name: media_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.media_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: media_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.media_id_seq OWNED BY hr.media.id;


--
-- Name: media_items; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.media_items (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: media_items_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.media_items_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: media_items_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.media_items_id_seq OWNED BY hr.media_items.id;


--
-- Name: meeting_attendees; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meeting_attendees (
    id bigint NOT NULL,
    meeting_id bigint NOT NULL,
    user_id bigint NOT NULL,
    type character varying(255) DEFAULT 'Required'::character varying NOT NULL,
    rsvp_status character varying(255) DEFAULT 'Pending'::character varying NOT NULL,
    attendance_status character varying(255) DEFAULT 'Not Attended'::character varying NOT NULL,
    rsvp_date timestamp(0) without time zone,
    decline_reason text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT meeting_attendees_attendance_status_check CHECK (((attendance_status)::text = ANY ((ARRAY['Not Attended'::character varying, 'Present'::character varying, 'Late'::character varying, 'Left Early'::character varying])::text[]))),
    CONSTRAINT meeting_attendees_rsvp_status_check CHECK (((rsvp_status)::text = ANY ((ARRAY['Pending'::character varying, 'Accepted'::character varying, 'Declined'::character varying, 'Tentative'::character varying])::text[]))),
    CONSTRAINT meeting_attendees_type_check CHECK (((type)::text = ANY ((ARRAY['Required'::character varying, 'Optional'::character varying])::text[])))
);


--
-- Name: meeting_attendees_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meeting_attendees_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meeting_attendees_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meeting_attendees_id_seq OWNED BY hr.meeting_attendees.id;


--
-- Name: meeting_minutes; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meeting_minutes (
    id bigint NOT NULL,
    meeting_id bigint NOT NULL,
    topic character varying(255) NOT NULL,
    content text NOT NULL,
    type character varying(255) DEFAULT 'Discussion'::character varying NOT NULL,
    recorded_by bigint NOT NULL,
    recorded_at timestamp(0) without time zone NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT meeting_minutes_type_check CHECK (((type)::text = ANY ((ARRAY['Discussion'::character varying, 'Decision'::character varying, 'Action Item'::character varying, 'Note'::character varying])::text[])))
);


--
-- Name: meeting_minutes_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meeting_minutes_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meeting_minutes_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meeting_minutes_id_seq OWNED BY hr.meeting_minutes.id;


--
-- Name: meeting_rooms; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meeting_rooms (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    type character varying(255) DEFAULT 'Physical'::character varying NOT NULL,
    location character varying(255),
    capacity integer NOT NULL,
    equipment json,
    booking_url character varying(255),
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT meeting_rooms_type_check CHECK (((type)::text = ANY ((ARRAY['Physical'::character varying, 'Virtual'::character varying])::text[])))
);


--
-- Name: meeting_rooms_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meeting_rooms_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meeting_rooms_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meeting_rooms_id_seq OWNED BY hr.meeting_rooms.id;


--
-- Name: meeting_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meeting_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    color character varying(255) DEFAULT '#3B82F6'::character varying NOT NULL,
    default_duration integer DEFAULT 60 NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: meeting_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meeting_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meeting_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meeting_types_id_seq OWNED BY hr.meeting_types.id;


--
-- Name: meetings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.meetings (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    description text,
    type_id bigint NOT NULL,
    room_id bigint,
    meeting_date date NOT NULL,
    start_time time(0) without time zone NOT NULL,
    end_time time(0) without time zone NOT NULL,
    duration integer NOT NULL,
    agenda text,
    status character varying(255) DEFAULT 'Scheduled'::character varying NOT NULL,
    recurrence character varying(255) DEFAULT 'None'::character varying NOT NULL,
    recurrence_end_date date,
    organizer_id bigint NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT meetings_recurrence_check CHECK (((recurrence)::text = ANY ((ARRAY['None'::character varying, 'Daily'::character varying, 'Weekly'::character varying, 'Monthly'::character varying])::text[]))),
    CONSTRAINT meetings_status_check CHECK (((status)::text = ANY ((ARRAY['Scheduled'::character varying, 'In Progress'::character varying, 'Completed'::character varying, 'Cancelled'::character varying])::text[])))
);


--
-- Name: meetings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.meetings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: meetings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.meetings_id_seq OWNED BY hr.meetings.id;


--
-- Name: migrations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.migrations (
    id integer NOT NULL,
    migration character varying(255) NOT NULL,
    batch integer NOT NULL
);


--
-- Name: migrations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.migrations_id_seq
    AS integer
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: migrations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.migrations_id_seq OWNED BY hr.migrations.id;


--
-- Name: model_has_permissions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.model_has_permissions (
    permission_id bigint NOT NULL,
    model_type character varying(255) NOT NULL,
    model_id bigint NOT NULL
);


--
-- Name: model_has_roles; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.model_has_roles (
    role_id bigint NOT NULL,
    model_type character varying(255) NOT NULL,
    model_id bigint NOT NULL
);


--
-- Name: news_letters; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.news_letters (
    id bigint NOT NULL,
    email character varying(255),
    status character varying(255) DEFAULT 'subscribed'::character varying NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: news_letters_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.news_letters_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: news_letters_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.news_letters_id_seq OWNED BY hr.news_letters.id;


--
-- Name: noc_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.noc_templates (
    id bigint NOT NULL,
    language character varying(10) NOT NULL,
    content text NOT NULL,
    variables json,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: noc_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.noc_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: noc_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.noc_templates_id_seq OWNED BY hr.noc_templates.id;


--
-- Name: offer_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.offer_templates (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    template_content text NOT NULL,
    variables json,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: offer_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.offer_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: offer_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.offer_templates_id_seq OWNED BY hr.offer_templates.id;


--
-- Name: offers; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.offers (
    id bigint NOT NULL,
    candidate_id bigint NOT NULL,
    job_id bigint NOT NULL,
    offer_date date NOT NULL,
    "position" character varying(255) NOT NULL,
    department_id bigint,
    salary numeric(15,2) NOT NULL,
    bonus numeric(15,2),
    equity character varying(255),
    benefits text,
    start_date date NOT NULL,
    expiration_date date NOT NULL,
    offer_letter_path character varying(255),
    status character varying(255) DEFAULT 'Draft'::character varying NOT NULL,
    response_date date,
    decline_reason text,
    created_by bigint NOT NULL,
    approved_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT offers_status_check CHECK (((status)::text = ANY ((ARRAY['Draft'::character varying, 'Sent'::character varying, 'Accepted'::character varying, 'Negotiating'::character varying, 'Declined'::character varying, 'Expired'::character varying])::text[])))
);


--
-- Name: offers_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.offers_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: offers_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.offers_id_seq OWNED BY hr.offers.id;


--
-- Name: onboarding_checklists; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.onboarding_checklists (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    is_default boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: onboarding_checklists_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.onboarding_checklists_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: onboarding_checklists_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.onboarding_checklists_id_seq OWNED BY hr.onboarding_checklists.id;


--
-- Name: password_reset_tokens; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.password_reset_tokens (
    email character varying(255) NOT NULL,
    token character varying(255) NOT NULL,
    created_at timestamp(0) without time zone
);


--
-- Name: payment_settings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.payment_settings (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    key character varying(255) NOT NULL,
    value text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: payment_settings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.payment_settings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: payment_settings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.payment_settings_id_seq OWNED BY hr.payment_settings.id;


--
-- Name: payroll_entries; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.payroll_entries (
    id bigint NOT NULL,
    payroll_run_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    basic_salary numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    component_earnings numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    total_earnings numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    total_deductions numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    gross_pay numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    net_pay numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    overtime_amount numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    per_day_salary numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    unpaid_leave_deduction numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    working_days integer DEFAULT 0 NOT NULL,
    present_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    full_present_days integer DEFAULT 0 NOT NULL,
    half_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    holiday_days integer DEFAULT 0 NOT NULL,
    paid_leave_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    unpaid_leave_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    absent_days integer DEFAULT 0 NOT NULL,
    overtime_hours numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    earnings_breakdown json,
    deductions_breakdown json,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    lop_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    lop_deduction numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    effective_paid_days numeric(5,2) DEFAULT '0'::numeric NOT NULL,
    break_allowance_hours numeric(5,2) DEFAULT '1'::numeric NOT NULL,
    break_overage_hours numeric(8,4) DEFAULT '0'::numeric NOT NULL,
    break_deduction_amount numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    break_variance_minutes smallint DEFAULT '15'::smallint NOT NULL,
    break_deductible_hours numeric(8,2) DEFAULT '0'::numeric NOT NULL,
    taxable_income numeric(12,2) DEFAULT '0'::numeric NOT NULL,
    income_tax_amount numeric(12,2) DEFAULT '0'::numeric NOT NULL,
    income_tax_component_id bigint,
    tax_band_period character varying(10),
    tax_year smallint,
    tax_band_breakdown json
);


--
-- Name: payroll_entries_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.payroll_entries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: payroll_entries_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.payroll_entries_id_seq OWNED BY hr.payroll_entries.id;


--
-- Name: payroll_runs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.payroll_runs (
    id bigint NOT NULL,
    title character varying(255) NOT NULL,
    payroll_frequency character varying(255) DEFAULT 'monthly'::character varying NOT NULL,
    pay_period_start date NOT NULL,
    pay_period_end date NOT NULL,
    pay_date date NOT NULL,
    total_gross_pay numeric(12,2) DEFAULT '0'::numeric NOT NULL,
    total_deductions numeric(12,2) DEFAULT '0'::numeric NOT NULL,
    total_net_pay numeric(12,2) DEFAULT '0'::numeric NOT NULL,
    employee_count integer DEFAULT 0 NOT NULL,
    status character varying(255) DEFAULT 'draft'::character varying NOT NULL,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    reversed_at timestamp(0) without time zone,
    reversed_by bigint,
    reversal_reason text,
    published_at timestamp(0) without time zone,
    published_by bigint,
    paid_at timestamp(0) without time zone,
    paid_by bigint,
    CONSTRAINT payroll_runs_payroll_frequency_check CHECK (((payroll_frequency)::text = ANY ((ARRAY['weekly'::character varying, 'biweekly'::character varying, 'monthly'::character varying])::text[])))
);


--
-- Name: payroll_runs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.payroll_runs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: payroll_runs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.payroll_runs_id_seq OWNED BY hr.payroll_runs.id;


--
-- Name: payslips; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.payslips (
    id bigint NOT NULL,
    payroll_entry_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    payslip_number character varying(255) NOT NULL,
    pay_period_start date NOT NULL,
    pay_period_end date NOT NULL,
    pay_date date NOT NULL,
    file_path character varying(255),
    status character varying(255) DEFAULT 'generated'::character varying NOT NULL,
    sent_at timestamp(0) without time zone,
    downloaded_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT payslips_status_check CHECK (((status)::text = ANY ((ARRAY['generated'::character varying, 'sent'::character varying, 'downloaded'::character varying])::text[])))
);


--
-- Name: payslips_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.payslips_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: payslips_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.payslips_id_seq OWNED BY hr.payslips.id;


--
-- Name: performance_indicator_categories; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.performance_indicator_categories (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: performance_indicator_categories_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.performance_indicator_categories_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: performance_indicator_categories_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.performance_indicator_categories_id_seq OWNED BY hr.performance_indicator_categories.id;


--
-- Name: performance_indicators; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.performance_indicators (
    id bigint NOT NULL,
    category_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    measurement_unit character varying(255),
    target_value character varying(255),
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: performance_indicators_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.performance_indicators_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: performance_indicators_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.performance_indicators_id_seq OWNED BY hr.performance_indicators.id;


--
-- Name: permissions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.permissions (
    id bigint NOT NULL,
    module character varying(255),
    name character varying(255) NOT NULL,
    guard_name character varying(255) NOT NULL,
    label character varying(255),
    description text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: permissions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.permissions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: permissions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.permissions_id_seq OWNED BY hr.permissions.id;


--
-- Name: promotions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.promotions (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    previous_designation character varying(255),
    designation_id bigint NOT NULL,
    promotion_date date NOT NULL,
    effective_date date NOT NULL,
    salary_adjustment numeric(15,2),
    reason text,
    document character varying(255),
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT promotions_status_check CHECK (((status)::text = ANY ((ARRAY['pending'::character varying, 'approved'::character varying, 'rejected'::character varying])::text[])))
);


--
-- Name: promotions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.promotions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: promotions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.promotions_id_seq OWNED BY hr.promotions.id;


--
-- Name: resignations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.resignations (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    resignation_date date NOT NULL,
    last_working_day date,
    notice_period character varying(255),
    reason character varying(255),
    description text,
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    documents character varying(255),
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    exit_feedback text,
    exit_interview_conducted boolean DEFAULT false NOT NULL,
    exit_interview_date date,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: resignations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.resignations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: resignations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.resignations_id_seq OWNED BY hr.resignations.id;


--
-- Name: review_cycles; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.review_cycles (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    frequency character varying(255) NOT NULL,
    description text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: review_cycles_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.review_cycles_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: review_cycles_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.review_cycles_id_seq OWNED BY hr.review_cycles.id;


--
-- Name: role_has_permissions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.role_has_permissions (
    permission_id bigint NOT NULL,
    role_id bigint NOT NULL
);


--
-- Name: roles; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.roles (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    guard_name character varying(255) NOT NULL,
    label character varying(255),
    description text,
    created_by bigint,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    department_ids json
);


--
-- Name: roles_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.roles_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: roles_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.roles_id_seq OWNED BY hr.roles.id;


--
-- Name: salary_components; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.salary_components (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    type character varying(255) DEFAULT 'earning'::character varying NOT NULL,
    calculation_type character varying(255) DEFAULT 'fixed'::character varying NOT NULL,
    default_amount numeric(10,2) DEFAULT '0'::numeric NOT NULL,
    percentage_of_basic numeric(5,2),
    is_taxable boolean DEFAULT true NOT NULL,
    is_mandatory boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    is_graduated_tax boolean DEFAULT false NOT NULL,
    is_income_tax boolean DEFAULT false NOT NULL,
    tax_bands json,
    tax_band_period character varying(10) DEFAULT 'monthly'::character varying NOT NULL,
    tax_year smallint,
    CONSTRAINT salary_components_calculation_type_check CHECK (((calculation_type)::text = ANY ((ARRAY['fixed'::character varying, 'percentage'::character varying])::text[]))),
    CONSTRAINT salary_components_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[]))),
    CONSTRAINT salary_components_type_check CHECK (((type)::text = ANY ((ARRAY['earning'::character varying, 'deduction'::character varying])::text[])))
);


--
-- Name: salary_components_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.salary_components_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: salary_components_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.salary_components_id_seq OWNED BY hr.salary_components.id;


--
-- Name: sessions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.sessions (
    id character varying(255) NOT NULL,
    user_id bigint,
    ip_address character varying(45),
    user_agent text,
    payload text NOT NULL,
    last_activity integer NOT NULL
);


--
-- Name: settings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.settings (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    key character varying(255) NOT NULL,
    value text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: settings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.settings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: settings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.settings_id_seq OWNED BY hr.settings.id;


--
-- Name: shifts; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.shifts (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    start_time time(0) without time zone NOT NULL,
    end_time time(0) without time zone NOT NULL,
    break_duration integer DEFAULT 0 NOT NULL,
    break_start_time time(0) without time zone,
    break_end_time time(0) without time zone,
    grace_period integer DEFAULT 0 NOT NULL,
    is_night_shift boolean DEFAULT false NOT NULL,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT shifts_status_check CHECK (((status)::text = ANY ((ARRAY['active'::character varying, 'inactive'::character varying])::text[])))
);


--
-- Name: shifts_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.shifts_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: shifts_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.shifts_id_seq OWNED BY hr.shifts.id;


--
-- Name: terminations; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.terminations (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    termination_type character varying(255) NOT NULL,
    termination_date date NOT NULL,
    notice_date date NOT NULL,
    notice_period character varying(255),
    reason character varying(255),
    description text,
    status character varying(255) DEFAULT 'planned'::character varying NOT NULL,
    documents character varying(255),
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    exit_interview_conducted boolean DEFAULT false NOT NULL,
    exit_interview_date date,
    exit_feedback text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    termination_type_id bigint
);


--
-- Name: terminations_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.terminations_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: terminations_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.terminations_id_seq OWNED BY hr.terminations.id;


--
-- Name: time_entries; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.time_entries (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    date date NOT NULL,
    hours numeric(5,2) NOT NULL,
    description text NOT NULL,
    project character varying(255),
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    manager_comments text,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT time_entries_status_check CHECK (((status)::text = ANY ((ARRAY['pending'::character varying, 'approved'::character varying, 'rejected'::character varying])::text[])))
);


--
-- Name: time_entries_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.time_entries_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: time_entries_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.time_entries_id_seq OWNED BY hr.time_entries.id;


--
-- Name: training_assessments; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_assessments (
    id bigint NOT NULL,
    training_program_id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    type character varying(255) NOT NULL,
    passing_score numeric(5,2) DEFAULT '70'::numeric NOT NULL,
    criteria text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_assessments_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_assessments_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_assessments_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_assessments_id_seq OWNED BY hr.training_assessments.id;


--
-- Name: training_programs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_programs (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    training_type_id bigint,
    description text,
    duration integer,
    cost numeric(15,2),
    capacity integer,
    status character varying(255) DEFAULT 'draft'::character varying NOT NULL,
    materials character varying(255),
    prerequisites text,
    is_mandatory boolean DEFAULT false NOT NULL,
    is_self_enrollment boolean DEFAULT false NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_programs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_programs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_programs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_programs_id_seq OWNED BY hr.training_programs.id;


--
-- Name: training_session_attendance; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_session_attendance (
    id bigint NOT NULL,
    training_session_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    is_present boolean DEFAULT false NOT NULL,
    notes text,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_session_attendance_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_session_attendance_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_session_attendance_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_session_attendance_id_seq OWNED BY hr.training_session_attendance.id;


--
-- Name: training_session_trainer; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_session_trainer (
    id bigint NOT NULL,
    training_session_id bigint NOT NULL,
    employee_id bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_session_trainer_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_session_trainer_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_session_trainer_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_session_trainer_id_seq OWNED BY hr.training_session_trainer.id;


--
-- Name: training_sessions; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_sessions (
    id bigint NOT NULL,
    training_program_id bigint NOT NULL,
    name character varying(255),
    start_date timestamp(0) without time zone NOT NULL,
    end_date timestamp(0) without time zone NOT NULL,
    location character varying(255),
    location_type character varying(255) DEFAULT 'physical'::character varying NOT NULL,
    meeting_link character varying(255),
    status character varying(255) DEFAULT 'scheduled'::character varying NOT NULL,
    notes text,
    is_recurring boolean DEFAULT false NOT NULL,
    recurrence_pattern character varying(255),
    recurrence_count integer,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_sessions_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_sessions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_sessions_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_sessions_id_seq OWNED BY hr.training_sessions.id;


--
-- Name: training_type_department; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_type_department (
    id bigint NOT NULL,
    training_type_id bigint NOT NULL,
    department_id bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_type_department_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_type_department_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_type_department_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_type_department_id_seq OWNED BY hr.training_type_department.id;


--
-- Name: training_types; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.training_types (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    description text,
    branch_id bigint NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: training_types_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.training_types_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: training_types_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.training_types_id_seq OWNED BY hr.training_types.id;


--
-- Name: trip_expenses; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.trip_expenses (
    id bigint NOT NULL,
    trip_id bigint NOT NULL,
    expense_type character varying(255) NOT NULL,
    expense_date date NOT NULL,
    amount numeric(15,2) NOT NULL,
    currency character varying(255) DEFAULT 'USD'::character varying NOT NULL,
    description text,
    receipt character varying(255),
    is_reimbursable boolean DEFAULT true NOT NULL,
    status character varying(255) DEFAULT 'pending'::character varying NOT NULL,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: trip_expenses_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.trip_expenses_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: trip_expenses_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.trip_expenses_id_seq OWNED BY hr.trip_expenses.id;


--
-- Name: trips; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.trips (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    purpose character varying(255) NOT NULL,
    destination character varying(255) NOT NULL,
    start_date date NOT NULL,
    end_date date NOT NULL,
    description text,
    expected_outcomes text,
    status character varying(255) DEFAULT 'planned'::character varying NOT NULL,
    documents character varying(255),
    advance_amount numeric(15,2),
    advance_status character varying(255),
    total_expenses numeric(15,2),
    reimbursement_status character varying(255),
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    trip_report text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: trips_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.trips_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: trips_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.trips_id_seq OWNED BY hr.trips.id;


--
-- Name: user_email_templates; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.user_email_templates (
    id bigint NOT NULL,
    template_id bigint NOT NULL,
    user_id bigint NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: user_email_templates_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.user_email_templates_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: user_email_templates_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.user_email_templates_id_seq OWNED BY hr.user_email_templates.id;


--
-- Name: users; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.users (
    id bigint NOT NULL,
    name character varying(255) NOT NULL,
    email character varying(255) NOT NULL,
    email_verified_at timestamp(0) without time zone,
    password character varying(255),
    remember_token character varying(100),
    lang character varying(255) DEFAULT 'en'::character varying,
    avatar character varying(255),
    type character varying(100) DEFAULT 'company'::character varying NOT NULL,
    created_by integer DEFAULT 0 NOT NULL,
    mode character varying(255) DEFAULT 'light'::character varying NOT NULL,
    is_enable_login integer DEFAULT 1 NOT NULL,
    google2fa_enable integer DEFAULT 0 NOT NULL,
    google2fa_secret text,
    status character varying(255) DEFAULT 'active'::character varying NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    slug character varying(255),
    keycloak_subject character varying(255),
    face_any_network boolean DEFAULT false NOT NULL,
    break_any_network boolean DEFAULT false NOT NULL
);


--
-- Name: users_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.users_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: users_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.users_id_seq OWNED BY hr.users.id;


--
-- Name: visitor_logs; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.visitor_logs (
    id bigint NOT NULL,
    host_user_id bigint NOT NULL,
    logged_by bigint NOT NULL,
    visitor_name character varying(255) NOT NULL,
    visitor_phone character varying(255),
    visitor_email character varying(255),
    visitor_company character varying(255),
    id_type character varying(255),
    id_number character varying(255),
    purpose character varying(255) NOT NULL,
    purpose_details text,
    check_in_at timestamp(0) without time zone NOT NULL,
    check_out_at timestamp(0) without time zone,
    duration_minutes integer,
    status character varying(255) DEFAULT 'checked_in'::character varying NOT NULL,
    badge_number character varying(255),
    vehicle_number character varying(255),
    number_of_visitors integer DEFAULT 1 NOT NULL,
    notes text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: visitor_logs_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.visitor_logs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: visitor_logs_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.visitor_logs_id_seq OWNED BY hr.visitor_logs.id;


--
-- Name: warnings; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.warnings (
    id bigint NOT NULL,
    employee_id bigint NOT NULL,
    warning_by bigint NOT NULL,
    warning_type character varying(255) NOT NULL,
    subject character varying(255) NOT NULL,
    severity character varying(255) NOT NULL,
    warning_date date NOT NULL,
    description text,
    status character varying(255) DEFAULT 'draft'::character varying NOT NULL,
    documents character varying(255),
    acknowledgment_date date,
    employee_response text,
    approved_by bigint,
    approved_at timestamp(0) without time zone,
    expiry_date date,
    has_improvement_plan boolean DEFAULT false NOT NULL,
    improvement_plan_goals text,
    improvement_plan_start_date date,
    improvement_plan_end_date date,
    improvement_plan_progress text,
    created_by bigint NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    warning_type_id bigint
);


--
-- Name: warnings_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.warnings_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: warnings_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.warnings_id_seq OWNED BY hr.warnings.id;


--
-- Name: web_authn_credentials; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.web_authn_credentials (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    credential_id text NOT NULL,
    credential_id_hash character(64) NOT NULL,
    public_key text NOT NULL,
    signature_counter bigint DEFAULT '0'::bigint NOT NULL,
    name character varying(255) DEFAULT 'Work device'::character varying NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone
);


--
-- Name: web_authn_credentials_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.web_authn_credentials_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: web_authn_credentials_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.web_authn_credentials_id_seq OWNED BY hr.web_authn_credentials.id;


--
-- Name: webhooks; Type: TABLE; Schema: hr; Owner: -
--

CREATE TABLE hr.webhooks (
    id bigint NOT NULL,
    user_id bigint NOT NULL,
    module character varying(255) NOT NULL,
    method character varying(255) NOT NULL,
    url character varying(255) NOT NULL,
    created_at timestamp(0) without time zone,
    updated_at timestamp(0) without time zone,
    CONSTRAINT webhooks_method_check CHECK (((method)::text = ANY ((ARRAY['GET'::character varying, 'POST'::character varying])::text[]))),
    CONSTRAINT webhooks_module_check CHECK (((module)::text = ANY ((ARRAY['New User'::character varying, 'New Appointment'::character varying])::text[])))
);


--
-- Name: webhooks_id_seq; Type: SEQUENCE; Schema: hr; Owner: -
--

CREATE SEQUENCE hr.webhooks_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: webhooks_id_seq; Type: SEQUENCE OWNED BY; Schema: hr; Owner: -
--

ALTER SEQUENCE hr.webhooks_id_seq OWNED BY hr.webhooks.id;


--
-- Name: actions; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.actions (
    id uuid NOT NULL,
    action_no text NOT NULL,
    source text NOT NULL,
    source_id uuid,
    source_no text,
    title text NOT NULL,
    owner_name text NOT NULL,
    due_on date NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    done_note text,
    done_by text,
    done_name text,
    done_at timestamp with time zone,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    priority text DEFAULT 'MEDIUM'::text NOT NULL,
    department text,
    verified_by text,
    verified_name text,
    verified_at timestamp with time zone,
    verify_note text,
    reworks integer DEFAULT 0 NOT NULL,
    rework_note text,
    escalation integer DEFAULT 0 NOT NULL,
    escalated_at timestamp with time zone,
    CONSTRAINT actions_check CHECK (((source = 'OTHER'::text) OR (source_id IS NOT NULL))),
    CONSTRAINT actions_check1 CHECK (((status <> 'DONE'::text) OR ((done_note IS NOT NULL) AND (done_at IS NOT NULL)))),
    CONSTRAINT actions_check2 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT actions_department_check CHECK ((department = ANY (ARRAY['PRODUCTION'::text, 'LABORATORY'::text, 'MAINTENANCE'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE_GATE'::text, 'FLEET'::text, 'OFFICES'::text]))),
    CONSTRAINT actions_escalation_check CHECK (((escalation >= 0) AND (escalation <= 2))),
    CONSTRAINT actions_owner_name_check CHECK (((length(owner_name) >= 2) AND (length(owner_name) <= 120))),
    CONSTRAINT actions_priority_check CHECK ((priority = ANY (ARRAY['HIGH'::text, 'MEDIUM'::text, 'LOW'::text]))),
    CONSTRAINT actions_rework_note_check CHECK ((length(rework_note) <= 1000)),
    CONSTRAINT actions_reworks_check CHECK ((reworks >= 0)),
    CONSTRAINT actions_source_check CHECK ((source = ANY (ARRAY['INCIDENT'::text, 'INSPECTION'::text, 'RISK'::text, 'OTHER'::text]))),
    CONSTRAINT actions_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'DONE'::text, 'VERIFIED'::text, 'CANCELLED'::text]))),
    CONSTRAINT actions_title_check CHECK (((length(title) >= 3) AND (length(title) <= 300))),
    CONSTRAINT actions_verified_check CHECK (((status <> 'VERIFIED'::text) OR ((verified_by IS NOT NULL) AND (verified_at IS NOT NULL)))),
    CONSTRAINT actions_verifier_check CHECK (((verified_by IS NULL) OR (verified_by <> done_by))),
    CONSTRAINT actions_verify_note_check CHECK ((length(verify_note) <= 1000))
);


--
-- Name: contacts; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.contacts (
    id uuid NOT NULL,
    service boolean NOT NULL,
    role text NOT NULL,
    person text,
    phone text NOT NULL,
    email text,
    "position" smallint DEFAULT 0 NOT NULL,
    updated_by text NOT NULL,
    updated_name text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT contacts_email_check CHECK (((email IS NULL) OR ((length(email) >= 5) AND (length(email) <= 160)))),
    CONSTRAINT contacts_person_check CHECK (((person IS NULL) OR ((length(person) >= 2) AND (length(person) <= 120)))),
    CONSTRAINT contacts_phone_check CHECK ((phone ~ '^\+?[0-9 ]{3,20}$'::text)),
    CONSTRAINT contacts_position_check CHECK ((("position" >= 0) AND ("position" <= 999))),
    CONSTRAINT contacts_role_check CHECK (((length(role) >= 2) AND (length(role) <= 120)))
);


--
-- Name: document_reviews; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.document_reviews (
    id uuid NOT NULL,
    document_id uuid NOT NULL,
    reviewed_on date NOT NULL,
    version integer NOT NULL,
    change text NOT NULL,
    approved_by text,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT document_reviews_approved_by_check CHECK (((approved_by IS NULL) OR ((length(approved_by) >= 2) AND (length(approved_by) <= 120)))),
    CONSTRAINT document_reviews_change_check CHECK (((length(change) >= 2) AND (length(change) <= 500))),
    CONSTRAINT document_reviews_version_check CHECK (((version >= 0) AND (version <= 999)))
);


--
-- Name: documents; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.documents (
    id uuid NOT NULL,
    category text NOT NULL,
    name text NOT NULL,
    review_months smallint DEFAULT 12 NOT NULL,
    also_when_needed boolean DEFAULT false NOT NULL,
    responsible text NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    last_reviewed_on date,
    next_review_on date,
    last_change text,
    active boolean DEFAULT true NOT NULL,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT documents_category_check CHECK ((category = ANY (ARRAY['POLICY'::text, 'PROCEDURE'::text, 'PLAN'::text, 'OTHER'::text]))),
    CONSTRAINT documents_check CHECK (((last_reviewed_on IS NULL) = (next_review_on IS NULL))),
    CONSTRAINT documents_last_change_check CHECK (((last_change IS NULL) OR (length(last_change) <= 500))),
    CONSTRAINT documents_name_check CHECK (((length(name) >= 2) AND (length(name) <= 200))),
    CONSTRAINT documents_responsible_check CHECK (((length(responsible) >= 2) AND (length(responsible) <= 120))),
    CONSTRAINT documents_review_months_check CHECK (((review_months >= 1) AND (review_months <= 60))),
    CONSTRAINT documents_version_check CHECK (((version >= 0) AND (version <= 999)))
);


--
-- Name: env_limits; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.env_limits (
    parameter text NOT NULL,
    label text NOT NULL,
    unit text NOT NULL,
    limit_value numeric(10,3),
    basis text NOT NULL,
    "position" integer NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone,
    limit_min numeric(14,3),
    medium text DEFAULT 'AIR'::text NOT NULL,
    CONSTRAINT env_limits_basis_check CHECK (((length(basis) >= 2) AND (length(basis) <= 300))),
    CONSTRAINT env_limits_limit_min_check CHECK (((limit_min IS NULL) OR (limit_min >= (0)::numeric))),
    CONSTRAINT env_limits_limit_value_check CHECK ((limit_value > (0)::numeric)),
    CONSTRAINT env_limits_medium_check CHECK ((medium = ANY (ARRAY['AIR'::text, 'NOISE'::text, 'WORKPLACE'::text, 'GROUNDWATER'::text]))),
    CONSTRAINT env_limits_parameter_check CHECK ((parameter = ANY (ARRAY['PM10'::text, 'PM2_5'::text, 'STACK_DUST'::text, 'NOISE_DAY'::text, 'NOISE_NIGHT'::text, 'WORKPLACE_NOISE'::text, 'WORKPLACE_DUST'::text, 'GW_PH'::text, 'GW_CONDUCTIVITY'::text, 'GW_TDS'::text, 'GW_TURBIDITY'::text, 'GW_NITRATE'::text, 'GW_HARDNESS'::text]))),
    CONSTRAINT env_limits_range_check CHECK (((limit_min IS NULL) OR (limit_value IS NULL) OR (limit_min < limit_value)))
);


--
-- Name: env_readings; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.env_readings (
    id uuid NOT NULL,
    parameter text NOT NULL,
    point text NOT NULL,
    measured_at timestamp with time zone NOT NULL,
    value numeric(12,3) NOT NULL,
    limit_value numeric(10,3),
    note text,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    limit_min numeric(14,3),
    exceeded boolean GENERATED ALWAYS AS ((((limit_value IS NOT NULL) AND (value > limit_value)) OR ((limit_min IS NOT NULL) AND (value < limit_min)))) STORED,
    CONSTRAINT env_readings_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT env_readings_point_check CHECK (((length(point) >= 2) AND (length(point) <= 120))),
    CONSTRAINT env_readings_value_check CHECK (((value >= (0)::numeric) AND (value < (1000000)::numeric)))
);


--
-- Name: files; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.files (
    id uuid NOT NULL,
    subject_type text NOT NULL,
    subject_id uuid NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    sha256 text NOT NULL,
    data bytea NOT NULL,
    uploaded_by text NOT NULL,
    uploaded_name text NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT files_content_type_check CHECK ((content_type = ANY (ARRAY['application/pdf'::text, 'image/jpeg'::text, 'image/png'::text, 'image/webp'::text]))),
    CONSTRAINT files_file_name_check CHECK (((length(file_name) >= 1) AND (length(file_name) <= 120))),
    CONSTRAINT files_size_bytes_check CHECK (((size_bytes >= 1) AND (size_bytes <= 5242880))),
    CONSTRAINT files_subject_type_check CHECK ((subject_type = ANY (ARRAY['INCIDENT'::text, 'PERMIT'::text, 'INSPECTION'::text, 'STANDARD'::text, 'ACTION'::text, 'DOCUMENT'::text])))
);


--
-- Name: hours; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.hours (
    month date NOT NULL,
    employee_hours numeric(12,1) NOT NULL,
    contractor_hours numeric(12,1) NOT NULL,
    updated_by text NOT NULL,
    updated_name text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT hours_contractor_hours_check CHECK (((contractor_hours >= (0)::numeric) AND (contractor_hours < (100000000)::numeric))),
    CONSTRAINT hours_employee_hours_check CHECK (((employee_hours >= (0)::numeric) AND (employee_hours < (100000000)::numeric))),
    CONSTRAINT hours_month_check CHECK ((EXTRACT(day FROM month) = (1)::numeric))
);


--
-- Name: incident_comments; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.incident_comments (
    id uuid NOT NULL,
    incident_id uuid NOT NULL,
    body text NOT NULL,
    author_id text NOT NULL,
    author_name text NOT NULL,
    author_role text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT incident_comments_author_role_check CHECK (((length(author_role) >= 2) AND (length(author_role) <= 60))),
    CONSTRAINT incident_comments_body_check CHECK (((length(body) >= 2) AND (length(body) <= 2000)))
);


--
-- Name: incident_notices; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.incident_notices (
    id uuid NOT NULL,
    incident_id uuid NOT NULL,
    authority text NOT NULL,
    notified_on date NOT NULL,
    reference text,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT incident_notices_authority_check CHECK ((authority = ANY (ARRAY['DFI'::text, 'POLICE'::text, 'LABOUR_OFFICE'::text, 'GNFS'::text]))),
    CONSTRAINT incident_notices_reference_check CHECK (((reference IS NULL) OR (length(reference) <= 80)))
);


--
-- Name: incidents; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.incidents (
    id uuid NOT NULL,
    incident_no text NOT NULL,
    kind text NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    area text NOT NULL,
    description text NOT NULL,
    immediate_action text,
    person_name text,
    person_type text,
    days_lost integer DEFAULT 0 NOT NULL,
    root_cause text,
    status text DEFAULT 'REPORTED'::text NOT NULL,
    from_staff boolean DEFAULT false NOT NULL,
    reported_by text NOT NULL,
    reported_name text NOT NULL,
    reported_at timestamp with time zone DEFAULT now() NOT NULL,
    reviewed_by text,
    reviewed_name text,
    reviewed_at timestamp with time zone,
    closed_by text,
    closed_name text,
    closed_at timestamp with time zone,
    close_note text,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    department text,
    danger_now boolean DEFAULT false NOT NULL,
    potential text,
    escalated_at timestamp with time zone,
    work_stopped_at timestamp with time zone,
    work_stopped_by text,
    work_stopped_name text,
    work_stop_note text,
    work_resumed_at timestamp with time zone,
    work_resumed_by text,
    work_resumed_name text,
    work_resume_note text,
    authority text,
    authority_notified_on date,
    authority_ref text,
    lessons text,
    kinds text[] NOT NULL,
    investigator_name text,
    hours_off numeric(6,1),
    monitoring_until date,
    head_review_by text,
    head_review_name text,
    head_review_at timestamp with time zone,
    head_review_note text,
    person_ref text,
    person_phone text,
    person_email text,
    person_company text,
    person_department text,
    person_emergency text,
    CONSTRAINT incidents_area_check CHECK (((length(area) >= 2) AND (length(area) <= 120))),
    CONSTRAINT incidents_authority_check CHECK (((length(authority) >= 2) AND (length(authority) <= 120))),
    CONSTRAINT incidents_authority_date_check CHECK (((authority IS NULL) = (authority_notified_on IS NULL))),
    CONSTRAINT incidents_authority_ref_check CHECK ((length(authority_ref) <= 80)),
    CONSTRAINT incidents_check CHECK (((status <> 'CLOSED'::text) OR ((closed_by IS NOT NULL) AND (closed_at IS NOT NULL) AND (close_note IS NOT NULL)))),
    CONSTRAINT incidents_check1 CHECK (((kind = ANY (ARRAY['LOST_TIME'::text, 'FATALITY'::text])) OR (days_lost = 0))),
    CONSTRAINT incidents_check2 CHECK (((kind <> ALL (ARRAY['FIRST_AID'::text, 'MEDICAL_TREATMENT'::text, 'RESTRICTED_WORK'::text, 'LOST_TIME'::text, 'FATALITY'::text])) OR ((person_name IS NOT NULL) AND (person_type IS NOT NULL)))),
    CONSTRAINT incidents_days_lost_check CHECK (((days_lost >= 0) AND (days_lost <= 1000))),
    CONSTRAINT incidents_department_check CHECK ((department = ANY (ARRAY['PRODUCTION'::text, 'LABORATORY'::text, 'MAINTENANCE'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE_GATE'::text, 'FLEET'::text, 'OFFICES'::text]))),
    CONSTRAINT incidents_description_check CHECK (((length(description) >= 5) AND (length(description) <= 2000))),
    CONSTRAINT incidents_head_review_check CHECK (((head_review_at IS NULL) = (head_review_note IS NULL))),
    CONSTRAINT incidents_head_review_note_check CHECK (((head_review_note IS NULL) OR ((length(head_review_note) >= 2) AND (length(head_review_note) <= 2000)))),
    CONSTRAINT incidents_hours_off_check CHECK (((hours_off IS NULL) OR ((hours_off >= (0)::numeric) AND (hours_off <= (2000)::numeric)))),
    CONSTRAINT incidents_immediate_action_check CHECK ((length(immediate_action) <= 1000)),
    CONSTRAINT incidents_investigator_name_check CHECK (((investigator_name IS NULL) OR ((length(investigator_name) >= 2) AND (length(investigator_name) <= 120)))),
    CONSTRAINT incidents_kind_check CHECK ((kind = ANY (ARRAY['OBSERVATION'::text, 'NEAR_MISS'::text, 'FIRST_AID'::text, 'MEDICAL_TREATMENT'::text, 'RESTRICTED_WORK'::text, 'LOST_TIME'::text, 'FATALITY'::text, 'PROPERTY_DAMAGE'::text, 'FIRE'::text, 'ENVIRONMENTAL'::text, 'VEHICLE'::text, 'CHEMICAL_EXPOSURE'::text, 'UNSAFE_EQUIPMENT'::text, 'NON_COMPLIANCE'::text, 'OTHER'::text]))),
    CONSTRAINT incidents_kinds_check CHECK ((((cardinality(kinds) >= 1) AND (cardinality(kinds) <= 15)) AND (kind = ANY (kinds)) AND (kinds <@ ARRAY['OBSERVATION'::text, 'NEAR_MISS'::text, 'FIRST_AID'::text, 'MEDICAL_TREATMENT'::text, 'RESTRICTED_WORK'::text, 'LOST_TIME'::text, 'FATALITY'::text, 'PROPERTY_DAMAGE'::text, 'FIRE'::text, 'ENVIRONMENTAL'::text, 'VEHICLE'::text, 'CHEMICAL_EXPOSURE'::text, 'UNSAFE_EQUIPMENT'::text, 'NON_COMPLIANCE'::text, 'OTHER'::text]))),
    CONSTRAINT incidents_lessons_check CHECK ((length(lessons) <= 2000)),
    CONSTRAINT incidents_person_company_check CHECK (((person_company IS NULL) OR (length(person_company) <= 160))),
    CONSTRAINT incidents_person_department_check CHECK (((person_department IS NULL) OR (length(person_department) <= 120))),
    CONSTRAINT incidents_person_email_check CHECK (((person_email IS NULL) OR (length(person_email) <= 160))),
    CONSTRAINT incidents_person_emergency_check CHECK (((person_emergency IS NULL) OR (length(person_emergency) <= 200))),
    CONSTRAINT incidents_person_name_check CHECK ((length(person_name) <= 120)),
    CONSTRAINT incidents_person_phone_check CHECK (((person_phone IS NULL) OR (length(person_phone) <= 40))),
    CONSTRAINT incidents_person_ref_check CHECK (((person_ref IS NULL) OR (length(person_ref) <= 64))),
    CONSTRAINT incidents_person_type_check CHECK ((person_type = ANY (ARRAY['EMPLOYEE'::text, 'CLIENT'::text, 'VISITOR'::text, 'CONTRACTOR'::text, 'OTHER'::text, 'THIRD_PARTY'::text]))),
    CONSTRAINT incidents_potential_check CHECK ((potential = ANY (ARRAY['LOW'::text, 'MEDIUM'::text, 'HIGH'::text, 'MAJOR'::text]))),
    CONSTRAINT incidents_restricted_check CHECK ((((hours_off IS NULL) AND (monitoring_until IS NULL)) OR ('RESTRICTED_WORK'::text = ANY (kinds)))),
    CONSTRAINT incidents_resume_check CHECK (((work_resumed_at IS NULL) OR ((work_stopped_at IS NOT NULL) AND (work_resume_note IS NOT NULL)))),
    CONSTRAINT incidents_root_cause_check CHECK ((length(root_cause) <= 2000)),
    CONSTRAINT incidents_status_check CHECK ((status = ANY (ARRAY['REPORTED'::text, 'INVESTIGATING'::text, 'CLOSED'::text]))),
    CONSTRAINT incidents_work_resume_note_check CHECK ((length(work_resume_note) <= 1000)),
    CONSTRAINT incidents_work_stop_note_check CHECK ((length(work_stop_note) <= 500))
);


--
-- Name: inspections; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.inspections (
    id uuid NOT NULL,
    inspection_no text NOT NULL,
    kind text NOT NULL,
    area text NOT NULL,
    inspected_on date NOT NULL,
    items jsonb NOT NULL,
    checked integer NOT NULL,
    failed integer NOT NULL,
    note text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT inspections_area_check CHECK (((length(area) >= 2) AND (length(area) <= 120))),
    CONSTRAINT inspections_check CHECK ((failed <= checked)),
    CONSTRAINT inspections_checked_check CHECK (((checked >= 1) AND (checked <= 50))),
    CONSTRAINT inspections_failed_check CHECK (((failed >= 0) AND (failed <= 50))),
    CONSTRAINT inspections_kind_check CHECK ((kind = ANY (ARRAY['DAILY_SITE'::text, 'HOUSEKEEPING'::text, 'PPE'::text, 'FIRE_EQUIPMENT'::text, 'ELECTRICAL'::text, 'MOBILE_EQUIPMENT'::text, 'DUST_CONTROL'::text, 'FIRST_AID'::text, 'WORK_AT_HEIGHT'::text, 'GENERAL'::text, 'LABORATORY'::text, 'CONTRACTOR_WORK'::text]))),
    CONSTRAINT inspections_note_check CHECK ((length(note) <= 1000))
);


--
-- Name: permits; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.permits (
    id uuid NOT NULL,
    permit_no text NOT NULL,
    kind text NOT NULL,
    location text NOT NULL,
    work text NOT NULL,
    crew text NOT NULL,
    precautions text NOT NULL,
    isolation_points text,
    gas_test text,
    valid_from timestamp with time zone NOT NULL,
    valid_to timestamp with time zone NOT NULL,
    status text DEFAULT 'REQUESTED'::text NOT NULL,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    closed_by text,
    closed_name text,
    closed_at timestamp with time zone,
    close_note text,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    steps text[] DEFAULT '{}'::text[] NOT NULL,
    scope text DEFAULT 'OUR_STAFF'::text NOT NULL,
    contractor text,
    CONSTRAINT permits_check CHECK (((valid_to > valid_from) AND (valid_to <= (valid_from + '24:00:00'::interval)))),
    CONSTRAINT permits_check1 CHECK (((kind <> 'ELECTRICAL_ISOLATION'::text) OR (isolation_points IS NOT NULL))),
    CONSTRAINT permits_check2 CHECK (((kind <> 'CONFINED_SPACE'::text) OR (status <> ALL (ARRAY['APPROVED'::text, 'CLOSED'::text])) OR (gas_test IS NOT NULL))),
    CONSTRAINT permits_check3 CHECK (((decided_by IS NULL) OR (decided_by <> requested_by))),
    CONSTRAINT permits_check4 CHECK (((status <> ALL (ARRAY['APPROVED'::text, 'REJECTED'::text, 'CLOSED'::text])) OR (decided_at IS NOT NULL))),
    CONSTRAINT permits_check5 CHECK (((status <> 'REJECTED'::text) OR (decision_note IS NOT NULL))),
    CONSTRAINT permits_check6 CHECK (((status <> 'CLOSED'::text) OR ((closed_at IS NOT NULL) AND (close_note IS NOT NULL)))),
    CONSTRAINT permits_check7 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT permits_contractor_check CHECK (((contractor IS NULL) OR ((length(contractor) >= 2) AND (length(contractor) <= 160)))),
    CONSTRAINT permits_crew_check CHECK (((length(crew) >= 2) AND (length(crew) <= 300))),
    CONSTRAINT permits_gas_test_check CHECK ((length(gas_test) <= 300)),
    CONSTRAINT permits_isolation_points_check CHECK ((length(isolation_points) <= 500)),
    CONSTRAINT permits_kind_check CHECK ((kind = ANY (ARRAY['HOT_WORK'::text, 'CONFINED_SPACE'::text, 'WORK_AT_HEIGHT'::text, 'ELECTRICAL_ISOLATION'::text, 'EXCAVATION'::text, 'LIFTING'::text]))),
    CONSTRAINT permits_location_check CHECK (((length(location) >= 2) AND (length(location) <= 120))),
    CONSTRAINT permits_precautions_check CHECK (((length(precautions) >= 5) AND (length(precautions) <= 2000))),
    CONSTRAINT permits_scope_check CHECK ((scope = ANY (ARRAY['OUR_STAFF'::text, 'EXTERNAL'::text]))),
    CONSTRAINT permits_scope_contractor_check CHECK (((scope = 'EXTERNAL'::text) = (contractor IS NOT NULL))),
    CONSTRAINT permits_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'APPROVED'::text, 'REJECTED'::text, 'CLOSED'::text, 'CANCELLED'::text]))),
    CONSTRAINT permits_steps_check CHECK ((cardinality(steps) <= 30)),
    CONSTRAINT permits_work_check CHECK (((length(work) >= 5) AND (length(work) <= 1000)))
);


--
-- Name: risks; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.risks (
    id uuid NOT NULL,
    risk_no text NOT NULL,
    area text NOT NULL,
    activity text NOT NULL,
    hazard text NOT NULL,
    consequence text,
    likelihood integer NOT NULL,
    severity integer NOT NULL,
    score integer GENERATED ALWAYS AS ((likelihood * severity)) STORED,
    controls text NOT NULL,
    control_level text NOT NULL,
    residual_likelihood integer NOT NULL,
    residual_severity integer NOT NULL,
    residual_score integer GENERATED ALWAYS AS ((residual_likelihood * residual_severity)) STORED,
    owner_name text NOT NULL,
    review_on date NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    retire_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by text NOT NULL,
    updated_name text NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    aspect text DEFAULT 'SAFETY'::text NOT NULL,
    occasion text DEFAULT 'ROUTINE'::text NOT NULL,
    CONSTRAINT risks_activity_check CHECK (((length(activity) >= 2) AND (length(activity) <= 200))),
    CONSTRAINT risks_area_check CHECK (((length(area) >= 2) AND (length(area) <= 120))),
    CONSTRAINT risks_aspect_check CHECK ((aspect = ANY (ARRAY['SAFETY'::text, 'HEALTH'::text, 'ENVIRONMENT'::text]))),
    CONSTRAINT risks_check CHECK (((residual_likelihood * residual_severity) <= (likelihood * severity))),
    CONSTRAINT risks_check1 CHECK (((status <> 'RETIRED'::text) OR (retire_reason IS NOT NULL))),
    CONSTRAINT risks_consequence_check CHECK ((length(consequence) <= 300)),
    CONSTRAINT risks_control_level_check CHECK ((control_level = ANY (ARRAY['ELIMINATION'::text, 'SUBSTITUTION'::text, 'ENGINEERING'::text, 'ADMINISTRATIVE'::text, 'PPE'::text]))),
    CONSTRAINT risks_controls_check CHECK (((length(controls) >= 2) AND (length(controls) <= 1000))),
    CONSTRAINT risks_hazard_check CHECK (((length(hazard) >= 2) AND (length(hazard) <= 300))),
    CONSTRAINT risks_likelihood_check CHECK (((likelihood >= 1) AND (likelihood <= 5))),
    CONSTRAINT risks_occasion_check CHECK ((occasion = ANY (ARRAY['ROUTINE'::text, 'NON_ROUTINE'::text, 'EMERGENCY'::text, 'CONTRACTOR'::text, 'CHANGE'::text]))),
    CONSTRAINT risks_owner_name_check CHECK (((length(owner_name) >= 2) AND (length(owner_name) <= 120))),
    CONSTRAINT risks_residual_likelihood_check CHECK (((residual_likelihood >= 1) AND (residual_likelihood <= 5))),
    CONSTRAINT risks_residual_severity_check CHECK (((residual_severity >= 1) AND (residual_severity <= 5))),
    CONSTRAINT risks_severity_check CHECK (((severity >= 1) AND (severity <= 5))),
    CONSTRAINT risks_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'RETIRED'::text])))
);


--
-- Name: spills; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.spills (
    id uuid NOT NULL,
    spill_no text NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    location text NOT NULL,
    substance text NOT NULL,
    quantity numeric(12,3),
    unit text,
    cause text,
    cleanup text NOT NULL,
    reached_water boolean DEFAULT false NOT NULL,
    reported_to_epa boolean DEFAULT false NOT NULL,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT spills_cause_check CHECK (((cause IS NULL) OR (length(cause) <= 1000))),
    CONSTRAINT spills_check CHECK (((quantity IS NULL) = (unit IS NULL))),
    CONSTRAINT spills_cleanup_check CHECK (((length(cleanup) >= 2) AND (length(cleanup) <= 1000))),
    CONSTRAINT spills_location_check CHECK (((length(location) >= 2) AND (length(location) <= 120))),
    CONSTRAINT spills_quantity_check CHECK (((quantity IS NULL) OR (quantity > (0)::numeric))),
    CONSTRAINT spills_substance_check CHECK ((substance = ANY (ARRAY['CEMENT'::text, 'CLINKER'::text, 'DIESEL'::text, 'OIL'::text, 'CHEMICAL'::text, 'WASTE_WATER'::text, 'OTHER'::text]))),
    CONSTRAINT spills_unit_check CHECK (((unit IS NULL) OR (unit = ANY (ARRAY['KG'::text, 'TONNE'::text, 'LITRE'::text]))))
);


--
-- Name: standards; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.standards (
    id uuid NOT NULL,
    reference text NOT NULL,
    title text NOT NULL,
    authority text NOT NULL,
    requirement text NOT NULL,
    how_we_comply text,
    status text DEFAULT 'NOT_ASSESSED'::text NOT NULL,
    reviewed_on date,
    next_review_on date,
    owner_name text,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    removed_at timestamp with time zone,
    removed_by text,
    removed_name text,
    remove_reason text,
    departments text[] DEFAULT '{}'::text[] NOT NULL,
    CONSTRAINT standards_authority_check CHECK (((length(authority) >= 2) AND (length(authority) <= 160))),
    CONSTRAINT standards_check CHECK (((next_review_on IS NULL) OR (reviewed_on IS NULL) OR (next_review_on >= reviewed_on))),
    CONSTRAINT standards_departments_check CHECK ((departments <@ ARRAY['PRODUCTION'::text, 'LABORATORY'::text, 'MAINTENANCE'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE_GATE'::text, 'FLEET'::text, 'OFFICES'::text])),
    CONSTRAINT standards_how_we_comply_check CHECK ((length(how_we_comply) <= 1000)),
    CONSTRAINT standards_owner_name_check CHECK ((length(owner_name) <= 120)),
    CONSTRAINT standards_reference_check CHECK (((length(reference) >= 2) AND (length(reference) <= 80))),
    CONSTRAINT standards_remove_reason_check CHECK (((length(remove_reason) >= 3) AND (length(remove_reason) <= 500))),
    CONSTRAINT standards_removed_check CHECK (((removed_at IS NULL) = (remove_reason IS NULL))),
    CONSTRAINT standards_requirement_check CHECK (((length(requirement) >= 2) AND (length(requirement) <= 1000))),
    CONSTRAINT standards_status_check CHECK ((status = ANY (ARRAY['COMPLIANT'::text, 'PARTLY'::text, 'NOT_COMPLIANT'::text, 'NOT_ASSESSED'::text, 'WATCH'::text]))),
    CONSTRAINT standards_title_check CHECK (((length(title) >= 2) AND (length(title) <= 300)))
);


--
-- Name: toolbox_tasks; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.toolbox_tasks (
    id uuid NOT NULL,
    training_id uuid NOT NULL,
    seq smallint NOT NULL,
    task text NOT NULL,
    hazards text NOT NULL,
    controls text NOT NULL,
    CONSTRAINT toolbox_tasks_controls_check CHECK (((length(controls) >= 2) AND (length(controls) <= 500))),
    CONSTRAINT toolbox_tasks_hazards_check CHECK (((length(hazards) >= 2) AND (length(hazards) <= 500))),
    CONSTRAINT toolbox_tasks_seq_check CHECK (((seq >= 1) AND (seq <= 20))),
    CONSTRAINT toolbox_tasks_task_check CHECK (((length(task) >= 2) AND (length(task) <= 200)))
);


--
-- Name: training_attendees; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.training_attendees (
    id uuid NOT NULL,
    training_id uuid NOT NULL,
    person_ref text,
    name text NOT NULL,
    department text,
    CONSTRAINT training_attendees_department_check CHECK (((department IS NULL) OR (length(department) <= 120))),
    CONSTRAINT training_attendees_name_check CHECK (((length(name) >= 2) AND (length(name) <= 120))),
    CONSTRAINT training_attendees_person_ref_check CHECK (((person_ref IS NULL) OR (length(person_ref) <= 64)))
);


--
-- Name: trainings; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.trainings (
    id uuid NOT NULL,
    kind text NOT NULL,
    topic text NOT NULL,
    held_on date NOT NULL,
    facilitator text NOT NULL,
    attendees integer NOT NULL,
    note text,
    recorded_by text NOT NULL,
    recorded_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    departments text[] DEFAULT '{}'::text[] NOT NULL,
    method text,
    CONSTRAINT trainings_attendees_check CHECK (((attendees >= 1) AND (attendees <= 2000))),
    CONSTRAINT trainings_departments_check CHECK ((departments <@ ARRAY['PRODUCTION'::text, 'LABORATORY'::text, 'MAINTENANCE'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE_GATE'::text, 'FLEET'::text, 'OFFICES'::text])),
    CONSTRAINT trainings_facilitator_check CHECK (((length(facilitator) >= 2) AND (length(facilitator) <= 120))),
    CONSTRAINT trainings_kind_check CHECK ((kind = ANY (ARRAY['INDUCTION'::text, 'TOOLBOX_TALK'::text, 'FIRE_DRILL'::text, 'EVACUATION_DRILL'::text, 'FIRST_AID'::text, 'PPE'::text, 'CONFINED_SPACE'::text, 'WORK_AT_HEIGHT'::text, 'OTHER'::text]))),
    CONSTRAINT trainings_method_check CHECK (((method IS NULL) OR (method = ANY (ARRAY['CLASSROOM'::text, 'PRACTICAL'::text, 'ON_THE_JOB'::text, 'BRIEFING'::text, 'ONLINE'::text])))),
    CONSTRAINT trainings_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT trainings_topic_check CHECK (((length(topic) >= 2) AND (length(topic) <= 200)))
);


--
-- Name: waste_loads; Type: TABLE; Schema: hse; Owner: -
--

CREATE TABLE hse.waste_loads (
    id uuid NOT NULL,
    load_no text NOT NULL,
    waste_type text NOT NULL,
    description text NOT NULL,
    on_date date NOT NULL,
    truck_owner text NOT NULL,
    vehicle_id uuid,
    vehicle_reg text NOT NULL,
    contractor text,
    driver_name text,
    destination text NOT NULL,
    status text NOT NULL,
    tare_kg numeric(12,1),
    gross_kg numeric(12,1),
    net_kg numeric(12,1),
    weighed_in_at timestamp with time zone,
    weighed_in_name text,
    weighed_out_at timestamp with time zone,
    weighed_out_name text,
    note text,
    booked_by text NOT NULL,
    booked_name text NOT NULL,
    booked_at timestamp with time zone DEFAULT now() NOT NULL,
    cancel_reason text,
    CONSTRAINT waste_loads_cancel_reason_check CHECK (((cancel_reason IS NULL) OR (length(cancel_reason) <= 300))),
    CONSTRAINT waste_loads_check CHECK (((truck_owner = 'COMPANY'::text) = (vehicle_id IS NOT NULL))),
    CONSTRAINT waste_loads_check1 CHECK (((truck_owner = 'CONTRACTOR'::text) = (contractor IS NOT NULL))),
    CONSTRAINT waste_loads_check2 CHECK (((status <> ALL (ARRAY['DONE'::text, 'RECORDED'::text])) OR (net_kg IS NOT NULL))),
    CONSTRAINT waste_loads_check3 CHECK (((gross_kg IS NULL) OR (tare_kg IS NULL) OR (gross_kg > tare_kg))),
    CONSTRAINT waste_loads_contractor_check CHECK (((contractor IS NULL) OR ((length(contractor) >= 2) AND (length(contractor) <= 160)))),
    CONSTRAINT waste_loads_description_check CHECK (((length(description) >= 2) AND (length(description) <= 300))),
    CONSTRAINT waste_loads_destination_check CHECK (((length(destination) >= 2) AND (length(destination) <= 160))),
    CONSTRAINT waste_loads_driver_name_check CHECK (((driver_name IS NULL) OR (length(driver_name) <= 120))),
    CONSTRAINT waste_loads_gross_kg_check CHECK (((gross_kg IS NULL) OR (gross_kg > (0)::numeric))),
    CONSTRAINT waste_loads_net_kg_check CHECK (((net_kg IS NULL) OR (net_kg > (0)::numeric))),
    CONSTRAINT waste_loads_note_check CHECK (((note IS NULL) OR (length(note) <= 500))),
    CONSTRAINT waste_loads_status_check CHECK ((status = ANY (ARRAY['BOOKED'::text, 'WEIGHED_IN'::text, 'DONE'::text, 'RECORDED'::text, 'CANCELLED'::text]))),
    CONSTRAINT waste_loads_tare_kg_check CHECK (((tare_kg IS NULL) OR (tare_kg > (0)::numeric))),
    CONSTRAINT waste_loads_truck_owner_check CHECK ((truck_owner = ANY (ARRAY['COMPANY'::text, 'CONTRACTOR'::text]))),
    CONSTRAINT waste_loads_vehicle_reg_check CHECK (((length(vehicle_reg) >= 2) AND (length(vehicle_reg) <= 20))),
    CONSTRAINT waste_loads_waste_type_check CHECK ((waste_type = ANY (ARRAY['INDUSTRIAL'::text, 'OFFICE'::text])))
);


--
-- Name: inbox; Type: TABLE; Schema: integration; Owner: -
--

CREATE TABLE integration.inbox (
    message_id text NOT NULL,
    source text NOT NULL,
    message_type text NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL,
    outcome text
);


--
-- Name: adjustments; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.adjustments (
    id uuid NOT NULL,
    adj_no text NOT NULL,
    item_id uuid NOT NULL,
    location text NOT NULL,
    quantity numeric(19,3) NOT NULL,
    reason text NOT NULL,
    note text NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    approval_id uuid,
    CONSTRAINT adjustments_check CHECK (((status = 'PENDING'::text) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT adjustments_check1 CHECK (((decided_by IS NULL) OR (decided_by <> requested_by))),
    CONSTRAINT adjustments_location_check CHECK ((location = ANY (ARRAY['RAW_MATERIALS'::text, 'PRODUCTION'::text, 'FINISHED_GOODS'::text]))),
    CONSTRAINT adjustments_note_check CHECK (((length(note) >= 3) AND (length(note) <= 500))),
    CONSTRAINT adjustments_quantity_check CHECK ((quantity <> (0)::numeric)),
    CONSTRAINT adjustments_reason_check CHECK ((reason = ANY (ARRAY['OPENING'::text, 'SPILLAGE'::text, 'MOISTURE'::text, 'DAMAGE'::text, 'FOUND'::text, 'OTHER'::text]))),
    CONSTRAINT adjustments_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text])))
);


--
-- Name: balances; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.balances (
    item_id uuid NOT NULL,
    location text NOT NULL,
    quantity numeric(19,3) DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT balances_location_check CHECK ((location = ANY (ARRAY['RAW_MATERIALS'::text, 'PRODUCTION'::text, 'FINISHED_GOODS'::text, 'STORES'::text])))
);


--
-- Name: count_lines; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.count_lines (
    count_id uuid NOT NULL,
    item_id uuid NOT NULL,
    system_qty numeric(19,3) NOT NULL,
    counted_qty numeric(19,3) NOT NULL,
    CONSTRAINT count_lines_counted_qty_check CHECK ((counted_qty >= (0)::numeric))
);


--
-- Name: counts; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.counts (
    id uuid NOT NULL,
    count_no text NOT NULL,
    location text NOT NULL,
    status text DEFAULT 'SUBMITTED'::text NOT NULL,
    note text,
    counted_by text NOT NULL,
    counted_name text NOT NULL,
    counted_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    approval_id uuid,
    CONSTRAINT counts_check CHECK (((status = 'SUBMITTED'::text) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT counts_check1 CHECK (((decided_by IS NULL) OR (decided_by <> counted_by))),
    CONSTRAINT counts_location_check CHECK ((location = ANY (ARRAY['RAW_MATERIALS'::text, 'PRODUCTION'::text, 'FINISHED_GOODS'::text]))),
    CONSTRAINT counts_status_check CHECK ((status = ANY (ARRAY['SUBMITTED'::text, 'APPROVED'::text, 'REJECTED'::text])))
);


--
-- Name: disposals; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.disposals (
    id uuid NOT NULL,
    disposal_no text NOT NULL,
    item_id uuid NOT NULL,
    quantity numeric(19,3) NOT NULL,
    reason text NOT NULL,
    note text NOT NULL,
    dump_site text NOT NULL,
    wanted_on date NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    approval_id uuid,
    appointment_id uuid,
    appointment_no text,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    dumped_at timestamp with time zone,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    cancel_reason text,
    CONSTRAINT disposals_check CHECK (((status = ANY (ARRAY['PENDING'::text, 'CANCELLED'::text])) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT disposals_check1 CHECK (((decided_by IS NULL) OR (decided_by <> requested_by))),
    CONSTRAINT disposals_check2 CHECK (((status <> ALL (ARRAY['BOOKED'::text, 'DUMPED'::text])) OR (appointment_id IS NOT NULL))),
    CONSTRAINT disposals_check3 CHECK (((status <> 'DUMPED'::text) OR (dumped_at IS NOT NULL))),
    CONSTRAINT disposals_check4 CHECK (((status <> 'CANCELLED'::text) OR ((cancelled_at IS NOT NULL) AND (cancel_reason IS NOT NULL)))),
    CONSTRAINT disposals_dump_site_check CHECK (((length(dump_site) >= 2) AND (length(dump_site) <= 200))),
    CONSTRAINT disposals_note_check CHECK (((length(note) >= 3) AND (length(note) <= 500))),
    CONSTRAINT disposals_quantity_check CHECK (((quantity > (0)::numeric) AND (quantity <= (100000)::numeric))),
    CONSTRAINT disposals_reason_check CHECK ((reason = ANY (ARRAY['CONTAMINATED'::text, 'WET'::text, 'OFF_SPEC'::text, 'SWEEPINGS'::text, 'OTHER'::text]))),
    CONSTRAINT disposals_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'BOOKED'::text, 'DUMPED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: forecast_snapshots; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.forecast_snapshots (
    made_on date NOT NULL,
    item_id uuid NOT NULL,
    days integer NOT NULL,
    tonnes numeric(14,3) NOT NULL,
    method text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT forecast_snapshots_days_check CHECK (((days >= 1) AND (days <= 90))),
    CONSTRAINT forecast_snapshots_method_check CHECK (((length(method) >= 2) AND (length(method) <= 40))),
    CONSTRAINT forecast_snapshots_tonnes_check CHECK ((tonnes >= (0)::numeric))
);


--
-- Name: items; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.items (
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    kind text NOT NULL,
    uom text NOT NULL,
    sku text,
    kg_per_unit numeric(12,3),
    reorder_level numeric(19,3),
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    critical boolean DEFAULT false NOT NULL,
    CONSTRAINT items_check CHECK (((kind = 'FINISHED_GOOD'::text) = (sku IS NOT NULL))),
    CONSTRAINT items_check1 CHECK (((kind <> 'RAW_MATERIAL'::text) OR (uom = 'TONNE'::text))),
    CONSTRAINT items_check2 CHECK (((kind <> 'PACKAGING'::text) OR (uom = 'PIECE'::text))),
    CONSTRAINT items_check3 CHECK (((kind <> 'FINISHED_GOOD'::text) OR (uom = ANY (ARRAY['BAG'::text, 'TONNE'::text])))),
    CONSTRAINT items_check4 CHECK (((uom <> 'BAG'::text) OR (kg_per_unit IS NOT NULL))),
    CONSTRAINT items_code_check CHECK ((code ~ '^[A-Z0-9][A-Z0-9.-]{1,39}$'::text)),
    CONSTRAINT items_critical_spare_check CHECK (((NOT critical) OR (kind = 'SPARE'::text))),
    CONSTRAINT items_kg_per_unit_check CHECK ((kg_per_unit > (0)::numeric)),
    CONSTRAINT items_kind_check CHECK ((kind = ANY (ARRAY['RAW_MATERIAL'::text, 'PACKAGING'::text, 'FINISHED_GOOD'::text, 'SPARE'::text]))),
    CONSTRAINT items_name_check CHECK (((length(name) >= 2) AND (length(name) <= 120))),
    CONSTRAINT items_other_uom_check CHECK (((kind = 'SPARE'::text) OR (uom = ANY (ARRAY['TONNE'::text, 'BAG'::text, 'PIECE'::text])))),
    CONSTRAINT items_reorder_level_check CHECK ((reorder_level >= (0)::numeric)),
    CONSTRAINT items_spare_uom_check CHECK (((kind <> 'SPARE'::text) OR (uom = ANY (ARRAY['PIECE'::text, 'SET'::text, 'LITRE'::text, 'KG'::text, 'METRE'::text])))),
    CONSTRAINT items_uom_check CHECK ((uom = ANY (ARRAY['TONNE'::text, 'BAG'::text, 'PIECE'::text, 'SET'::text, 'LITRE'::text, 'KG'::text, 'METRE'::text])))
);


--
-- Name: loading_photos; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.loading_photos (
    id uuid NOT NULL,
    slip_id uuid NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    taken_by text NOT NULL,
    taken_name text NOT NULL,
    taken_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT loading_photos_bytes_check CHECK (((octet_length(bytes) >= 1) AND (octet_length(bytes) <= 3145728))),
    CONSTRAINT loading_photos_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text])))
);


--
-- Name: movements; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.movements (
    id bigint NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    item_id uuid NOT NULL,
    location text NOT NULL,
    kind text NOT NULL,
    quantity numeric(19,3) NOT NULL,
    balance_after numeric(19,3) NOT NULL,
    source_type text NOT NULL,
    source_id uuid NOT NULL,
    source_ref text,
    note text,
    actor_id text NOT NULL,
    actor_name text NOT NULL,
    CONSTRAINT movements_check CHECK (
CASE kind
    WHEN 'RECEIPT'::text THEN ((quantity > (0)::numeric) AND (location = ANY (ARRAY['RAW_MATERIALS'::text, 'STORES'::text])))
    WHEN 'CORRECTION'::text THEN (location = 'RAW_MATERIALS'::text)
    WHEN 'ISSUE'::text THEN (((quantity < (0)::numeric) AND (location = ANY (ARRAY['RAW_MATERIALS'::text, 'STORES'::text]))) OR ((quantity > (0)::numeric) AND (location = 'PRODUCTION'::text)))
    WHEN 'RETURN'::text THEN (((quantity < (0)::numeric) AND (location = 'PRODUCTION'::text)) OR ((quantity > (0)::numeric) AND (location = 'RAW_MATERIALS'::text)))
    WHEN 'CONSUMPTION'::text THEN ((quantity < (0)::numeric) AND (location = 'PRODUCTION'::text))
    WHEN 'LOSS'::text THEN ((quantity < (0)::numeric) AND (location = 'PRODUCTION'::text))
    WHEN 'OUTPUT'::text THEN ((quantity > (0)::numeric) AND (location = 'FINISHED_GOODS'::text))
    WHEN 'DISPATCH'::text THEN ((quantity < (0)::numeric) AND (location = 'FINISHED_GOODS'::text))
    WHEN 'SALES_RETURN'::text THEN ((quantity > (0)::numeric) AND (location = 'FINISHED_GOODS'::text))
    WHEN 'DISPOSAL'::text THEN ((quantity < (0)::numeric) AND (location = 'RAW_MATERIALS'::text))
    ELSE true
END),
    CONSTRAINT movements_kind_check CHECK ((kind = ANY (ARRAY['OPENING'::text, 'RECEIPT'::text, 'CORRECTION'::text, 'ISSUE'::text, 'RETURN'::text, 'CONSUMPTION'::text, 'LOSS'::text, 'OUTPUT'::text, 'DISPATCH'::text, 'ADJUSTMENT'::text, 'COUNT'::text, 'SALES_RETURN'::text, 'DISPOSAL'::text]))),
    CONSTRAINT movements_location_check CHECK ((location = ANY (ARRAY['RAW_MATERIALS'::text, 'PRODUCTION'::text, 'FINISHED_GOODS'::text, 'STORES'::text]))),
    CONSTRAINT movements_quantity_check CHECK ((quantity <> (0)::numeric))
);


--
-- Name: movements_id_seq; Type: SEQUENCE; Schema: inventory; Owner: -
--

CREATE SEQUENCE inventory.movements_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: movements_id_seq; Type: SEQUENCE OWNED BY; Schema: inventory; Owner: -
--

ALTER SEQUENCE inventory.movements_id_seq OWNED BY inventory.movements.id;


--
-- Name: planning_items; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.planning_items (
    item_id uuid NOT NULL,
    lead_time_days integer,
    order_multiple numeric(19,3),
    cover_days integer,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT planning_items_cover_days_check CHECK (((cover_days >= 0) AND (cover_days <= 60))),
    CONSTRAINT planning_items_lead_time_days_check CHECK (((lead_time_days >= 1) AND (lead_time_days <= 365))),
    CONSTRAINT planning_items_order_multiple_check CHECK ((order_multiple > (0)::numeric))
);


--
-- Name: planning_settings; Type: TABLE; Schema: inventory; Owner: -
--

CREATE TABLE inventory.planning_settings (
    id integer NOT NULL,
    service_level_pct numeric(4,1) NOT NULL,
    history_days integer NOT NULL,
    review_days integer NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT planning_settings_history_days_check CHECK (((history_days >= 28) AND (history_days <= 365))),
    CONSTRAINT planning_settings_id_check CHECK ((id = 1)),
    CONSTRAINT planning_settings_review_days_check CHECK (((review_days >= 1) AND (review_days <= 30))),
    CONSTRAINT planning_settings_service_level_pct_check CHECK (((service_level_pct >= (50)::numeric) AND (service_level_pct <= 99.9)))
);


--
-- Name: accounts; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.accounts (
    code text NOT NULL,
    name text NOT NULL,
    type text NOT NULL,
    normal_side text NOT NULL,
    purpose text,
    pms_code text,
    parent_code text,
    is_control boolean DEFAULT false NOT NULL,
    is_active boolean DEFAULT true NOT NULL,
    currency character(3),
    description text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT accounts_code_check CHECK ((code ~ '^[0-9]{3,8}$'::text)),
    CONSTRAINT accounts_normal_side_check CHECK ((normal_side = ANY (ARRAY['DEBIT'::text, 'CREDIT'::text]))),
    CONSTRAINT accounts_type_check CHECK ((type = ANY (ARRAY['ASSET'::text, 'LIABILITY'::text, 'EQUITY'::text, 'REVENUE'::text, 'EXPENSE'::text])))
);


--
-- Name: COLUMN accounts.pms_code; Type: COMMENT; Schema: ledger; Owner: -
--

COMMENT ON COLUMN ledger.accounts.pms_code IS 'Code of this account in PMS ledger exports (journals and transactions CSV).';


--
-- Name: fiscal_periods; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.fiscal_periods (
    period character(7) NOT NULL,
    fiscal_year integer NOT NULL,
    starts_on date NOT NULL,
    ends_on date NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    soft_closed_by text,
    soft_closed_name text,
    soft_closed_at timestamp with time zone,
    closed_by text,
    closed_name text,
    closed_at timestamp with time zone,
    reopened_by text,
    reopened_name text,
    reopened_at timestamp with time zone,
    note text,
    CONSTRAINT fiscal_periods_period_check CHECK ((period ~ '^[0-9]{4}-[0-9]{2}$'::text)),
    CONSTRAINT fiscal_periods_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'SOFT_CLOSED'::text, 'CLOSED'::text])))
);


--
-- Name: fx_rates; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.fx_rates (
    currency character(3) NOT NULL,
    rate_date date NOT NULL,
    rate numeric(18,8) NOT NULL,
    source text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT fx_rates_rate_check CHECK ((rate > (0)::numeric))
);


--
-- Name: journal_entries; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.journal_entries (
    id uuid NOT NULL,
    entry_no text NOT NULL,
    entry_date date NOT NULL,
    period character(7) NOT NULL,
    source_type text NOT NULL,
    source_id uuid,
    source_no text,
    memo text,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    total numeric(19,2) NOT NULL,
    reversal_of uuid,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT journal_entries_check CHECK (((period)::text = to_char((entry_date)::timestamp with time zone, 'YYYY-MM'::text))),
    CONSTRAINT journal_entries_total_check CHECK ((total > (0)::numeric))
);


--
-- Name: journal_lines; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.journal_lines (
    id bigint NOT NULL,
    entry_id uuid NOT NULL,
    line_no integer NOT NULL,
    entry_date date NOT NULL,
    account_code text NOT NULL,
    debit numeric(19,2) DEFAULT 0 NOT NULL,
    credit numeric(19,2) DEFAULT 0 NOT NULL,
    customer_id uuid,
    supplier_id uuid,
    sku text,
    cost_centre text,
    memo text,
    txn_currency character(3),
    txn_amount numeric(19,2),
    fx_rate numeric(18,8),
    CONSTRAINT journal_lines_check CHECK ((NOT ((debit > (0)::numeric) AND (credit > (0)::numeric)))),
    CONSTRAINT journal_lines_check1 CHECK (((debit > (0)::numeric) OR (credit > (0)::numeric))),
    CONSTRAINT journal_lines_credit_check CHECK ((credit >= (0)::numeric)),
    CONSTRAINT journal_lines_debit_check CHECK ((debit >= (0)::numeric))
);


--
-- Name: journal_lines_id_seq; Type: SEQUENCE; Schema: ledger; Owner: -
--

CREATE SEQUENCE ledger.journal_lines_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: journal_lines_id_seq; Type: SEQUENCE OWNED BY; Schema: ledger; Owner: -
--

ALTER SEQUENCE ledger.journal_lines_id_seq OWNED BY ledger.journal_lines.id;


--
-- Name: manual_journals; Type: TABLE; Schema: ledger; Owner: -
--

CREATE TABLE ledger.manual_journals (
    id uuid NOT NULL,
    journal_no text NOT NULL,
    entry_date date NOT NULL,
    memo text NOT NULL,
    lines jsonb NOT NULL,
    total numeric(19,2) NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    posted_entry_id uuid,
    posted_entry_no text,
    CONSTRAINT manual_journals_status_check CHECK ((status = ANY (ARRAY['PENDING_APPROVAL'::text, 'POSTED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: outbox; Type: TABLE; Schema: notifications; Owner: -
--

CREATE TABLE notifications.outbox (
    id uuid NOT NULL,
    channel text NOT NULL,
    recipient text NOT NULL,
    subject text,
    body text NOT NULL,
    related_type text,
    related_id uuid,
    dedupe_key text,
    status text NOT NULL,
    attempts integer DEFAULT 0 NOT NULL,
    last_error text,
    next_attempt_at timestamp with time zone DEFAULT now() NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    sent_at timestamp with time zone,
    CONSTRAINT outbox_channel_check CHECK ((channel = ANY (ARRAY['EMAIL'::text, 'SMS'::text]))),
    CONSTRAINT outbox_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'SENT'::text, 'FAILED'::text])))
);


--
-- Name: advance_applications; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.advance_applications (
    id uuid NOT NULL,
    advance_id uuid NOT NULL,
    bill_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    base_amount numeric(19,2) NOT NULL,
    entry_id uuid NOT NULL,
    applied_by text,
    applied_name text,
    applied_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT advance_applications_amount_check CHECK ((amount > (0)::numeric))
);


--
-- Name: advances; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.advances (
    id uuid NOT NULL,
    advance_no text NOT NULL,
    supplier_id uuid NOT NULL,
    currency character(3) NOT NULL,
    amount numeric(19,2) NOT NULL,
    fx_rate numeric(18,8),
    applied_total numeric(19,2) DEFAULT 0 NOT NULL,
    po_ref text,
    purpose text NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    approved_name text,
    approved_at timestamp with time zone,
    paid_ref text,
    paid_at timestamp with time zone,
    paid_entry_id uuid,
    paid_name text,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT advances_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT advances_check CHECK ((applied_total <= amount)),
    CONSTRAINT advances_status_check CHECK ((status = ANY (ARRAY['PENDING_APPROVAL'::text, 'APPROVED'::text, 'PAID'::text, 'CLOSED'::text, 'REJECTED'::text])))
);


--
-- Name: bill_files; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.bill_files (
    id uuid NOT NULL,
    bill_id uuid NOT NULL,
    kind text NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    content bytea NOT NULL,
    uploaded_by text,
    uploaded_name text,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT bill_files_kind_check CHECK ((kind = ANY (ARRAY['INVOICE'::text, 'WAYBILL'::text, 'WEIGHBRIDGE_TICKET'::text, 'OTHER'::text]))),
    CONSTRAINT bill_files_size_bytes_check CHECK ((size_bytes > 0))
);


--
-- Name: bill_lines; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.bill_lines (
    id uuid NOT NULL,
    bill_id uuid NOT NULL,
    line_no integer NOT NULL,
    description text NOT NULL,
    account_code text NOT NULL,
    grn_no text,
    sku text,
    quantity numeric(19,3) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    net_amount numeric(19,2) NOT NULL,
    tax_code text,
    tax_amount numeric(19,2) DEFAULT 0 NOT NULL,
    withhold boolean DEFAULT true NOT NULL,
    grn_cost numeric(19,2),
    fx_difference numeric(19,2),
    ppv numeric(19,2),
    landed_method text,
    CONSTRAINT bill_lines_landed_method_check CHECK ((landed_method = ANY (ARRAY['VALUE'::text, 'WEIGHT'::text, 'QUANTITY'::text])))
);


--
-- Name: COLUMN bill_lines.withhold; Type: COMMENT; Schema: payables; Owner: -
--

COMMENT ON COLUMN payables.bill_lines.withhold IS 'Withholding tax applies to this line (false for duties and other costs passed on at cost)';


--
-- Name: COLUMN bill_lines.grn_cost; Type: COMMENT; Schema: payables; Owner: -
--

COMMENT ON COLUMN payables.bill_lines.grn_cost IS 'Cedis that clear goods received not invoiced: the received cost of what this line bills';


--
-- Name: COLUMN bill_lines.ppv; Type: COMMENT; Schema: payables; Owner: -
--

COMMENT ON COLUMN payables.bill_lines.ppv IS 'Purchase price variance in cedis: bill price against the received cost';


--
-- Name: bill_taxes; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.bill_taxes (
    bill_id uuid NOT NULL,
    component text NOT NULL,
    rate numeric(7,4) NOT NULL,
    amount numeric(19,2) NOT NULL,
    input_account text NOT NULL
);


--
-- Name: bills; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.bills (
    id uuid NOT NULL,
    bill_no text NOT NULL,
    supplier_invoice_no text NOT NULL,
    supplier_id uuid NOT NULL,
    bill_date date NOT NULL,
    due_date date NOT NULL,
    currency character(3) NOT NULL,
    fx_rate numeric(18,8) NOT NULL,
    subtotal numeric(19,2) NOT NULL,
    tax_total numeric(19,2) NOT NULL,
    total numeric(19,2) NOT NULL,
    wht_rate numeric(7,4) DEFAULT 0 NOT NULL,
    wht_amount numeric(19,2) DEFAULT 0 NOT NULL,
    wht_withheld numeric(19,2) DEFAULT 0 NOT NULL,
    paid_total numeric(19,2) DEFAULT 0 NOT NULL,
    status text NOT NULL,
    match_status text DEFAULT 'NOT_REQUIRED'::text NOT NULL,
    match_notes text,
    po_ref text,
    notes text,
    approval_request_id uuid,
    posted_entry_id uuid,
    approved_name text,
    approved_at timestamp with time zone,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    credited_total numeric(19,2) DEFAULT 0 NOT NULL,
    advance_applied numeric(19,2) DEFAULT 0 NOT NULL,
    hold_reason text,
    held_at timestamp with time zone,
    release_kind text,
    release_ref text,
    release_note text,
    released_by text,
    released_name text,
    released_at timestamp with time zone,
    void_reason text,
    voided_name text,
    voided_at timestamp with time zone,
    relief_licence_no text,
    waiting_for_trucks text,
    waiting_since timestamp with time zone,
    CONSTRAINT bills_check CHECK ((total = (subtotal + tax_total))),
    CONSTRAINT bills_fx_rate_check CHECK ((fx_rate > (0)::numeric)),
    CONSTRAINT bills_match_status_check CHECK ((match_status = ANY (ARRAY['NOT_REQUIRED'::text, 'MATCHED'::text, 'VARIANCE'::text, 'NO_GRN'::text]))),
    CONSTRAINT bills_release_kind_check CHECK ((release_kind = ANY (ARRAY['CREDIT_NOTE'::text, 'PO_AMENDMENT'::text]))),
    CONSTRAINT bills_relief_licence_no_check CHECK (((relief_licence_no IS NULL) OR ((length(relief_licence_no) >= 3) AND (length(relief_licence_no) <= 60)))),
    CONSTRAINT bills_settled_check CHECK (((paid_total + credited_total) <= total)),
    CONSTRAINT bills_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'ON_HOLD'::text, 'PENDING_APPROVAL'::text, 'POSTED'::text, 'PART_PAID'::text, 'PAID'::text, 'REJECTED'::text, 'VOID'::text]))),
    CONSTRAINT bills_total_check CHECK ((total > (0)::numeric))
);


--
-- Name: debit_notes; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.debit_notes (
    id uuid NOT NULL,
    note_no text NOT NULL,
    supplier_id uuid NOT NULL,
    bill_id uuid NOT NULL,
    supplier_credit_ref text NOT NULL,
    note_date date NOT NULL,
    currency character(3) NOT NULL,
    fx_rate numeric(18,8) NOT NULL,
    net_amount numeric(19,2) NOT NULL,
    tax_amount numeric(19,2) DEFAULT 0 NOT NULL,
    total numeric(19,2) NOT NULL,
    account_code text NOT NULL,
    reason text NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    posted_entry_id uuid,
    approved_name text,
    approved_at timestamp with time zone,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT debit_notes_check CHECK ((total = (net_amount + tax_amount))),
    CONSTRAINT debit_notes_fx_rate_check CHECK ((fx_rate > (0)::numeric)),
    CONSTRAINT debit_notes_net_amount_check CHECK ((net_amount > (0)::numeric)),
    CONSTRAINT debit_notes_status_check CHECK ((status = ANY (ARRAY['WAITING_BILL'::text, 'PENDING_APPROVAL'::text, 'POSTED'::text, 'REJECTED'::text, 'CANCELLED'::text]))),
    CONSTRAINT debit_notes_tax_amount_check CHECK ((tax_amount >= (0)::numeric))
);


--
-- Name: goods_received; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.goods_received (
    id uuid NOT NULL,
    grn_no text NOT NULL,
    po_ref text,
    supplier_id uuid NOT NULL,
    received_on date NOT NULL,
    currency character(3) NOT NULL,
    fx_rate numeric(18,8) NOT NULL,
    txn_total numeric(19,2) NOT NULL,
    base_total numeric(19,2) NOT NULL,
    inventory_account text NOT NULL,
    lines jsonb NOT NULL,
    posted_entry_id uuid,
    received_by text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    ticket_no text,
    voided_at timestamp with time zone,
    void_reason text
);


--
-- Name: grn_returns; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.grn_returns (
    id uuid NOT NULL,
    return_no text NOT NULL,
    grn_id uuid NOT NULL,
    sku text,
    quantity numeric(19,3) NOT NULL,
    base_amount numeric(19,2) DEFAULT 0 NOT NULL,
    reason text NOT NULL,
    entry_id uuid,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT grn_returns_quantity_check CHECK ((quantity > (0)::numeric))
);


--
-- Name: landed_cost_allocations; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.landed_cost_allocations (
    id uuid NOT NULL,
    bill_id uuid NOT NULL,
    line_no integer NOT NULL,
    grn_no text NOT NULL,
    method text NOT NULL,
    basis numeric(19,4) NOT NULL,
    share numeric(9,6) NOT NULL,
    txn_amount numeric(19,2) NOT NULL,
    base_amount numeric(19,2) NOT NULL,
    inventory_account text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    on_hand_share numeric(9,6),
    to_stock numeric(19,2),
    to_cost_of_sales numeric(19,2),
    CONSTRAINT landed_cost_allocations_method_check CHECK ((method = ANY (ARRAY['VALUE'::text, 'WEIGHT'::text, 'QUANTITY'::text]))),
    CONSTRAINT landed_cost_allocations_on_hand_share_check CHECK (((on_hand_share >= (0)::numeric) AND (on_hand_share <= (1)::numeric))),
    CONSTRAINT landed_cost_allocations_share_check CHECK (((share > (0)::numeric) AND (share <= (1)::numeric)))
);


--
-- Name: payment_run_items; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.payment_run_items (
    id uuid NOT NULL,
    run_id uuid NOT NULL,
    bill_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    currency character(3) NOT NULL,
    amount numeric(19,2) NOT NULL,
    wht_amount numeric(19,2) NOT NULL,
    net_amount numeric(19,2) NOT NULL,
    status text NOT NULL,
    payout_ref text,
    paid_at timestamp with time zone,
    paid_entry_id uuid,
    payment_fx_rate numeric(18,8),
    CONSTRAINT payment_run_items_payment_fx_rate_check CHECK ((payment_fx_rate > (0)::numeric)),
    CONSTRAINT payment_run_items_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'PAID'::text, 'FAILED'::text])))
);


--
-- Name: payment_runs; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.payment_runs (
    id uuid NOT NULL,
    run_no text NOT NULL,
    run_date date NOT NULL,
    status text NOT NULL,
    total numeric(19,2) DEFAULT 0 NOT NULL,
    wht_total numeric(19,2) DEFAULT 0 NOT NULL,
    net_total numeric(19,2) DEFAULT 0 NOT NULL,
    approval_request_id uuid,
    approved_name text,
    approved_at timestamp with time zone,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    cancellation_reason text,
    CONSTRAINT payment_runs_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'PENDING_APPROVAL'::text, 'APPROVED'::text, 'PROCESSING'::text, 'COMPLETED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: ppv_closes; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.ppv_closes (
    id uuid NOT NULL,
    period character(7) NOT NULL,
    ppv_total numeric(19,2) NOT NULL,
    to_inventory numeric(19,2) DEFAULT 0 NOT NULL,
    to_cost_of_sales numeric(19,2) NOT NULL,
    entry_id uuid NOT NULL,
    closed_by text,
    closed_name text,
    closed_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: supplier_files; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.supplier_files (
    id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    kind text NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    content bytea NOT NULL,
    uploaded_by text,
    uploaded_name text,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_files_kind_check CHECK ((kind = 'WHT_EXEMPTION'::text))
);


--
-- Name: suppliers; Type: TABLE; Schema: payables; Owner: -
--

CREATE TABLE payables.suppliers (
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    tin text,
    category text DEFAULT 'OTHER'::text NOT NULL,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    terms_days integer DEFAULT 30 NOT NULL,
    wht_type text DEFAULT 'GOODS'::text NOT NULL,
    resident boolean DEFAULT true NOT NULL,
    vat_registered boolean DEFAULT false NOT NULL,
    email text,
    phone text,
    address text,
    bank_name text,
    bank_account text,
    momo_number text,
    default_expense_account text,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    wht_exempt boolean DEFAULT false NOT NULL,
    wht_exempt_cert_no text,
    wht_exempt_expires_on date,
    wht_rate_override numeric(5,2),
    CONSTRAINT suppliers_category_check CHECK ((category = ANY (ARRAY['RAW_MATERIAL'::text, 'ENERGY'::text, 'PACKAGING'::text, 'SERVICES'::text, 'LOGISTICS'::text, 'SPARES'::text, 'OTHER'::text]))),
    CONSTRAINT suppliers_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'BLOCKED'::text, 'CLOSED'::text]))),
    CONSTRAINT suppliers_wht_rate_override_check CHECK (((wht_rate_override IS NULL) OR ((wht_rate_override >= (0)::numeric) AND (wht_rate_override <= (30)::numeric)))),
    CONSTRAINT suppliers_wht_type_check CHECK ((wht_type = ANY (ARRAY['GOODS'::text, 'SERVICES'::text, 'WORKS'::text])))
);


--
-- Name: audit_log_seq; Type: SEQUENCE; Schema: platform; Owner: -
--

CREATE SEQUENCE platform.audit_log_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: executive_cases; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.executive_cases (
    exception_key text NOT NULL,
    owner_id text NOT NULL,
    owner_name text NOT NULL,
    due_date date NOT NULL,
    next_action text NOT NULL,
    status text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT executive_cases_next_action_check CHECK (((length(next_action) >= 5) AND (length(next_action) <= 500))),
    CONSTRAINT executive_cases_status_check CHECK ((status = ANY (ARRAY['IN_PROGRESS'::text, 'ACKNOWLEDGED'::text])))
);


--
-- Name: idempotency_keys; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.idempotency_keys (
    scope text NOT NULL,
    key text NOT NULL,
    request_hash character(64) NOT NULL,
    response jsonb,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: number_series; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.number_series (
    series text NOT NULL,
    year integer NOT NULL,
    next_no bigint DEFAULT 1 NOT NULL
);


--
-- Name: request_log; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.request_log (
    id bigint NOT NULL,
    at timestamp with time zone DEFAULT now() NOT NULL,
    actor_id text,
    actor_name text,
    roles text,
    client_id text,
    method text NOT NULL,
    path text NOT NULL,
    status integer NOT NULL,
    duration_ms integer NOT NULL,
    ip text,
    user_agent text,
    request_id text,
    CONSTRAINT request_log_path_check CHECK ((length(path) <= 300)),
    CONSTRAINT request_log_user_agent_check CHECK ((length(user_agent) <= 200))
);


--
-- Name: request_log_id_seq; Type: SEQUENCE; Schema: platform; Owner: -
--

CREATE SEQUENCE platform.request_log_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: request_log_id_seq; Type: SEQUENCE OWNED BY; Schema: platform; Owner: -
--

ALTER SEQUENCE platform.request_log_id_seq OWNED BY platform.request_log.id;


--
-- Name: settings; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.settings (
    key text NOT NULL,
    value text NOT NULL,
    updated_by text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: shedlock; Type: TABLE; Schema: platform; Owner: -
--

CREATE TABLE platform.shedlock (
    name character varying(64) NOT NULL,
    lock_until timestamp without time zone NOT NULL,
    locked_at timestamp without time zone NOT NULL,
    locked_by character varying(255) NOT NULL
);


--
-- Name: access_links; Type: TABLE; Schema: portal; Owner: -
--

CREATE TABLE portal.access_links (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    token_hash character(64) NOT NULL,
    token_prefix text NOT NULL,
    sent_to text,
    expires_at timestamp with time zone NOT NULL,
    revoked_at timestamp with time zone,
    last_opened_at timestamp with time zone,
    open_count integer DEFAULT 0 NOT NULL,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: price_changes; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.price_changes (
    id uuid NOT NULL,
    change_no text NOT NULL,
    price_list_id uuid NOT NULL,
    effective_from date NOT NULL,
    items jsonb NOT NULL,
    reason text,
    status text NOT NULL,
    approval_request_id uuid,
    requested_by text,
    requested_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT price_changes_status_check CHECK ((status = ANY (ARRAY['PENDING_APPROVAL'::text, 'APPLIED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: price_list_items; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.price_list_items (
    id uuid NOT NULL,
    price_list_id uuid NOT NULL,
    sku text NOT NULL,
    uom text NOT NULL,
    min_qty numeric(19,3) DEFAULT 0 NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    tax_code text,
    valid_from date NOT NULL,
    valid_to date,
    CONSTRAINT price_list_items_check CHECK (((valid_to IS NULL) OR (valid_to >= valid_from))),
    CONSTRAINT price_list_items_unit_price_check CHECK ((unit_price > (0)::numeric))
);


--
-- Name: price_lists; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.price_lists (
    id uuid NOT NULL,
    code text NOT NULL,
    name text NOT NULL,
    currency character(3) DEFAULT 'GHS'::bpchar NOT NULL,
    segment text,
    customer_id uuid,
    priority integer DEFAULT 0 NOT NULL,
    status text DEFAULT 'ACTIVE'::text NOT NULL,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT price_lists_status_check CHECK ((status = ANY (ARRAY['ACTIVE'::text, 'RETIRED'::text])))
);


--
-- Name: products; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.products (
    sku text NOT NULL,
    name text NOT NULL,
    category text NOT NULL,
    base_uom text NOT NULL,
    kg_per_unit numeric(12,3),
    revenue_purpose text NOT NULL,
    tax_code text DEFAULT 'STD'::text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    source text DEFAULT 'LOCAL'::text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT products_base_uom_check CHECK ((base_uom = ANY (ARRAY['BAG'::text, 'TONNE'::text, 'KG'::text, 'TRIP'::text, 'EACH'::text]))),
    CONSTRAINT products_category_check CHECK ((category = ANY (ARRAY['CEMENT_BAGGED'::text, 'CEMENT_BULK'::text, 'SERVICE'::text, 'OTHER'::text])))
);


--
-- Name: tax_codes; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.tax_codes (
    code text NOT NULL,
    name text NOT NULL,
    description text,
    active boolean DEFAULT true NOT NULL
);


--
-- Name: tax_components; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.tax_components (
    tax_code text NOT NULL,
    seq integer NOT NULL,
    component text NOT NULL,
    rate numeric(7,4) NOT NULL,
    compound boolean DEFAULT false NOT NULL,
    output_purpose text NOT NULL,
    input_purpose text,
    CONSTRAINT tax_components_rate_check CHECK ((rate >= (0)::numeric))
);


--
-- Name: wht_exemptions; Type: TABLE; Schema: pricing; Owner: -
--

CREATE TABLE pricing.wht_exemptions (
    id uuid NOT NULL,
    certificate_no text NOT NULL,
    valid_from date NOT NULL,
    valid_to date NOT NULL,
    notes text,
    file_name text,
    content_type text,
    size_bytes integer,
    content bytea,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    revoked_at timestamp with time zone,
    revoked_name text,
    revoke_reason text,
    expiry_alerted date,
    CONSTRAINT wht_exemptions_check CHECK ((valid_to >= valid_from))
);


--
-- Name: budgets; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.budgets (
    department text NOT NULL,
    year integer NOT NULL,
    amount numeric(19,2) NOT NULL,
    updated_by text NOT NULL,
    updated_name text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT budgets_amount_check CHECK (((amount >= (0)::numeric) AND (amount <= ('100000000000'::bigint)::numeric))),
    CONSTRAINT budgets_department_check CHECK ((department = ANY (ARRAY['PRODUCTION'::text, 'MAINTENANCE'::text, 'QUALITY'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE'::text, 'FLEET'::text, 'HSE'::text, 'SALES'::text, 'FINANCE'::text, 'ADMIN'::text, 'CORPORATE'::text, 'MANAGEMENT'::text]))),
    CONSTRAINT budgets_year_check CHECK (((year >= 2020) AND (year <= 2100)))
);


--
-- Name: category_accounts; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.category_accounts (
    category text NOT NULL,
    supplier_cat text NOT NULL,
    account_code text,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT category_accounts_account_code_check CHECK ((account_code ~ '^[0-9]{3,8}$'::text)),
    CONSTRAINT category_accounts_category_check CHECK ((category = ANY (ARRAY['RAW_MATERIALS'::text, 'PACKAGING'::text, 'FUEL'::text, 'SPARES'::text, 'CONSUMABLES'::text, 'SERVICES'::text, 'LOGISTICS'::text, 'CAPEX'::text]))),
    CONSTRAINT category_accounts_supplier_cat_check CHECK ((supplier_cat = ANY (ARRAY['RAW_MATERIAL'::text, 'ENERGY'::text, 'PACKAGING'::text, 'SERVICES'::text, 'LOGISTICS'::text, 'SPARES'::text, 'OTHER'::text])))
);


--
-- Name: delivery_appointments; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.delivery_appointments (
    id uuid NOT NULL,
    appointment_no text NOT NULL,
    order_id uuid NOT NULL,
    order_line_id uuid NOT NULL,
    vehicle_reg text NOT NULL,
    vehicle_key text GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]'::text, ''::text, 'g'::text))) STORED,
    driver_name text NOT NULL,
    driver_phone text NOT NULL,
    expected_quantity numeric(19,3) NOT NULL,
    arrival_from timestamp with time zone NOT NULL,
    arrival_to timestamp with time zone NOT NULL,
    status text NOT NULL,
    exception_reason text,
    exception_requested_by text,
    exception_approved_by text,
    exception_approved_name text,
    exception_approved_at timestamp with time zone,
    cancellation_reason text,
    gate_pass_id uuid,
    ticket_id uuid,
    received_quantity numeric(19,3),
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    arrived_at timestamp with time zone,
    received_at timestamp with time zone,
    departed_at timestamp with time zone,
    refusal_reason text,
    refused_at timestamp with time zone,
    gate_counted_quantity numeric(19,3),
    gate_counted_at timestamp with time zone,
    gate_counted_name text,
    CONSTRAINT delivery_appointments_check CHECK ((arrival_to > arrival_from)),
    CONSTRAINT delivery_appointments_expected_quantity_check CHECK ((expected_quantity > (0)::numeric)),
    CONSTRAINT delivery_appointments_gate_counted_quantity_check CHECK (((gate_counted_quantity IS NULL) OR (gate_counted_quantity > (0)::numeric))),
    CONSTRAINT delivery_appointments_status_check CHECK ((status = ANY (ARRAY['SCHEDULED'::text, 'AWAITING_EXCEPTION'::text, 'ARRIVED'::text, 'RECEIVED'::text, 'COMPLETED'::text, 'CANCELLED'::text, 'VOIDED'::text, 'REFUSED'::text])))
);


--
-- Name: files; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.files (
    id uuid NOT NULL,
    subject_type text NOT NULL,
    subject_id uuid NOT NULL,
    kind text DEFAULT 'OTHER'::text NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    size_bytes integer NOT NULL,
    sha256 text NOT NULL,
    data bytea NOT NULL,
    expires_on date,
    uploaded_by text NOT NULL,
    uploaded_name text NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT files_check CHECK (((expires_on IS NULL) OR (subject_type = 'SUPPLIER'::text))),
    CONSTRAINT files_check1 CHECK (((kind = 'OTHER'::text) OR (subject_type = 'SUPPLIER'::text))),
    CONSTRAINT files_content_type_check CHECK ((content_type = ANY (ARRAY['application/pdf'::text, 'image/jpeg'::text, 'image/png'::text, 'image/webp'::text]))),
    CONSTRAINT files_file_name_check CHECK (((length(file_name) >= 1) AND (length(file_name) <= 120))),
    CONSTRAINT files_kind_check CHECK ((kind = ANY (ARRAY['REGISTRATION'::text, 'TIN'::text, 'VAT'::text, 'CONTRACT'::text, 'INSURANCE'::text, 'OTHER'::text]))),
    CONSTRAINT files_size_bytes_check CHECK (((size_bytes >= 1) AND (size_bytes <= 5242880))),
    CONSTRAINT files_subject_type_check CHECK ((subject_type = ANY (ARRAY['REQUISITION'::text, 'QUOTE'::text, 'ORDER'::text, 'RECEIPT'::text, 'INVOICE'::text, 'SUPPLIER'::text])))
);


--
-- Name: invoice_lines; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.invoice_lines (
    invoice_id uuid NOT NULL,
    order_line_id uuid NOT NULL,
    quantity numeric(19,3) NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    CONSTRAINT invoice_lines_quantity_check CHECK ((quantity > (0)::numeric)),
    CONSTRAINT invoice_lines_unit_price_check CHECK ((unit_price > (0)::numeric))
);


--
-- Name: invoices; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.invoices (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    invoice_no text NOT NULL,
    invoice_date date NOT NULL,
    printed_total numeric(19,2) NOT NULL,
    net_total numeric(19,2) NOT NULL,
    vat_total numeric(19,2) NOT NULL,
    computed_total numeric(19,2) NOT NULL,
    bill_id uuid,
    bill_no text,
    match_note text NOT NULL,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    status text DEFAULT 'RECORDED'::text NOT NULL,
    hold_reasons text,
    rejected_by text,
    rejected_name text,
    rejected_at timestamp with time zone,
    reject_reason text,
    superseded_at timestamp with time zone,
    superseded_by text,
    superseded_reason text,
    CONSTRAINT invoices_bill_check CHECK (((status = 'RECORDED'::text) = ((bill_id IS NOT NULL) AND (bill_no IS NOT NULL)))),
    CONSTRAINT invoices_computed_total_check CHECK ((computed_total >= (0)::numeric)),
    CONSTRAINT invoices_hold_check CHECK (((status <> 'ON_HOLD'::text) OR (hold_reasons IS NOT NULL))),
    CONSTRAINT invoices_hold_reasons_check CHECK ((length(hold_reasons) <= 2000)),
    CONSTRAINT invoices_invoice_no_check CHECK (((length(invoice_no) >= 1) AND (length(invoice_no) <= 60))),
    CONSTRAINT invoices_net_total_check CHECK ((net_total >= (0)::numeric)),
    CONSTRAINT invoices_printed_total_check CHECK ((printed_total > (0)::numeric)),
    CONSTRAINT invoices_reject_reason_check CHECK ((length(reject_reason) <= 500)),
    CONSTRAINT invoices_rejected_check CHECK (((status <> 'REJECTED'::text) OR ((reject_reason IS NOT NULL) AND (rejected_by IS NOT NULL) AND (rejected_at IS NOT NULL)))),
    CONSTRAINT invoices_status_check CHECK ((status = ANY (ARRAY['RECORDED'::text, 'ON_HOLD'::text, 'REJECTED'::text]))),
    CONSTRAINT invoices_vat_total_check CHECK ((vat_total >= (0)::numeric))
);


--
-- Name: order_lines; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.order_lines (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    line_no integer NOT NULL,
    requisition_line_id uuid NOT NULL,
    description text NOT NULL,
    quantity numeric(19,3) NOT NULL,
    unit text NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    net numeric(19,2) NOT NULL,
    item_id uuid,
    receive_method text NOT NULL,
    CONSTRAINT order_lines_description_check CHECK (((length(description) >= 2) AND (length(description) <= 200))),
    CONSTRAINT order_lines_line_no_check CHECK (((line_no >= 1) AND (line_no <= 30))),
    CONSTRAINT order_lines_net_check CHECK ((net >= (0)::numeric)),
    CONSTRAINT order_lines_quantity_check CHECK ((quantity > (0)::numeric)),
    CONSTRAINT order_lines_receive_method_check CHECK ((receive_method = ANY (ARRAY['WEIGHBRIDGE'::text, 'STORE'::text, 'SERVICE'::text]))),
    CONSTRAINT order_lines_unit_check CHECK ((unit = ANY (ARRAY['TONNE'::text, 'BAG'::text, 'PIECE'::text, 'SET'::text, 'LITRE'::text, 'KG'::text, 'METRE'::text, 'BOX'::text, 'DRUM'::text, 'LOT'::text, 'JOB'::text]))),
    CONSTRAINT order_lines_unit_price_check CHECK ((unit_price > (0)::numeric))
);


--
-- Name: orders; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.orders (
    id uuid NOT NULL,
    po_no text NOT NULL,
    requisition_id uuid NOT NULL,
    quote_id uuid,
    supplier_id uuid NOT NULL,
    status text NOT NULL,
    currency text NOT NULL,
    fx_rate numeric(18,8) NOT NULL,
    subtotal numeric(19,2) NOT NULL,
    vat_rate numeric(5,2) NOT NULL,
    vat_amount numeric(19,2) NOT NULL,
    total numeric(19,2) NOT NULL,
    subtotal_ghs numeric(19,2) NOT NULL,
    total_ghs numeric(19,2) NOT NULL,
    estimate_ghs numeric(19,2) NOT NULL,
    delivery_site text NOT NULL,
    deliver_by date NOT NULL,
    incoterm text,
    payment_terms_days integer NOT NULL,
    advance_pct numeric(5,2) DEFAULT 0 NOT NULL,
    terms text,
    direct_reason text,
    award_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    issued_by text,
    issued_name text,
    issued_at timestamp with time zone,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    close_reason text,
    closed_by text,
    closed_name text,
    closed_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT orders_advance_pct_check CHECK (((advance_pct >= (0)::numeric) AND (advance_pct <= (100)::numeric))),
    CONSTRAINT orders_award_reason_check CHECK ((length(award_reason) <= 500)),
    CONSTRAINT orders_cancel_reason_check CHECK ((length(cancel_reason) <= 500)),
    CONSTRAINT orders_check CHECK (((status <> 'REJECTED'::text) OR (decision_note IS NOT NULL))),
    CONSTRAINT orders_check1 CHECK (((status <> 'CANCELLED'::text) OR (cancel_reason IS NOT NULL))),
    CONSTRAINT orders_check2 CHECK (((status <> 'CLOSED'::text) OR (close_reason IS NOT NULL))),
    CONSTRAINT orders_check3 CHECK (((status <> ALL (ARRAY['ISSUED'::text, 'PART_RECEIVED'::text, 'RECEIVED'::text])) OR (issued_at IS NOT NULL))),
    CONSTRAINT orders_close_reason_check CHECK ((length(close_reason) <= 500)),
    CONSTRAINT orders_currency_check CHECK ((currency = ANY (ARRAY['GHS'::text, 'USD'::text, 'EUR'::text]))),
    CONSTRAINT orders_decision_note_check CHECK ((length(decision_note) <= 500)),
    CONSTRAINT orders_delivery_site_check CHECK (((length(delivery_site) >= 2) AND (length(delivery_site) <= 160))),
    CONSTRAINT orders_direct_reason_check CHECK ((length(direct_reason) <= 500)),
    CONSTRAINT orders_estimate_ghs_check CHECK ((estimate_ghs >= (0)::numeric)),
    CONSTRAINT orders_fx_rate_check CHECK ((fx_rate > (0)::numeric)),
    CONSTRAINT orders_incoterm_check CHECK ((incoterm = ANY (ARRAY['EXW'::text, 'FCA'::text, 'FOB'::text, 'CFR'::text, 'CIF'::text, 'DAP'::text, 'DDP'::text]))),
    CONSTRAINT orders_payment_terms_days_check CHECK (((payment_terms_days >= 0) AND (payment_terms_days <= 365))),
    CONSTRAINT orders_status_check CHECK ((status = ANY (ARRAY['AWAITING_APPROVAL'::text, 'APPROVED'::text, 'ISSUED'::text, 'PART_RECEIVED'::text, 'RECEIVED'::text, 'CLOSED'::text, 'REJECTED'::text, 'CANCELLED'::text]))),
    CONSTRAINT orders_subtotal_check CHECK ((subtotal >= (0)::numeric)),
    CONSTRAINT orders_subtotal_ghs_check CHECK ((subtotal_ghs >= (0)::numeric)),
    CONSTRAINT orders_terms_check CHECK ((length(terms) <= 2000)),
    CONSTRAINT orders_total_check CHECK ((total >= (0)::numeric)),
    CONSTRAINT orders_total_ghs_check CHECK ((total_ghs >= (0)::numeric)),
    CONSTRAINT orders_vat_amount_check CHECK ((vat_amount >= (0)::numeric)),
    CONSTRAINT orders_vat_rate_check CHECK ((vat_rate = ANY (ARRAY[(0)::numeric, (20)::numeric])))
);


--
-- Name: quote_lines; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.quote_lines (
    quote_id uuid NOT NULL,
    requisition_line_id uuid NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    CONSTRAINT quote_lines_unit_price_check CHECK ((unit_price > (0)::numeric))
);


--
-- Name: quote_requests; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.quote_requests (
    id uuid NOT NULL,
    rfq_no text NOT NULL,
    requisition_id uuid NOT NULL,
    closes_on date NOT NULL,
    note text,
    status text DEFAULT 'OPEN'::text NOT NULL,
    awarded_supplier uuid,
    award_reason text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    cancel_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT quote_requests_award_reason_check CHECK ((length(award_reason) <= 500)),
    CONSTRAINT quote_requests_cancel_reason_check CHECK ((length(cancel_reason) <= 500)),
    CONSTRAINT quote_requests_check CHECK (((status <> 'AWARDED'::text) OR (awarded_supplier IS NOT NULL))),
    CONSTRAINT quote_requests_check1 CHECK (((status <> 'CANCELLED'::text) OR (cancel_reason IS NOT NULL))),
    CONSTRAINT quote_requests_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT quote_requests_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'AWARDED'::text, 'CANCELLED'::text])))
);


--
-- Name: quotes; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.quotes (
    id uuid NOT NULL,
    quote_request_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    status text DEFAULT 'REQUESTED'::text NOT NULL,
    currency text,
    total numeric(19,2),
    delivery_days integer,
    payment_terms text,
    valid_until date,
    note text,
    recorded_by text,
    recorded_name text,
    recorded_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT quotes_check CHECK (((status <> 'RECEIVED'::text) OR ((currency IS NOT NULL) AND (total IS NOT NULL) AND (delivery_days IS NOT NULL)))),
    CONSTRAINT quotes_currency_check CHECK ((currency = ANY (ARRAY['GHS'::text, 'USD'::text, 'EUR'::text]))),
    CONSTRAINT quotes_delivery_days_check CHECK (((delivery_days >= 0) AND (delivery_days <= 365))),
    CONSTRAINT quotes_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT quotes_payment_terms_check CHECK ((length(payment_terms) <= 120)),
    CONSTRAINT quotes_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'RECEIVED'::text, 'DECLINED'::text]))),
    CONSTRAINT quotes_total_check CHECK ((total >= (0)::numeric))
);


--
-- Name: receipt_lines; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.receipt_lines (
    id uuid NOT NULL,
    receipt_id uuid NOT NULL,
    order_line_id uuid NOT NULL,
    received numeric(19,3) NOT NULL,
    rejected numeric(19,3) DEFAULT 0 NOT NULL,
    reject_reason text,
    invoice_id uuid,
    CONSTRAINT receipt_lines_check CHECK ((rejected <= received)),
    CONSTRAINT receipt_lines_check1 CHECK (((rejected = (0)::numeric) OR (reject_reason IS NOT NULL))),
    CONSTRAINT receipt_lines_received_check CHECK ((received >= (0)::numeric)),
    CONSTRAINT receipt_lines_reject_reason_check CHECK ((length(reject_reason) <= 300)),
    CONSTRAINT receipt_lines_rejected_check CHECK ((rejected >= (0)::numeric))
);


--
-- Name: receipts; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.receipts (
    id uuid NOT NULL,
    grn_no text NOT NULL,
    order_id uuid NOT NULL,
    kind text NOT NULL,
    ticket_id uuid,
    ticket_no text,
    delivery_note text,
    received_on date NOT NULL,
    note text,
    voided_at timestamp with time zone,
    void_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    delivery_appointment_id uuid,
    CONSTRAINT receipts_check CHECK (((kind = 'WEIGHBRIDGE'::text) = (ticket_id IS NOT NULL))),
    CONSTRAINT receipts_delivery_note_check CHECK ((length(delivery_note) <= 60)),
    CONSTRAINT receipts_kind_check CHECK ((kind = ANY (ARRAY['STORE'::text, 'SERVICE'::text, 'WEIGHBRIDGE'::text]))),
    CONSTRAINT receipts_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT receipts_void_reason_check CHECK ((length(void_reason) <= 300))
);


--
-- Name: requisition_lines; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.requisition_lines (
    id uuid NOT NULL,
    requisition_id uuid NOT NULL,
    line_no integer NOT NULL,
    description text NOT NULL,
    quantity numeric(19,3) NOT NULL,
    unit text NOT NULL,
    est_unit_price numeric(19,2) NOT NULL,
    item_id uuid,
    CONSTRAINT requisition_lines_description_check CHECK (((length(description) >= 2) AND (length(description) <= 200))),
    CONSTRAINT requisition_lines_est_unit_price_check CHECK ((est_unit_price > (0)::numeric)),
    CONSTRAINT requisition_lines_line_no_check CHECK (((line_no >= 1) AND (line_no <= 30))),
    CONSTRAINT requisition_lines_quantity_check CHECK ((quantity > (0)::numeric)),
    CONSTRAINT requisition_lines_unit_check CHECK ((unit = ANY (ARRAY['TONNE'::text, 'BAG'::text, 'PIECE'::text, 'SET'::text, 'LITRE'::text, 'KG'::text, 'METRE'::text, 'BOX'::text, 'DRUM'::text, 'LOT'::text, 'JOB'::text])))
);


--
-- Name: requisitions; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.requisitions (
    id uuid NOT NULL,
    req_no text NOT NULL,
    department text NOT NULL,
    category text NOT NULL,
    title text NOT NULL,
    reason text NOT NULL,
    needed_by date NOT NULL,
    urgency text NOT NULL,
    source_type text DEFAULT 'OTHER'::text NOT NULL,
    source_ref text,
    estimated_total numeric(19,2) NOT NULL,
    status text DEFAULT 'SUBMITTED'::text NOT NULL,
    requester_id text NOT NULL,
    requester_name text NOT NULL,
    requester_email text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT requisitions_cancel_reason_check CHECK ((length(cancel_reason) <= 500)),
    CONSTRAINT requisitions_category_check CHECK ((category = ANY (ARRAY['RAW_MATERIALS'::text, 'PACKAGING'::text, 'FUEL'::text, 'SPARES'::text, 'CONSUMABLES'::text, 'SERVICES'::text, 'LOGISTICS'::text, 'CAPEX'::text]))),
    CONSTRAINT requisitions_check CHECK (((status <> 'CANCELLED'::text) OR (cancelled_at IS NOT NULL))),
    CONSTRAINT requisitions_check1 CHECK (((status <> ALL (ARRAY['REJECTED'::text, 'RETURNED'::text])) OR (decision_note IS NOT NULL))),
    CONSTRAINT requisitions_decision_note_check CHECK ((length(decision_note) <= 1000)),
    CONSTRAINT requisitions_department_check CHECK ((department = ANY (ARRAY['PRODUCTION'::text, 'MAINTENANCE'::text, 'QUALITY'::text, 'WAREHOUSE'::text, 'WEIGHBRIDGE'::text, 'FLEET'::text, 'HSE'::text, 'SALES'::text, 'FINANCE'::text, 'ADMIN'::text, 'CORPORATE'::text, 'MANAGEMENT'::text]))),
    CONSTRAINT requisitions_estimated_total_check CHECK ((estimated_total >= (0)::numeric)),
    CONSTRAINT requisitions_reason_check CHECK (((length(reason) >= 5) AND (length(reason) <= 1000))),
    CONSTRAINT requisitions_source_ref_check CHECK ((length(source_ref) <= 60)),
    CONSTRAINT requisitions_source_type_check CHECK ((source_type = ANY (ARRAY['STOCK_PLAN'::text, 'REORDER'::text, 'BREAKDOWN'::text, 'OTHER'::text]))),
    CONSTRAINT requisitions_status_check CHECK ((status = ANY (ARRAY['SUBMITTED'::text, 'RETURNED'::text, 'APPROVED'::text, 'ORDERED'::text, 'DONE'::text, 'REJECTED'::text, 'CANCELLED'::text]))),
    CONSTRAINT requisitions_title_check CHECK (((length(title) >= 3) AND (length(title) <= 200))),
    CONSTRAINT requisitions_urgency_check CHECK ((urgency = ANY (ARRAY['NORMAL'::text, 'URGENT'::text])))
);


--
-- Name: settings; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.settings (
    id integer NOT NULL,
    small_purchase_limit numeric(19,2) DEFAULT 5000 NOT NULL,
    quotes_required integer DEFAULT 3 NOT NULL,
    po_tolerance_pct numeric(5,2) DEFAULT 10 NOT NULL,
    price_tolerance_pct numeric(5,2) DEFAULT 2 NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT settings_id_check CHECK ((id = 1)),
    CONSTRAINT settings_po_tolerance_pct_check CHECK (((po_tolerance_pct >= (0)::numeric) AND (po_tolerance_pct <= (100)::numeric))),
    CONSTRAINT settings_price_tolerance_pct_check CHECK (((price_tolerance_pct >= (0)::numeric) AND (price_tolerance_pct <= (20)::numeric))),
    CONSTRAINT settings_quotes_required_check CHECK (((quotes_required >= 1) AND (quotes_required <= 10))),
    CONSTRAINT settings_small_purchase_limit_check CHECK (((small_purchase_limit >= (0)::numeric) AND (small_purchase_limit <= (10000000)::numeric)))
);


--
-- Name: supplier_profiles; Type: TABLE; Schema: procurement; Owner: -
--

CREATE TABLE procurement.supplier_profiles (
    supplier_id uuid NOT NULL,
    contact_person text,
    notes text,
    updated_by text NOT NULL,
    updated_name text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT supplier_profiles_contact_person_check CHECK ((length(contact_person) <= 120)),
    CONSTRAINT supplier_profiles_notes_check CHECK ((length(notes) <= 1000))
);


--
-- Name: boq_lines; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.boq_lines (
    boq_id uuid NOT NULL,
    item_id uuid NOT NULL,
    qty_per_tonne numeric(12,6) NOT NULL,
    allowance_pct numeric(5,2) DEFAULT 0 NOT NULL,
    CONSTRAINT boq_lines_allowance_pct_check CHECK (((allowance_pct >= (0)::numeric) AND (allowance_pct <= (20)::numeric))),
    CONSTRAINT boq_lines_qty_per_tonne_check CHECK (((qty_per_tonne > (0)::numeric) AND (qty_per_tonne <= (100)::numeric)))
);


--
-- Name: boqs; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.boqs (
    id uuid NOT NULL,
    product_sku text NOT NULL,
    version integer NOT NULL,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    note text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    submitted_at timestamp with time zone,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    retired_at timestamp with time zone,
    CONSTRAINT boqs_check CHECK (((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text])) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT boqs_check1 CHECK (((decided_by IS NULL) OR (decided_by <> created_by))),
    CONSTRAINT boqs_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'ACTIVE'::text, 'RETIRED'::text, 'REJECTED'::text]))),
    CONSTRAINT boqs_version_check CHECK ((version > 0))
);


--
-- Name: mill_logs; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.mill_logs (
    id uuid NOT NULL,
    log_date date NOT NULL,
    hour smallint NOT NULL,
    item_id uuid NOT NULL,
    product text NOT NULL,
    clinker_pct numeric(5,2) NOT NULL,
    gypsum_pct numeric(5,2) NOT NULL,
    limestone_pct numeric(5,2) NOT NULL,
    additive_pct numeric(5,2) NOT NULL,
    clinker_feed numeric(7,2) NOT NULL,
    gypsum_feed numeric(7,2) NOT NULL,
    limestone_feed numeric(7,2) NOT NULL,
    additive_feed numeric(7,2) NOT NULL,
    total_feed numeric(8,2) NOT NULL,
    inlet_temp numeric(5,1) NOT NULL,
    outlet_temp numeric(5,1) NOT NULL,
    outlet_bearing_temp numeric(5,1) NOT NULL,
    de_bearing_temp numeric(5,1) NOT NULL,
    nde_bearing_temp numeric(5,1) NOT NULL,
    separator_rpm numeric(7,1) NOT NULL,
    vibration numeric(6,2) NOT NULL,
    motor_current numeric(7,1) NOT NULL,
    power_kw numeric(8,1) NOT NULL,
    diff_pressure numeric(7,1) NOT NULL,
    airflow numeric(9,0) NOT NULL,
    blaine numeric(6,0) NOT NULL,
    residue_45 numeric(5,2) NOT NULL,
    cement_temp numeric(5,1) NOT NULL,
    mill_output numeric(7,2) NOT NULL,
    reject_rate numeric(7,2) NOT NULL,
    bag_filter_dp numeric(6,1) NOT NULL,
    observations text,
    operator_initials text NOT NULL,
    supervisor_initials text,
    entered_by text NOT NULL,
    entered_name text NOT NULL,
    entered_at timestamp with time zone DEFAULT now() NOT NULL,
    corrected_by text,
    corrected_name text,
    corrected_at timestamp with time zone,
    correction_reason text,
    CONSTRAINT mill_logs_additive_feed_check CHECK (((additive_feed >= (0)::numeric) AND (additive_feed <= (1000)::numeric))),
    CONSTRAINT mill_logs_additive_pct_check CHECK (((additive_pct >= (0)::numeric) AND (additive_pct <= (100)::numeric))),
    CONSTRAINT mill_logs_airflow_check CHECK (((airflow >= (0)::numeric) AND (airflow <= (2000000)::numeric))),
    CONSTRAINT mill_logs_bag_filter_dp_check CHECK (((bag_filter_dp >= (0)::numeric) AND (bag_filter_dp <= (500)::numeric))),
    CONSTRAINT mill_logs_blaine_check CHECK (((blaine >= (0)::numeric) AND (blaine <= (10000)::numeric))),
    CONSTRAINT mill_logs_cement_temp_check CHECK (((cement_temp >= (0)::numeric) AND (cement_temp <= (300)::numeric))),
    CONSTRAINT mill_logs_check CHECK (((corrected_at IS NULL) OR (correction_reason IS NOT NULL))),
    CONSTRAINT mill_logs_clinker_feed_check CHECK (((clinker_feed >= (0)::numeric) AND (clinker_feed <= (1000)::numeric))),
    CONSTRAINT mill_logs_clinker_pct_check CHECK (((clinker_pct >= (0)::numeric) AND (clinker_pct <= (100)::numeric))),
    CONSTRAINT mill_logs_de_bearing_temp_check CHECK (((de_bearing_temp >= (0)::numeric) AND (de_bearing_temp <= (200)::numeric))),
    CONSTRAINT mill_logs_diff_pressure_check CHECK (((diff_pressure >= (0)::numeric) AND (diff_pressure <= (1000)::numeric))),
    CONSTRAINT mill_logs_gypsum_feed_check CHECK (((gypsum_feed >= (0)::numeric) AND (gypsum_feed <= (1000)::numeric))),
    CONSTRAINT mill_logs_gypsum_pct_check CHECK (((gypsum_pct >= (0)::numeric) AND (gypsum_pct <= (100)::numeric))),
    CONSTRAINT mill_logs_hour_check CHECK (((hour >= 0) AND (hour <= 23))),
    CONSTRAINT mill_logs_inlet_temp_check CHECK (((inlet_temp >= (0)::numeric) AND (inlet_temp <= (400)::numeric))),
    CONSTRAINT mill_logs_limestone_feed_check CHECK (((limestone_feed >= (0)::numeric) AND (limestone_feed <= (1000)::numeric))),
    CONSTRAINT mill_logs_limestone_pct_check CHECK (((limestone_pct >= (0)::numeric) AND (limestone_pct <= (100)::numeric))),
    CONSTRAINT mill_logs_mill_output_check CHECK (((mill_output >= (0)::numeric) AND (mill_output <= (1000)::numeric))),
    CONSTRAINT mill_logs_motor_current_check CHECK (((motor_current >= (0)::numeric) AND (motor_current <= (10000)::numeric))),
    CONSTRAINT mill_logs_nde_bearing_temp_check CHECK (((nde_bearing_temp >= (0)::numeric) AND (nde_bearing_temp <= (200)::numeric))),
    CONSTRAINT mill_logs_operator_initials_check CHECK (((char_length(operator_initials) >= 1) AND (char_length(operator_initials) <= 6))),
    CONSTRAINT mill_logs_outlet_bearing_temp_check CHECK (((outlet_bearing_temp >= (0)::numeric) AND (outlet_bearing_temp <= (200)::numeric))),
    CONSTRAINT mill_logs_outlet_temp_check CHECK (((outlet_temp >= (0)::numeric) AND (outlet_temp <= (400)::numeric))),
    CONSTRAINT mill_logs_power_kw_check CHECK (((power_kw >= (0)::numeric) AND (power_kw <= (50000)::numeric))),
    CONSTRAINT mill_logs_reject_rate_check CHECK (((reject_rate >= (0)::numeric) AND (reject_rate <= (4000)::numeric))),
    CONSTRAINT mill_logs_residue_45_check CHECK (((residue_45 >= (0)::numeric) AND (residue_45 <= (100)::numeric))),
    CONSTRAINT mill_logs_separator_rpm_check CHECK (((separator_rpm >= (0)::numeric) AND (separator_rpm <= (5000)::numeric))),
    CONSTRAINT mill_logs_supervisor_initials_check CHECK (((supervisor_initials IS NULL) OR ((char_length(supervisor_initials) >= 1) AND (char_length(supervisor_initials) <= 6)))),
    CONSTRAINT mill_logs_total_feed_check CHECK (((total_feed >= (0)::numeric) AND (total_feed <= (4000)::numeric))),
    CONSTRAINT mill_logs_vibration_check CHECK (((vibration >= (0)::numeric) AND (vibration <= (100)::numeric)))
);


--
-- Name: order_demands; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.order_demands (
    order_id uuid NOT NULL,
    sales_order_id uuid NOT NULL,
    sales_order_no text NOT NULL,
    customer_name text NOT NULL,
    tonnes numeric(12,3) NOT NULL,
    CONSTRAINT order_demands_tonnes_check CHECK ((tonnes > (0)::numeric))
);


--
-- Name: order_materials; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.order_materials (
    order_id uuid NOT NULL,
    item_id uuid NOT NULL,
    qty_per_tonne numeric(12,6) NOT NULL,
    allowance_pct numeric(5,2) NOT NULL,
    issued numeric(19,3) DEFAULT 0 NOT NULL,
    consumed numeric(19,3) DEFAULT 0 NOT NULL,
    returned numeric(19,3) DEFAULT 0 NOT NULL,
    lost numeric(19,3) DEFAULT 0 NOT NULL,
    CONSTRAINT order_materials_check CHECK (((issued >= (0)::numeric) AND (consumed >= (0)::numeric) AND (returned >= (0)::numeric) AND (lost >= (0)::numeric))),
    CONSTRAINT order_materials_check1 CHECK ((((consumed + returned) + lost) <= issued))
);


--
-- Name: orders; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.orders (
    id uuid NOT NULL,
    prod_no text NOT NULL,
    product_sku text NOT NULL,
    item_id uuid NOT NULL,
    boq_id uuid NOT NULL,
    planned_tonnes numeric(12,3) NOT NULL,
    planned_for date NOT NULL,
    status text DEFAULT 'PLANNED'::text NOT NULL,
    output_qty numeric(19,3) DEFAULT 0 NOT NULL,
    output_tonnes numeric(12,3) DEFAULT 0 NOT NULL,
    note text,
    loss_note text,
    loss_requested_by text,
    loss_decided_by text,
    loss_decided_name text,
    loss_decided_at timestamp with time zone,
    cancel_reason text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    completed_at timestamp with time zone,
    closed_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT orders_check CHECK (((status <> 'CANCELLED'::text) OR (cancel_reason IS NOT NULL))),
    CONSTRAINT orders_check1 CHECK (((status <> 'CLOSING'::text) OR ((loss_note IS NOT NULL) AND (loss_requested_by IS NOT NULL)))),
    CONSTRAINT orders_check2 CHECK (((loss_decided_by IS NULL) OR (loss_decided_by <> loss_requested_by))),
    CONSTRAINT orders_output_qty_check CHECK ((output_qty >= (0)::numeric)),
    CONSTRAINT orders_output_tonnes_check CHECK ((output_tonnes >= (0)::numeric)),
    CONSTRAINT orders_planned_tonnes_check CHECK (((planned_tonnes > (0)::numeric) AND (planned_tonnes <= (5000)::numeric))),
    CONSTRAINT orders_status_check CHECK ((status = ANY (ARRAY['PLANNED'::text, 'IN_PROGRESS'::text, 'COMPLETED'::text, 'CLOSING'::text, 'CLOSED'::text, 'CANCELLED'::text])))
);


--
-- Name: transactions; Type: TABLE; Schema: production; Owner: -
--

CREATE TABLE production.transactions (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    kind text NOT NULL,
    occurred_at timestamp with time zone NOT NULL,
    quantity numeric(19,3),
    tonnes numeric(12,3),
    lines jsonb DEFAULT '[]'::jsonb NOT NULL,
    note text,
    actor_id text NOT NULL,
    actor_name text NOT NULL,
    recorded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT transactions_kind_check CHECK ((kind = ANY (ARRAY['ISSUE'::text, 'RETURN'::text, 'OUTPUT'::text, 'LOSS'::text])))
);


--
-- Name: event_publication; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.event_publication (
    id uuid NOT NULL,
    listener_id text NOT NULL,
    event_type text NOT NULL,
    serialized_event text NOT NULL,
    publication_date timestamp with time zone NOT NULL,
    completion_date timestamp with time zone,
    status text,
    completion_attempts integer,
    last_resubmission_date timestamp with time zone
);


--
-- Name: flyway_schema_history; Type: TABLE; Schema: public; Owner: -
--

CREATE TABLE public.flyway_schema_history (
    installed_rank integer NOT NULL,
    version character varying(50),
    description character varying(200) NOT NULL,
    type character varying(20) NOT NULL,
    script character varying(1000) NOT NULL,
    checksum integer,
    installed_by character varying(100) NOT NULL,
    installed_on timestamp without time zone DEFAULT now() NOT NULL,
    execution_time integer NOT NULL,
    success boolean NOT NULL
);


--
-- Name: bag_checks; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.bag_checks (
    id uuid NOT NULL,
    check_no text NOT NULL,
    packer text NOT NULL,
    spout text,
    subject text NOT NULL,
    checked_at timestamp with time zone NOT NULL,
    weights numeric(6,2)[] NOT NULL,
    bags integer NOT NULL,
    mean_kg numeric(7,3) NOT NULL,
    min_kg numeric(6,2) NOT NULL,
    max_kg numeric(6,2) NOT NULL,
    sd_kg numeric(7,3),
    nominal_kg numeric(6,2) NOT NULL,
    tolerance_kg numeric(6,3) NOT NULL,
    under_tolerance integer NOT NULL,
    passed boolean NOT NULL,
    note text,
    checked_by text NOT NULL,
    checked_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    drop_test text,
    CONSTRAINT bag_checks_check CHECK ((bags = cardinality(weights))),
    CONSTRAINT bag_checks_drop_test_check CHECK ((drop_test = ANY (ARRAY['PASS'::text, 'FAIL'::text]))),
    CONSTRAINT bag_checks_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT bag_checks_packer_check CHECK (((length(packer) >= 1) AND (length(packer) <= 60))),
    CONSTRAINT bag_checks_spout_check CHECK ((length(spout) <= 20)),
    CONSTRAINT bag_checks_subject_check CHECK (((length(subject) >= 2) AND (length(subject) <= 80))),
    CONSTRAINT bag_checks_weights_check CHECK (((cardinality(weights) >= 1) AND (cardinality(weights) <= 50)))
);


--
-- Name: feedback; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.feedback (
    id uuid NOT NULL,
    sample_id uuid NOT NULL,
    result_id uuid NOT NULL,
    point text,
    parameter text NOT NULL,
    value numeric(10,3) NOT NULL,
    min_value numeric(10,3),
    max_value numeric(10,3),
    message text NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    acknowledged_by text,
    acknowledged_name text,
    acknowledged_at timestamp with time zone,
    action_note text,
    CONSTRAINT feedback_check CHECK (((status <> 'ACKNOWLEDGED'::text) OR ((acknowledged_at IS NOT NULL) AND (action_note IS NOT NULL)))),
    CONSTRAINT feedback_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'ACKNOWLEDGED'::text, 'WITHDRAWN'::text])))
);


--
-- Name: releases; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.releases (
    id uuid NOT NULL,
    silo text NOT NULL,
    subject text NOT NULL,
    decision text NOT NULL,
    sample_id uuid,
    note text,
    decided_by text NOT NULL,
    decided_name text NOT NULL,
    decided_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT releases_check CHECK (((decision <> 'RELEASED'::text) OR (sample_id IS NOT NULL))),
    CONSTRAINT releases_check1 CHECK (((decision <> 'HELD'::text) OR (note IS NOT NULL))),
    CONSTRAINT releases_decision_check CHECK ((decision = ANY (ARRAY['RELEASED'::text, 'HELD'::text]))),
    CONSTRAINT releases_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT releases_silo_check CHECK (((length(silo) >= 1) AND (length(silo) <= 60))),
    CONSTRAINT releases_subject_check CHECK (((length(subject) >= 2) AND (length(subject) <= 80)))
);


--
-- Name: results; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.results (
    id uuid NOT NULL,
    sample_id uuid NOT NULL,
    parameter text NOT NULL,
    value numeric(10,3) NOT NULL,
    min_value numeric(10,3),
    max_value numeric(10,3),
    in_spec boolean,
    tested_at timestamp with time zone NOT NULL,
    tested_by text NOT NULL,
    tested_name text NOT NULL,
    corrections integer DEFAULT 0 NOT NULL,
    correction_note text,
    CONSTRAINT results_check CHECK (((corrections = 0) OR (correction_note IS NOT NULL))),
    CONSTRAINT results_parameter_check CHECK ((parameter = ANY (ARRAY['BLAINE'::text, 'RESIDUE_45'::text, 'SO3'::text, 'MILL_TEMP'::text, 'LOI'::text, 'IR'::text, 'CHLORIDE'::text, 'FREE_LIME'::text, 'MGO'::text, 'STRENGTH_2D'::text, 'STRENGTH_7D'::text, 'STRENGTH_28D'::text, 'INITIAL_SET'::text, 'SOUNDNESS'::text, 'MOISTURE'::text, 'CACO3'::text, 'SIO2'::text, 'FE2O3'::text, 'AL2O3'::text, 'CAO'::text, 'SIEVE'::text, 'METHYLENE_BLUE'::text, 'STRENGTH_1D'::text, 'FINAL_SET'::text]))),
    CONSTRAINT results_value_check CHECK (((value >= (0)::numeric) AND (value < (10000000)::numeric)))
);


--
-- Name: samples; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.samples (
    id uuid NOT NULL,
    sample_no text NOT NULL,
    stage text NOT NULL,
    subject text NOT NULL,
    point text,
    dispatch_kind text,
    ticket_id uuid,
    ticket_no text,
    vehicle_reg text,
    supplier_name text,
    seal_no text,
    sampled_at timestamp with time zone NOT NULL,
    note text,
    status text DEFAULT 'TESTING'::text NOT NULL,
    complete_note text,
    decision text,
    decision_note text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    retain_until date,
    cancel_reason text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT samples_check CHECK (((stage = 'DISPATCH'::text) OR (dispatch_kind IS NULL))),
    CONSTRAINT samples_check1 CHECK (((stage <> 'DISPATCH'::text) OR (dispatch_kind IS NOT NULL))),
    CONSTRAINT samples_check2 CHECK (((decision IS NULL) OR (stage = 'RAW_MATERIAL'::text))),
    CONSTRAINT samples_check3 CHECK (((decision IS NULL) OR ((decided_by IS NOT NULL) AND (decided_at IS NOT NULL)))),
    CONSTRAINT samples_check4 CHECK (((decision IS DISTINCT FROM 'REJECTED'::text) OR (decision_note IS NOT NULL))),
    CONSTRAINT samples_check5 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT samples_decision_check CHECK ((decision = ANY (ARRAY['ACCEPTED'::text, 'REJECTED'::text]))),
    CONSTRAINT samples_dispatch_kind_check CHECK ((dispatch_kind = ANY (ARRAY['BAG'::text, 'BULK'::text]))),
    CONSTRAINT samples_note_check CHECK ((length(note) <= 500)),
    CONSTRAINT samples_point_check CHECK ((length(point) <= 120)),
    CONSTRAINT samples_seal_no_check CHECK ((length(seal_no) <= 40)),
    CONSTRAINT samples_stage_check CHECK ((stage = ANY (ARRAY['RAW_MATERIAL'::text, 'MILL'::text, 'SILO'::text, 'DISPATCH'::text]))),
    CONSTRAINT samples_status_check CHECK ((status = ANY (ARRAY['TESTING'::text, 'COMPLETE'::text, 'CANCELLED'::text]))),
    CONSTRAINT samples_subject_check CHECK (((length(subject) >= 2) AND (length(subject) <= 80)))
);


--
-- Name: settings; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.settings (
    id integer NOT NULL,
    bag_nominal_kg numeric(6,2) NOT NULL,
    bag_tolerance_kg numeric(6,3) NOT NULL,
    bag_basis text NOT NULL,
    retain_days integer NOT NULL,
    retain_basis text NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT settings_bag_nominal_kg_check CHECK (((bag_nominal_kg > (0)::numeric) AND (bag_nominal_kg <= (100)::numeric))),
    CONSTRAINT settings_bag_tolerance_kg_check CHECK (((bag_tolerance_kg > (0)::numeric) AND (bag_tolerance_kg < (10)::numeric))),
    CONSTRAINT settings_id_check CHECK ((id = 1)),
    CONSTRAINT settings_retain_days_check CHECK (((retain_days >= 1) AND (retain_days <= 3650)))
);


--
-- Name: specs; Type: TABLE; Schema: quality; Owner: -
--

CREATE TABLE quality.specs (
    id uuid NOT NULL,
    subject text NOT NULL,
    subject_kind text NOT NULL,
    parameter text NOT NULL,
    stages text[] NOT NULL,
    min_value numeric(10,3),
    max_value numeric(10,3),
    basis text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    updated_by text,
    updated_name text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    version integer DEFAULT 0 NOT NULL,
    CONSTRAINT specs_basis_check CHECK (((length(basis) >= 2) AND (length(basis) <= 300))),
    CONSTRAINT specs_check CHECK (((min_value IS NOT NULL) OR (max_value IS NOT NULL))),
    CONSTRAINT specs_check1 CHECK (((min_value IS NULL) OR (max_value IS NULL) OR (min_value <= max_value))),
    CONSTRAINT specs_check2 CHECK (((subject_kind = 'MATERIAL'::text) OR (NOT ('RAW_MATERIAL'::text = ANY (stages))))),
    CONSTRAINT specs_check3 CHECK (((subject_kind = 'PRODUCT'::text) OR (stages = ARRAY['RAW_MATERIAL'::text]))),
    CONSTRAINT specs_parameter_check CHECK ((parameter = ANY (ARRAY['BLAINE'::text, 'RESIDUE_45'::text, 'SO3'::text, 'MILL_TEMP'::text, 'LOI'::text, 'IR'::text, 'CHLORIDE'::text, 'FREE_LIME'::text, 'MGO'::text, 'STRENGTH_2D'::text, 'STRENGTH_7D'::text, 'STRENGTH_28D'::text, 'INITIAL_SET'::text, 'SOUNDNESS'::text, 'MOISTURE'::text, 'CACO3'::text, 'SIO2'::text, 'FE2O3'::text, 'AL2O3'::text, 'CAO'::text, 'SIEVE'::text, 'METHYLENE_BLUE'::text, 'STRENGTH_1D'::text, 'FINAL_SET'::text]))),
    CONSTRAINT specs_stages_check CHECK (((cardinality(stages) >= 1) AND (stages <@ ARRAY['RAW_MATERIAL'::text, 'MILL'::text, 'SILO'::text, 'DISPATCH'::text]))),
    CONSTRAINT specs_subject_check CHECK (((length(subject) >= 2) AND (length(subject) <= 80))),
    CONSTRAINT specs_subject_kind_check CHECK ((subject_kind = ANY (ARRAY['PRODUCT'::text, 'MATERIAL'::text])))
);


--
-- Name: allocation_batches; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.allocation_batches (
    id uuid NOT NULL,
    batch_no text NOT NULL,
    customer_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    invoices integer NOT NULL,
    strategy text,
    auto boolean DEFAULT false NOT NULL,
    entry_id uuid,
    document_id uuid,
    verify_token text,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    undone_at timestamp with time zone,
    undone_by text,
    undone_name text,
    undo_reason text,
    undo_entry_id uuid,
    CONSTRAINT allocation_batches_amount_check CHECK ((amount > (0)::numeric))
);


--
-- Name: TABLE allocation_batches; Type: COMMENT; Schema: receivables; Owner: -
--

COMMENT ON TABLE receivables.allocation_batches IS 'Credit on account applied to invoices in one go from the cash allocation desk (RA- remittance advice).';


--
-- Name: allocations; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.allocations (
    id uuid NOT NULL,
    receipt_id uuid,
    invoice_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    kind text NOT NULL,
    amount numeric(19,2) NOT NULL,
    created_by text,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    reversed_at timestamp with time zone,
    batch_id uuid,
    source_receipt_id uuid,
    CONSTRAINT allocations_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT allocations_check CHECK (((kind = 'DEPOSIT'::text) OR (receipt_id IS NOT NULL))),
    CONSTRAINT allocations_kind_check CHECK ((kind = ANY (ARRAY['RECEIPT'::text, 'DEPOSIT'::text])))
);


--
-- Name: auto_apply; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.auto_apply (
    customer_id uuid NOT NULL,
    enabled boolean NOT NULL,
    set_by text,
    set_name text,
    set_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: credit_notes; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.credit_notes (
    id uuid NOT NULL,
    cn_no text,
    invoice_id uuid,
    customer_id uuid NOT NULL,
    kind text NOT NULL,
    net_amount numeric(19,2) NOT NULL,
    tax_amount numeric(19,2) NOT NULL,
    total numeric(19,2) NOT NULL,
    tax_split jsonb DEFAULT '[]'::jsonb NOT NULL,
    reason text NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    posted_entry_id uuid,
    document_id uuid,
    verify_token character(32),
    to_account numeric(19,2) DEFAULT 0 NOT NULL,
    return_sku text,
    return_description text,
    return_quantity numeric(19,3),
    return_uom text,
    return_tonnes numeric(19,3),
    return_status text,
    return_received_quantity numeric(19,3),
    return_received_by text,
    return_received_name text,
    return_received_at timestamp with time zone,
    return_cost numeric(19,2),
    return_entry_id uuid,
    rebate_id uuid,
    CONSTRAINT credit_notes_check CHECK ((total = (net_amount + tax_amount))),
    CONSTRAINT credit_notes_invoice_check CHECK (((kind = 'REBATE'::text) OR (invoice_id IS NOT NULL))),
    CONSTRAINT credit_notes_kind_check CHECK ((kind = ANY (ARRAY['PARTIAL'::text, 'FULL'::text, 'VOID'::text, 'RETURN'::text, 'REBATE'::text]))),
    CONSTRAINT credit_notes_return_check CHECK (((kind <> 'RETURN'::text) OR ((return_sku IS NOT NULL) AND (return_quantity > (0)::numeric)))),
    CONSTRAINT credit_notes_return_status_check CHECK ((return_status = ANY (ARRAY['AWAITING_STORE'::text, 'RECEIVED'::text]))),
    CONSTRAINT credit_notes_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'APPROVED'::text, 'REJECTED'::text, 'CANCELLED'::text]))),
    CONSTRAINT credit_notes_to_account_check CHECK ((to_account >= (0)::numeric)),
    CONSTRAINT credit_notes_total_check CHECK ((total > (0)::numeric))
);


--
-- Name: rebate_agreements; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.rebate_agreements (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    period text NOT NULL,
    valid_from date NOT NULL,
    valid_to date,
    tiers jsonb NOT NULL,
    notes text,
    created_by text NOT NULL,
    created_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    ended_name text,
    ended_at timestamp with time zone,
    CONSTRAINT rebate_agreements_check CHECK (((valid_to IS NULL) OR (valid_to >= valid_from))),
    CONSTRAINT rebate_agreements_period_check CHECK ((period = ANY (ARRAY['MONTH'::text, 'QUARTER'::text])))
);


--
-- Name: rebates; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.rebates (
    id uuid NOT NULL,
    agreement_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    period_start date NOT NULL,
    period_end date NOT NULL,
    tonnes numeric(19,3) NOT NULL,
    tier_min numeric(19,3) NOT NULL,
    rate numeric(19,2) NOT NULL,
    net numeric(19,2) NOT NULL,
    tax numeric(19,2) NOT NULL,
    total numeric(19,2) NOT NULL,
    tax_split jsonb DEFAULT '[]'::jsonb NOT NULL,
    status text NOT NULL,
    credit_note_id uuid,
    worked_out_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT rebates_net_check CHECK ((net > (0)::numeric)),
    CONSTRAINT rebates_status_check CHECK ((status = ANY (ARRAY['DUE'::text, 'REQUESTED'::text, 'CREDITED'::text, 'REJECTED'::text])))
);


--
-- Name: receipts; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.receipts (
    id uuid NOT NULL,
    receipt_no text NOT NULL,
    customer_id uuid NOT NULL,
    method text NOT NULL,
    amount numeric(19,2) NOT NULL,
    wht_amount numeric(19,2) DEFAULT 0 NOT NULL,
    wht_certificate_no text,
    vat_withheld_amount numeric(19,2) DEFAULT 0 NOT NULL,
    vat_withholding_certificate_no text,
    settled_amount numeric(19,2) NOT NULL,
    reference text,
    payer_name text,
    received_at timestamp with time zone NOT NULL,
    payment_id text,
    ledger_account text,
    note text,
    status text NOT NULL,
    reversal_reason text,
    reversed_at timestamp with time zone,
    reversal_entry_id uuid,
    posted_entry_id uuid,
    document_id uuid,
    verify_token character(32),
    cashier_id text,
    cashier_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT receipts_amount_check CHECK ((amount >= (0)::numeric)),
    CONSTRAINT receipts_check CHECK ((settled_amount = ((amount + wht_amount) + vat_withheld_amount))),
    CONSTRAINT receipts_method_check CHECK ((method = ANY (ARRAY['CASH'::text, 'BANK_TRANSFER'::text, 'CHEQUE'::text, 'MTN_MOMO'::text, 'TELECEL_CASH'::text, 'AT_MONEY'::text, 'CARD'::text, 'WITHHOLDING'::text]))),
    CONSTRAINT receipts_settled_amount_check CHECK ((settled_amount > (0)::numeric)),
    CONSTRAINT receipts_status_check CHECK ((status = ANY (ARRAY['POSTED'::text, 'REVERSED'::text]))),
    CONSTRAINT receipts_vat_withheld_amount_check CHECK ((vat_withheld_amount >= (0)::numeric)),
    CONSTRAINT receipts_wht_amount_check CHECK ((wht_amount >= (0)::numeric))
);


--
-- Name: refunds; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.refunds (
    id uuid NOT NULL,
    refund_no text,
    customer_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    method text NOT NULL,
    payee_name text,
    payee_account text,
    reason text NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_name text,
    decided_at timestamp with time zone,
    approved_entry_id uuid,
    payout_ref text,
    paid_at timestamp with time zone,
    paid_entry_id uuid,
    CONSTRAINT refunds_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT refunds_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'APPROVED'::text, 'PAID'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: write_offs; Type: TABLE; Schema: receivables; Owner: -
--

CREATE TABLE receivables.write_offs (
    id uuid NOT NULL,
    write_off_no text,
    invoice_id uuid NOT NULL,
    customer_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    reason text NOT NULL,
    status text NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_name text,
    decided_at timestamp with time zone,
    posted_entry_id uuid,
    CONSTRAINT write_offs_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT write_offs_status_check CHECK ((status = ANY (ARRAY['REQUESTED'::text, 'APPROVED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: activities; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.activities (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    officer_id text NOT NULL,
    officer_name text NOT NULL,
    kind text NOT NULL,
    note text NOT NULL,
    due_on date,
    done boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    latitude numeric(10,7),
    longitude numeric(10,7),
    CONSTRAINT activities_kind_check CHECK ((kind = ANY (ARRAY['CALL'::text, 'VISIT'::text, 'NOTE'::text])))
);


--
-- Name: activity_attachments; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.activity_attachments (
    id uuid NOT NULL,
    activity_id uuid NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    CONSTRAINT activity_attachments_bytes_check CHECK ((octet_length(bytes) <= 5242880))
);


--
-- Name: application_files; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.application_files (
    id uuid NOT NULL,
    application_id uuid NOT NULL,
    kind text NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT application_files_kind_check CHECK ((kind = ANY (ARRAY['REGISTRATION'::text, 'TIN'::text, 'GHANA_CARD'::text, 'AUTHORITY_LETTER'::text, 'OTHER'::text])))
);


--
-- Name: applications; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.applications (
    id uuid NOT NULL,
    app_no text NOT NULL,
    business_name text NOT NULL,
    tin text,
    segment text DEFAULT 'DISTRIBUTOR'::text NOT NULL,
    account_type text DEFAULT 'PREPAID'::text NOT NULL,
    contact_first text NOT NULL,
    contact_last text NOT NULL,
    email text NOT NULL,
    phone text NOT NULL,
    region text,
    address text,
    digital_address text,
    officer_id text,
    officer_name text,
    status text DEFAULT 'DRAFT'::text NOT NULL,
    note text,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    customer_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    source text DEFAULT 'OFFICER'::text NOT NULL,
    category text DEFAULT 'DISTRIBUTOR'::text NOT NULL,
    trade_name text,
    tax_class text DEFAULT 'STANDARD'::text NOT NULL,
    CONSTRAINT applications_account_type_check CHECK ((account_type = ANY (ARRAY['ACCOUNT'::text, 'CASH'::text, 'PREPAID'::text]))),
    CONSTRAINT applications_category_check CHECK ((category = ANY (ARRAY['DISTRIBUTOR'::text, 'WHOLESALER'::text, 'RETAILER'::text, 'CONSTRUCTION'::text, 'REAL_ESTATE'::text, 'FACTORY'::text, 'NGO'::text, 'GOVERNMENT'::text]))),
    CONSTRAINT applications_officer_check CHECK (((source = 'SELF'::text) OR (officer_id IS NOT NULL))),
    CONSTRAINT applications_source_check CHECK ((source = ANY (ARRAY['OFFICER'::text, 'SELF'::text]))),
    CONSTRAINT applications_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'APPROVED'::text, 'REJECTED'::text]))),
    CONSTRAINT applications_tax_class_check CHECK ((tax_class = ANY (ARRAY['STANDARD'::text, 'EXEMPT'::text, 'ZERO_RATED'::text])))
);


--
-- Name: assignments; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.assignments (
    customer_id uuid NOT NULL,
    officer_id text NOT NULL,
    officer_name text NOT NULL,
    territory text,
    assigned_by text,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: claim_photos; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.claim_photos (
    id uuid NOT NULL,
    claim_id uuid NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: claims; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.claims (
    id uuid NOT NULL,
    claim_no text NOT NULL,
    order_id uuid NOT NULL,
    slip_id uuid,
    kind text NOT NULL,
    quantity numeric(14,3),
    description text NOT NULL,
    status text DEFAULT 'OPEN'::text NOT NULL,
    resolution text,
    raised_by text NOT NULL,
    raised_name text NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT claims_kind_check CHECK ((kind = ANY (ARRAY['SHORT'::text, 'BROKEN'::text, 'OTHER'::text]))),
    CONSTRAINT claims_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'ACCEPTED'::text, 'REJECTED'::text])))
);


--
-- Name: coaching; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.coaching (
    id uuid NOT NULL,
    manager_id text NOT NULL,
    officer_id text NOT NULL,
    note text NOT NULL,
    next_action text NOT NULL,
    due_on date NOT NULL,
    done boolean DEFAULT false NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: complaints; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.complaints (
    id uuid NOT NULL,
    reference text NOT NULL,
    topic text NOT NULL,
    message text NOT NULL,
    received_on date NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    reply text,
    handled_name text,
    handled_at timestamp with time zone,
    CONSTRAINT complaints_message_check CHECK (((length(message) >= 10) AND (length(message) <= 2000))),
    CONSTRAINT complaints_reply_check CHECK (((reply IS NULL) OR (length(reply) <= 2000))),
    CONSTRAINT complaints_status_check CHECK ((status = ANY (ARRAY['NEW'::text, 'READ'::text, 'CLOSED'::text]))),
    CONSTRAINT complaints_topic_check CHECK ((topic = ANY (ARRAY['SERVICE'::text, 'DELIVERY'::text, 'STAFF'::text, 'QUALITY'::text, 'BILLING'::text, 'OTHER'::text])))
);


--
-- Name: delivery_sites; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.delivery_sites (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    name text NOT NULL,
    address text NOT NULL,
    digital_address text,
    zone text DEFAULT 'A'::text NOT NULL,
    contact_phone text,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT delivery_sites_zone_check CHECK ((zone = ANY (ARRAY['A'::text, 'B'::text])))
);


--
-- Name: distributor_expenses; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.distributor_expenses (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    category text NOT NULL,
    description text NOT NULL,
    amount numeric(19,2) NOT NULL,
    expense_date date NOT NULL,
    due_date date,
    reference text,
    vehicle_reg text,
    paid boolean DEFAULT false NOT NULL,
    created_by text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT distributor_expenses_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT distributor_expenses_category_check CHECK ((category = ANY (ARRAY['BILL'::text, 'TRUCK_FUNDING'::text, 'FUEL'::text, 'MAINTENANCE'::text, 'OTHER'::text])))
);


--
-- Name: distributor_settings; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.distributor_settings (
    customer_id uuid NOT NULL,
    show_prices_to_retailers boolean DEFAULT false NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by text
);


--
-- Name: distributor_stock; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.distributor_stock (
    customer_id uuid NOT NULL,
    sku text NOT NULL,
    price numeric(19,2),
    keep_back numeric(14,3) DEFAULT 0 NOT NULL,
    alert_below numeric(14,3),
    counted_at timestamp with time zone,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_by text,
    CONSTRAINT distributor_stock_alert_below_check CHECK (((alert_below IS NULL) OR (alert_below >= (0)::numeric))),
    CONSTRAINT distributor_stock_keep_back_check CHECK ((keep_back >= (0)::numeric)),
    CONSTRAINT distributor_stock_price_check CHECK (((price IS NULL) OR (price > (0)::numeric)))
);


--
-- Name: distributor_users; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.distributor_users (
    user_id text NOT NULL,
    customer_id uuid NOT NULL,
    name text NOT NULL,
    email text NOT NULL,
    access text NOT NULL,
    active boolean DEFAULT true NOT NULL,
    invited_by text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    primary_owner boolean DEFAULT false NOT NULL,
    suspended_at timestamp with time zone,
    suspended_by text,
    suspend_reason text,
    deleted_at timestamp with time zone,
    deleted_by text,
    last_seen_at timestamp with time zone,
    updated_at timestamp with time zone,
    needs_approval boolean DEFAULT true NOT NULL,
    monthly_limit numeric(19,2),
    limit_unit text,
    retailer_role_at timestamp with time zone,
    CONSTRAINT ck_distributor_users_approval CHECK (needs_approval),
    CONSTRAINT ck_distributor_users_limit CHECK (((monthly_limit IS NULL) = (limit_unit IS NULL))),
    CONSTRAINT distributor_users_access_check CHECK ((access = ANY (ARRAY['OWNER'::text, 'BUYER'::text, 'ACCOUNTS'::text, 'VIEWER'::text]))),
    CONSTRAINT distributor_users_limit_unit_check CHECK ((limit_unit = ANY (ARRAY['TONNES'::text, 'GHS'::text]))),
    CONSTRAINT distributor_users_monthly_limit_check CHECK (((monthly_limit IS NULL) OR (monthly_limit > (0)::numeric)))
);


--
-- Name: forecast_snapshots; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.forecast_snapshots (
    id uuid NOT NULL,
    owner_id text NOT NULL,
    month date NOT NULL,
    confirmed numeric(14,3) NOT NULL,
    likely numeric(14,3) NOT NULL,
    potential numeric(14,3) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: loading_slips; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.loading_slips (
    id uuid NOT NULL,
    slip_no text NOT NULL,
    token text NOT NULL,
    order_id uuid NOT NULL,
    truck_seq integer NOT NULL,
    sku text NOT NULL,
    quantity numeric(14,3) NOT NULL,
    uom text NOT NULL,
    tonnes numeric(14,3) NOT NULL,
    status text DEFAULT 'ISSUED'::text NOT NULL,
    truck_id uuid,
    vehicle_reg text,
    driver_name text,
    driver_phone text,
    loading_point integer,
    tare_kg numeric(12,1),
    gross_kg numeric(12,1),
    net_kg numeric(12,1),
    bags_loaded numeric(14,3),
    weighbridge_ticket text,
    hold_reason text,
    weighed_in_at timestamp with time zone,
    loaded_at timestamp with time zone,
    dispatched_at timestamp with time zone,
    received_at timestamp with time zone,
    invoice_id uuid,
    invoice_no text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    pickup_at timestamp with time zone,
    left_at timestamp with time zone,
    loaded_by_name text,
    entered_at timestamp with time zone,
    road_breakdown_at timestamp with time zone,
    road_breakdown_note text,
    road_breakdown_reg text,
    road_breakdown_by text,
    road_breakdown_name text,
    load_index integer,
    collect_on date,
    collect_by timestamp with time zone,
    expired_at timestamp with time zone,
    company_truck boolean DEFAULT false NOT NULL,
    driver_delivered_at timestamp with time zone,
    driver_received_by text,
    delivery_confirmed_at timestamp with time zone,
    delivery_confirmed_by text,
    delivery_auto_confirmed boolean DEFAULT false NOT NULL,
    released_over_tolerance text,
    site_id uuid,
    CONSTRAINT loading_slips_status_check CHECK ((status = ANY (ARRAY['ISSUED'::text, 'WEIGHED_IN'::text, 'LOADED'::text, 'HELD'::text, 'DISPATCHED'::text, 'CANCELLED'::text])))
);


--
-- Name: order_events; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.order_events (
    id bigint NOT NULL,
    order_id uuid NOT NULL,
    at timestamp with time zone DEFAULT now() NOT NULL,
    actor_id text,
    actor_name text,
    kind text NOT NULL,
    from_status text,
    to_status text,
    note text,
    data jsonb
);


--
-- Name: order_events_id_seq; Type: SEQUENCE; Schema: sales; Owner: -
--

CREATE SEQUENCE sales.order_events_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: order_events_id_seq; Type: SEQUENCE OWNED BY; Schema: sales; Owner: -
--

ALTER SEQUENCE sales.order_events_id_seq OWNED BY sales.order_events.id;


--
-- Name: order_lines; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.order_lines (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    line_no integer NOT NULL,
    sku text NOT NULL,
    description text NOT NULL,
    quantity numeric(14,3) NOT NULL,
    uom text NOT NULL,
    unit_price numeric(19,4) NOT NULL,
    list_price numeric(19,4) NOT NULL,
    net numeric(19,2) NOT NULL,
    tax_code text NOT NULL,
    tax numeric(19,2) NOT NULL,
    tonnes numeric(14,3) DEFAULT 0 NOT NULL,
    per_truck numeric(14,3),
    kind text DEFAULT 'PRODUCT'::text NOT NULL,
    loads numeric(14,3)[],
    CONSTRAINT order_lines_kind_check CHECK ((kind = ANY (ARRAY['PRODUCT'::text, 'DELIVERY'::text]))),
    CONSTRAINT order_lines_loads_positive CHECK (((loads IS NULL) OR (((cardinality(loads) >= 1) AND (cardinality(loads) <= 200)) AND ((0)::numeric < ALL (loads))))),
    CONSTRAINT order_lines_quantity_check CHECK ((quantity > (0)::numeric))
);


--
-- Name: order_load_days; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.order_load_days (
    order_id uuid NOT NULL,
    sku text NOT NULL,
    load_index integer NOT NULL,
    collect_on date NOT NULL,
    CONSTRAINT order_load_days_load_index_check CHECK ((load_index > 0))
);


--
-- Name: order_load_sites; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.order_load_sites (
    order_id uuid NOT NULL,
    sku text NOT NULL,
    load_index integer NOT NULL,
    site_id uuid NOT NULL,
    CONSTRAINT order_load_sites_load_index_check CHECK ((load_index > 0))
);


--
-- Name: order_trucks; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.order_trucks (
    order_id uuid NOT NULL,
    sku text NOT NULL,
    load_index integer NOT NULL,
    truck_id uuid NOT NULL,
    CONSTRAINT order_trucks_load_index_check CHECK ((load_index > 0))
);


--
-- Name: orders; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.orders (
    id uuid NOT NULL,
    order_no text NOT NULL,
    customer_id uuid NOT NULL,
    channel text NOT NULL,
    status text NOT NULL,
    collection text DEFAULT 'PICKUP'::text NOT NULL,
    site_id uuid,
    requested_date date NOT NULL,
    scheduled_date date,
    loading_point integer,
    payment_method text NOT NULL,
    price_fixed_at timestamp with time zone,
    price_valid_until date,
    net numeric(19,2) DEFAULT 0 NOT NULL,
    tax numeric(19,2) DEFAULT 0 NOT NULL,
    total numeric(19,2) DEFAULT 0 NOT NULL,
    tonnes numeric(14,3) DEFAULT 0 NOT NULL,
    trucks integer DEFAULT 0 NOT NULL,
    notes text,
    decision_note text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    submitted_at timestamp with time zone,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    reservation_id uuid,
    credit_reasons text,
    credit_message text,
    proforma_doc_id uuid,
    delivered_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    fully_paid_at timestamp with time zone,
    pickup_deadline timestamp with time zone,
    pickup_expired_at timestamp with time zone,
    review_status text,
    review_requested_at timestamp with time zone,
    reviewed_by text,
    reviewed_name text,
    reviewed_at timestamp with time zone,
    review_note text,
    order_pdf_stage character varying(16),
    approved_snapshot jsonb,
    amended_at timestamp with time zone,
    amended_name text,
    wallet_confirmed_at timestamp with time zone,
    wallet_confirmed_name text,
    special_price_id uuid,
    transport_source text DEFAULT 'OWN'::text NOT NULL,
    CONSTRAINT orders_channel_check CHECK ((channel = ANY (ARRAY['PORTAL'::text, 'OFFICER'::text]))),
    CONSTRAINT orders_collection_check CHECK ((collection = ANY (ARRAY['PICKUP'::text, 'DELIVERY'::text]))),
    CONSTRAINT orders_payment_method_check CHECK ((payment_method = ANY (ARRAY['CREDIT'::text, 'WALLET'::text, 'BANK_TRANSFER'::text, 'MOMO'::text, 'CASH'::text]))),
    CONSTRAINT orders_review_status_check CHECK ((review_status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'DECLINED'::text]))),
    CONSTRAINT orders_status_check CHECK ((status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text, 'RETURNED'::text, 'APPROVED'::text, 'CREDIT_HOLD'::text, 'CONFIRMED'::text, 'LOADING'::text, 'DISPATCHED'::text, 'DELIVERED'::text, 'CLOSED'::text, 'REJECTED'::text, 'CANCELLED'::text]))),
    CONSTRAINT orders_transport_source_check CHECK ((transport_source = ANY (ARRAY['OWN'::text, 'COMPANY'::text])))
);


--
-- Name: payment_notice_files; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.payment_notice_files (
    id uuid NOT NULL,
    notice_id uuid NOT NULL,
    "position" integer NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT payment_notice_files_bytes_check CHECK ((octet_length(bytes) <= 5242880)),
    CONSTRAINT payment_notice_files_position_check CHECK ((("position" >= 1) AND ("position" <= 5)))
);


--
-- Name: payment_notices; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.payment_notices (
    id uuid NOT NULL,
    order_id uuid,
    amount numeric(19,2) NOT NULL,
    method text NOT NULL,
    reference text NOT NULL,
    paid_on date NOT NULL,
    status text DEFAULT 'NEW'::text NOT NULL,
    raised_by text NOT NULL,
    raised_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    receipt_id uuid,
    verified_amount numeric(19,2),
    checked_by text,
    checked_name text,
    checked_at timestamp with time zone,
    check_note text,
    reference_key text,
    verified_reference_key text,
    customer_id uuid NOT NULL,
    CONSTRAINT payment_notices_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT payment_notices_method_check CHECK ((method = ANY (ARRAY['BANK_TRANSFER'::text, 'BANK_DEPOSIT'::text, 'MOMO'::text]))),
    CONSTRAINT payment_notices_status_check CHECK ((status = ANY (ARRAY['NEW'::text, 'CONFIRMED'::text, 'NOT_FOUND'::text])))
);


--
-- Name: portal_preferences; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.portal_preferences (
    user_id text NOT NULL,
    customer_id uuid NOT NULL,
    preferences jsonb DEFAULT '{}'::jsonb NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: price_requests; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.price_requests (
    id uuid NOT NULL,
    order_id uuid NOT NULL,
    status text NOT NULL,
    reason text NOT NULL,
    lines jsonb NOT NULL,
    net_before numeric(19,2) NOT NULL,
    net_after numeric(19,2) NOT NULL,
    discount numeric(19,2) NOT NULL,
    approval_request_id uuid,
    requested_by text NOT NULL,
    requested_name text,
    requested_at timestamp with time zone DEFAULT now() NOT NULL,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    CONSTRAINT price_requests_discount_check CHECK ((discount > (0)::numeric)),
    CONSTRAINT price_requests_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text, 'CANCELLED'::text])))
);


--
-- Name: prospects; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.prospects (
    id uuid NOT NULL,
    owner_id text NOT NULL,
    name text NOT NULL,
    phone text,
    stage text NOT NULL,
    expected_tonnes numeric(14,3) DEFAULT 0 NOT NULL,
    next_action text,
    due_on date,
    lost_reason text,
    customer_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT prospects_expected_tonnes_check CHECK ((expected_tonnes >= (0)::numeric)),
    CONSTRAINT prospects_stage_check CHECK ((stage = ANY (ARRAY['CONTACT'::text, 'QUALIFIED'::text, 'APPLICATION'::text, 'FIRST_ORDER'::text, 'REPEAT'::text, 'LOST'::text])))
);


--
-- Name: registration_files; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.registration_files (
    id uuid NOT NULL,
    registration_id uuid NOT NULL,
    kind text NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    uploaded_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT registration_files_bytes_check CHECK (((octet_length(bytes) >= 1) AND (octet_length(bytes) <= 5242880))),
    CONSTRAINT registration_files_kind_check CHECK ((kind = ANY (ARRAY['REGISTRATION'::text, 'TIN'::text, 'GHANA_CARD'::text, 'AUTHORITY_LETTER'::text, 'OTHER'::text])))
);


--
-- Name: registrations; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.registrations (
    id uuid NOT NULL,
    email text NOT NULL,
    token_hash character(64) NOT NULL,
    details jsonb NOT NULL,
    ip text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    expires_at timestamp with time zone NOT NULL,
    verified_at timestamp with time zone,
    application_id uuid,
    CONSTRAINT registrations_check CHECK ((expires_at > created_at)),
    CONSTRAINT registrations_check1 CHECK (((verified_at IS NULL) = (application_id IS NULL)))
);


--
-- Name: retailer_accounts; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_accounts (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    retailer_id text NOT NULL,
    account_no text NOT NULL,
    terms text,
    credit_limit numeric(19,2) DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_accounts_credit_limit_check CHECK ((credit_limit >= (0)::numeric)),
    CONSTRAINT retailer_accounts_terms_check CHECK ((terms = ANY (ARRAY['PREPAID'::text, 'DEPOSIT'::text, 'COLLECTION'::text, 'CREDIT'::text])))
);


--
-- Name: retailer_allocations; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_allocations (
    seq bigint NOT NULL,
    payment_id uuid NOT NULL,
    invoice_id uuid NOT NULL,
    amount numeric(19,2) NOT NULL,
    created_by text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_allocations_amount_check CHECK ((amount <> (0)::numeric))
);


--
-- Name: retailer_allocations_seq_seq; Type: SEQUENCE; Schema: sales; Owner: -
--

CREATE SEQUENCE sales.retailer_allocations_seq_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: retailer_allocations_seq_seq; Type: SEQUENCE OWNED BY; Schema: sales; Owner: -
--

ALTER SEQUENCE sales.retailer_allocations_seq_seq OWNED BY sales.retailer_allocations.seq;


--
-- Name: retailer_billing_requests; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_billing_requests (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    account_id uuid NOT NULL,
    kind text NOT NULL,
    invoice_id uuid,
    payment_id uuid,
    amount numeric(19,2) NOT NULL,
    reason text NOT NULL,
    status text DEFAULT 'PENDING'::text NOT NULL,
    requested_by text NOT NULL,
    requested_name text NOT NULL,
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    document_no text,
    seller jsonb,
    buyer jsonb,
    verify_token text NOT NULL,
    settled_at timestamp with time zone,
    settled_by text,
    settlement_method text,
    settlement_reference text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_billing_requests_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT retailer_billing_requests_kind_check CHECK ((kind = ANY (ARRAY['CREDIT_NOTE'::text, 'REFUND'::text, 'REVERSAL'::text]))),
    CONSTRAINT retailer_billing_requests_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text, 'SETTLED'::text])))
);


--
-- Name: retailer_billing_settings; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_billing_settings (
    customer_id uuid NOT NULL,
    trading_name text,
    address text,
    phone text,
    email text,
    bank_name text,
    bank_account text,
    bank_holder text,
    momo_network text,
    momo_number text,
    momo_holder text,
    payment_note text,
    default_terms text DEFAULT 'PREPAID'::text NOT NULL,
    deposit_percent numeric(5,2) DEFAULT 30 NOT NULL,
    credit_days integer DEFAULT 7 NOT NULL,
    destinations_confirmed_at timestamp with time zone,
    updated_by text,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_billing_settings_credit_days_check CHECK (((credit_days >= 0) AND (credit_days <= 90))),
    CONSTRAINT retailer_billing_settings_default_terms_check CHECK ((default_terms = ANY (ARRAY['PREPAID'::text, 'DEPOSIT'::text, 'COLLECTION'::text, 'CREDIT'::text]))),
    CONSTRAINT retailer_billing_settings_deposit_percent_check CHECK (((deposit_percent > (0)::numeric) AND (deposit_percent <= (100)::numeric)))
);


--
-- Name: retailer_invoices; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_invoices (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    account_id uuid NOT NULL,
    order_id uuid NOT NULL,
    invoice_no text NOT NULL,
    invoice_date date NOT NULL,
    due_date date NOT NULL,
    total numeric(19,2) NOT NULL,
    terms text NOT NULL,
    deposit_percent numeric(5,2) NOT NULL,
    status text DEFAULT 'ISSUED'::text NOT NULL,
    seller jsonb NOT NULL,
    buyer jsonb NOT NULL,
    lines jsonb NOT NULL,
    verify_token text NOT NULL,
    created_by text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_invoices_status_check CHECK ((status = ANY (ARRAY['ISSUED'::text, 'VOID'::text]))),
    CONSTRAINT retailer_invoices_terms_check CHECK ((terms = ANY (ARRAY['PREPAID'::text, 'DEPOSIT'::text, 'COLLECTION'::text, 'CREDIT'::text]))),
    CONSTRAINT retailer_invoices_total_check CHECK ((total > (0)::numeric))
);


--
-- Name: retailer_order_lines; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_order_lines (
    order_id uuid NOT NULL,
    line_no integer NOT NULL,
    sku text NOT NULL,
    description text NOT NULL,
    quantity numeric(14,3) NOT NULL,
    uom text NOT NULL,
    unit_price numeric(19,2),
    amount numeric(19,2),
    tonnes numeric(14,3) DEFAULT 0 NOT NULL,
    CONSTRAINT retailer_order_lines_quantity_check CHECK ((quantity > (0)::numeric))
);


--
-- Name: retailer_orders; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_orders (
    id uuid NOT NULL,
    order_no text NOT NULL,
    customer_id uuid NOT NULL,
    retailer_id text NOT NULL,
    retailer_name text NOT NULL,
    status text NOT NULL,
    handover text NOT NULL,
    deliver_to text,
    wanted_on date NOT NULL,
    note text,
    tonnes numeric(14,3) DEFAULT 0 NOT NULL,
    total numeric(19,2),
    decided_by text,
    decided_name text,
    decided_at timestamp with time zone,
    decision_note text,
    delivered_at timestamp with time zone,
    delivered_name text,
    cancelled_at timestamp with time zone,
    cancelled_name text,
    cancel_note text,
    moved_from uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ck_retailer_orders_deliver_to CHECK (((handover = 'COLLECT'::text) OR (deliver_to IS NOT NULL))),
    CONSTRAINT retailer_orders_handover_check CHECK ((handover = ANY (ARRAY['COLLECT'::text, 'DELIVER'::text]))),
    CONSTRAINT retailer_orders_status_check CHECK ((status = ANY (ARRAY['WAITING'::text, 'APPROVED'::text, 'DELIVERED'::text, 'DECLINED'::text, 'CANCELLED'::text])))
);


--
-- Name: retailer_payment_files; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_payment_files (
    id uuid NOT NULL,
    payment_id uuid NOT NULL,
    filename text NOT NULL,
    content_type text NOT NULL,
    content bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_payment_files_content_check CHECK ((octet_length(content) <= 5242880))
);


--
-- Name: retailer_payments; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.retailer_payments (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    account_id uuid NOT NULL,
    invoice_id uuid,
    payment_no text NOT NULL,
    receipt_no text,
    amount numeric(19,2) NOT NULL,
    method text NOT NULL,
    reference text,
    paid_on date NOT NULL,
    note text,
    status text DEFAULT 'REPORTED'::text NOT NULL,
    request_key uuid NOT NULL,
    reported_by text NOT NULL,
    reported_name text NOT NULL,
    confirmed_by text,
    confirmed_name text,
    confirmed_at timestamp with time zone,
    decision_note text,
    seller jsonb,
    buyer jsonb,
    receipt_snapshot jsonb,
    verify_token text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT retailer_payments_amount_check CHECK ((amount > (0)::numeric)),
    CONSTRAINT retailer_payments_method_check CHECK ((method = ANY (ARRAY['BANK'::text, 'MOMO'::text, 'CASH'::text]))),
    CONSTRAINT retailer_payments_status_check CHECK ((status = ANY (ARRAY['REPORTED'::text, 'CONFIRMED'::text, 'REJECTED'::text, 'REVERSED'::text])))
);


--
-- Name: staff_preferences; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.staff_preferences (
    user_id text NOT NULL,
    preferences jsonb DEFAULT '{}'::jsonb NOT NULL
);


--
-- Name: stand_ins; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.stand_ins (
    id uuid NOT NULL,
    deputy_id text NOT NULL,
    deputy_name text NOT NULL,
    from_date date NOT NULL,
    until_date date NOT NULL,
    named_by text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT stand_ins_check CHECK ((until_date >= from_date))
);


--
-- Name: stock_moves; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.stock_moves (
    seq bigint NOT NULL,
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    sku text NOT NULL,
    kind text NOT NULL,
    quantity numeric(14,3) NOT NULL,
    balance numeric(14,3) NOT NULL,
    note text,
    ref text,
    order_id uuid,
    retailer_order_id uuid,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    created_by text,
    created_name text,
    CONSTRAINT stock_moves_balance_check CHECK ((balance >= (0)::numeric)),
    CONSTRAINT stock_moves_kind_check CHECK ((kind = ANY (ARRAY['RECEIVED'::text, 'DELIVERED'::text, 'COUNTED'::text, 'DAMAGED'::text, 'SOLD_OUTSIDE'::text, 'CLAIM'::text, 'ADJUSTED'::text]))),
    CONSTRAINT stock_moves_quantity_check CHECK ((quantity <> (0)::numeric))
);


--
-- Name: stock_moves_seq_seq; Type: SEQUENCE; Schema: sales; Owner: -
--

CREATE SEQUENCE sales.stock_moves_seq_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: stock_moves_seq_seq; Type: SEQUENCE OWNED BY; Schema: sales; Owner: -
--

ALTER SEQUENCE sales.stock_moves_seq_seq OWNED BY sales.stock_moves.seq;


--
-- Name: targets; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.targets (
    officer_id text NOT NULL,
    month date NOT NULL,
    officer_name text NOT NULL,
    tonnes numeric(14,3) NOT NULL,
    set_by text,
    CONSTRAINT targets_tonnes_check CHECK ((tonnes >= (0)::numeric))
);


--
-- Name: trucks; Type: TABLE; Schema: sales; Owner: -
--

CREATE TABLE sales.trucks (
    id uuid NOT NULL,
    customer_id uuid NOT NULL,
    reg_no text NOT NULL,
    kind text DEFAULT 'FLATBED'::text NOT NULL,
    capacity_t numeric(8,2) NOT NULL,
    driver_name text,
    driver_phone text,
    active boolean DEFAULT true NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT trucks_capacity_t_check CHECK ((capacity_t > (0)::numeric)),
    CONSTRAINT trucks_kind_check CHECK ((kind = ANY (ARRAY['FLATBED'::text, 'TANKER'::text])))
);


--
-- Name: watch_state; Type: TABLE; Schema: staff; Owner: -
--

CREATE TABLE staff.watch_state (
    key text NOT NULL,
    value text NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: TABLE watch_state; Type: COMMENT; Schema: staff; Owner: -
--

COMMENT ON TABLE staff.watch_state IS 'Bookmarks for the security jobs (dormant accounts, sign-in alerts, audit chain).';


--
-- Name: discharges; Type: TABLE; Schema: supply; Owner: -
--

CREATE TABLE supply.discharges (
    id uuid NOT NULL,
    discharge_no text NOT NULL,
    item_id uuid NOT NULL,
    supplier_id uuid NOT NULL,
    supplier_name text NOT NULL,
    source text NOT NULL,
    reference text,
    expected_tonnes numeric(12,3) NOT NULL,
    tolerance_pct numeric(5,2) NOT NULL,
    starts_on date NOT NULL,
    due_by date,
    status text DEFAULT 'OPEN'::text NOT NULL,
    note text,
    created_by text NOT NULL,
    created_name text NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    finished_by text,
    finished_name text,
    finished_at timestamp with time zone,
    finish_note text,
    received_tonnes numeric(12,3),
    loads integer,
    variance_tonnes numeric(12,3),
    variance_pct numeric(7,2),
    within_tolerance boolean,
    signed_by text,
    signed_name text,
    signed_at timestamp with time zone,
    sign_note text,
    cancelled_by text,
    cancelled_name text,
    cancelled_at timestamp with time zone,
    cancel_reason text,
    version integer DEFAULT 0 NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    vessel_name text,
    voyage_no text,
    bill_of_lading text,
    port_berth text,
    vessel_arrived_on date,
    hold_reason text,
    held_by text,
    held_name text,
    held_at timestamp with time zone,
    CONSTRAINT discharges_bill_of_lading_check CHECK (((bill_of_lading IS NULL) OR (length(bill_of_lading) <= 60))),
    CONSTRAINT discharges_check CHECK (((due_by IS NULL) OR (due_by >= starts_on))),
    CONSTRAINT discharges_check1 CHECK (((status <> ALL (ARRAY['AWAITING_SIGN_OFF'::text, 'FINISHED'::text])) OR ((finished_at IS NOT NULL) AND (finished_by IS NOT NULL) AND (received_tonnes IS NOT NULL) AND (within_tolerance IS NOT NULL)))),
    CONSTRAINT discharges_check2 CHECK (((status <> 'AWAITING_SIGN_OFF'::text) OR (NOT within_tolerance))),
    CONSTRAINT discharges_check3 CHECK (((status <> 'FINISHED'::text) OR within_tolerance OR (signed_by IS NOT NULL))),
    CONSTRAINT discharges_check4 CHECK (((status <> 'AWAITING_SIGN_OFF'::text) OR (finish_note IS NOT NULL))),
    CONSTRAINT discharges_check5 CHECK (((signed_by IS NULL) OR (signed_by <> finished_by))),
    CONSTRAINT discharges_check6 CHECK (((status <> 'CANCELLED'::text) OR ((cancel_reason IS NOT NULL) AND (cancelled_at IS NOT NULL)))),
    CONSTRAINT discharges_expected_tonnes_check CHECK (((expected_tonnes > (0)::numeric) AND (expected_tonnes <= (1000000)::numeric))),
    CONSTRAINT discharges_hold CHECK (((status <> 'ON_HOLD'::text) OR ((hold_reason IS NOT NULL) AND (held_at IS NOT NULL)))),
    CONSTRAINT discharges_port_berth_check CHECK (((port_berth IS NULL) OR (length(port_berth) <= 120))),
    CONSTRAINT discharges_source_check CHECK (((length(source) >= 2) AND (length(source) <= 200))),
    CONSTRAINT discharges_status_check CHECK ((status = ANY (ARRAY['OPEN'::text, 'ON_HOLD'::text, 'AWAITING_SIGN_OFF'::text, 'FINISHED'::text, 'CANCELLED'::text]))),
    CONSTRAINT discharges_tolerance_pct_check CHECK (((tolerance_pct >= (0)::numeric) AND (tolerance_pct <= (20)::numeric))),
    CONSTRAINT discharges_vessel_name_check CHECK (((vessel_name IS NULL) OR ((length(vessel_name) >= 2) AND (length(vessel_name) <= 120)))),
    CONSTRAINT discharges_voyage_no_check CHECK (((voyage_no IS NULL) OR (length(voyage_no) <= 40)))
);


--
-- Name: loads; Type: TABLE; Schema: supply; Owner: -
--

CREATE TABLE supply.loads (
    ticket_id uuid NOT NULL,
    discharge_id uuid NOT NULL,
    ticket_no text NOT NULL,
    how text NOT NULL,
    assigned_by text NOT NULL,
    assigned_name text NOT NULL,
    assigned_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT loads_how_check CHECK ((how = ANY (ARRAY['BOOKING'::text, 'SUPPLIER'::text, 'CORRECTION'::text, 'MANUAL'::text])))
);


--
-- Name: alerts; Type: TABLE; Schema: wallets; Owner: -
--

CREATE TABLE wallets.alerts (
    customer_id uuid NOT NULL,
    alert_date date NOT NULL,
    balance numeric(19,2) NOT NULL,
    threshold numeric(19,2) NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: gate_passes; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.gate_passes (
    id uuid NOT NULL,
    pass_no text NOT NULL,
    purpose text NOT NULL,
    vehicle_reg text NOT NULL,
    vehicle_key text GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]'::text, ''::text, 'g'::text))) STORED,
    slip_id uuid,
    slip_no text,
    order_no text,
    party text,
    driver_name text,
    note text,
    status text DEFAULT 'ON_SITE'::text NOT NULL,
    entered_at timestamp with time zone NOT NULL,
    entered_by text NOT NULL,
    entered_name text NOT NULL,
    exited_at timestamp with time zone,
    exited_by text,
    exited_name text,
    exit_ref text,
    delivery_appointment_id uuid,
    broke_down_at timestamp with time zone,
    broke_down_by text,
    broke_down_name text,
    breakdown_reason text,
    CONSTRAINT gate_passes_check CHECK (((purpose <> 'CEMENT_DISPATCH'::text) OR (slip_id IS NOT NULL))),
    CONSTRAINT gate_passes_check1 CHECK (((status <> 'LEFT'::text) OR ((exited_at IS NOT NULL) AND (exited_by IS NOT NULL) AND (exited_at >= entered_at)))),
    CONSTRAINT gate_passes_purpose_check CHECK ((purpose = ANY (ARRAY['CEMENT_DISPATCH'::text, 'SUPPLIER_DELIVERY'::text, 'OTHER'::text]))),
    CONSTRAINT gate_passes_status_check CHECK ((status = ANY (ARRAY['ON_SITE'::text, 'LEFT'::text]))),
    CONSTRAINT gate_passes_vehicle_reg_check CHECK (((length(vehicle_reg) >= 3) AND (length(vehicle_reg) <= 20)))
);


--
-- Name: gateways; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.gateways (
    client_id text NOT NULL,
    source text NOT NULL,
    last_seen_at timestamp with time zone DEFAULT now() NOT NULL,
    source_reachable boolean NOT NULL,
    pending integer NOT NULL,
    parked integer NOT NULL,
    scan_errors integer NOT NULL,
    CONSTRAINT gateways_parked_check CHECK ((parked >= 0)),
    CONSTRAINT gateways_pending_check CHECK ((pending >= 0)),
    CONSTRAINT gateways_scan_errors_check CHECK ((scan_errors >= 0))
);


--
-- Name: scale_submissions; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.scale_submissions (
    id bigint NOT NULL,
    scale_id text NOT NULL,
    source_ticket_no text NOT NULL,
    ticket_id uuid NOT NULL,
    payload jsonb NOT NULL,
    received_at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: scale_submissions_id_seq; Type: SEQUENCE; Schema: weighbridge; Owner: -
--

ALTER TABLE weighbridge.scale_submissions ALTER COLUMN id ADD GENERATED ALWAYS AS IDENTITY (
    SEQUENCE NAME weighbridge.scale_submissions_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1
);


--
-- Name: scale_tickets; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.scale_tickets (
    scale_id text NOT NULL,
    source_ticket_no text NOT NULL,
    internal_no text NOT NULL,
    ticket_id uuid,
    payload jsonb DEFAULT '{}'::jsonb NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT scale_tickets_source_ticket_no_check CHECK ((source_ticket_no ~ '^[A-Za-z0-9][A-Za-z0-9._/-]{0,47}$'::text))
);


--
-- Name: scales; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.scales (
    scale_id text NOT NULL,
    bridge text NOT NULL,
    label text NOT NULL,
    client_id text NOT NULL,
    enabled boolean DEFAULT true NOT NULL,
    last_seen_at timestamp with time zone,
    last_heartbeat_at timestamp with time zone,
    source_reachable boolean,
    pending integer DEFAULT 0 NOT NULL,
    parked integer DEFAULT 0 NOT NULL,
    scan_errors integer DEFAULT 0 NOT NULL,
    agent text,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT scales_agent_check CHECK ((length(agent) <= 120)),
    CONSTRAINT scales_bridge_check CHECK ((bridge = ANY (ARRAY['ENTRY'::text, 'EXIT'::text]))),
    CONSTRAINT scales_check CHECK (((parked >= 0) AND (parked <= pending))),
    CONSTRAINT scales_client_id_check CHECK (((length(client_id) >= 1) AND (length(client_id) <= 120))),
    CONSTRAINT scales_label_check CHECK (((length(label) >= 1) AND (length(label) <= 60))),
    CONSTRAINT scales_pending_check CHECK ((pending >= 0)),
    CONSTRAINT scales_scale_id_check CHECK ((scale_id ~ '^[a-z][a-z0-9]{0,14}$'::text)),
    CONSTRAINT scales_scan_errors_check CHECK ((scan_errors >= 0))
);


--
-- Name: ticket_logs; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.ticket_logs (
    id bigint NOT NULL,
    ticket_id uuid NOT NULL,
    ticket_no text NOT NULL,
    action text NOT NULL,
    actor_id text,
    actor_name text,
    message text,
    before_json jsonb,
    after_json jsonb,
    at timestamp with time zone DEFAULT now() NOT NULL
);


--
-- Name: ticket_logs_id_seq; Type: SEQUENCE; Schema: weighbridge; Owner: -
--

CREATE SEQUENCE weighbridge.ticket_logs_id_seq
    START WITH 1
    INCREMENT BY 1
    NO MINVALUE
    NO MAXVALUE
    CACHE 1;


--
-- Name: ticket_logs_id_seq; Type: SEQUENCE OWNED BY; Schema: weighbridge; Owner: -
--

ALTER SEQUENCE weighbridge.ticket_logs_id_seq OWNED BY weighbridge.ticket_logs.id;


--
-- Name: ticket_photos; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.ticket_photos (
    ticket_id uuid NOT NULL,
    file_name text NOT NULL,
    content_type text NOT NULL,
    bytes bytea NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    CONSTRAINT ticket_photos_bytes_check CHECK ((octet_length(bytes) <= 5242880)),
    CONSTRAINT ticket_photos_content_type_check CHECK ((content_type = ANY (ARRAY['image/jpeg'::text, 'image/png'::text, 'image/webp'::text])))
);


--
-- Name: tickets; Type: TABLE; Schema: weighbridge; Owner: -
--

CREATE TABLE weighbridge.tickets (
    id uuid NOT NULL,
    ticket_no text NOT NULL,
    source text NOT NULL,
    operation text NOT NULL,
    weighed_at timestamp with time zone NOT NULL,
    vehicle_reg text NOT NULL,
    vehicle_key text GENERATED ALWAYS AS (upper(regexp_replace(vehicle_reg, '[\s-]'::text, ''::text, 'g'::text))) STORED,
    vehicle_id uuid,
    gross_kg numeric(12,1),
    tare_kg numeric(12,1),
    net_kg numeric(12,1) GENERATED ALWAYS AS ((gross_kg - tare_kg)) STORED,
    status text DEFAULT 'PENDING'::text NOT NULL,
    scale_name text,
    slip_id uuid,
    slip_no text,
    order_no text,
    customer_name text,
    product text,
    expected_kg numeric(12,1),
    supplier_id uuid,
    supplier_name text,
    item_id uuid,
    material text,
    waybill_no text,
    waybill_kg numeric(12,1),
    appointment_id uuid,
    driver_name text,
    driver_phone text,
    trailer_no text,
    outcome text DEFAULT 'RECORDED'::text NOT NULL,
    outcome_note text,
    dispatched_at timestamp with time zone,
    invoice_no text,
    received_kg numeric(12,1),
    operator_id text,
    operator_name text,
    reason text,
    supervisor text,
    client_ref text,
    duplicate_ack boolean DEFAULT false NOT NULL,
    has_photo boolean DEFAULT false NOT NULL,
    raw jsonb,
    review_status text,
    reviewed_by text,
    reviewed_name text,
    reviewed_at timestamp with time zone,
    review_note text,
    voided_at timestamp with time zone,
    voided_by text,
    voided_name text,
    void_reason text,
    corrects_ticket_no text,
    corrected_by text,
    alerted_at timestamp with time zone,
    version integer DEFAULT 0 NOT NULL,
    created_at timestamp with time zone DEFAULT now() NOT NULL,
    updated_at timestamp with time zone DEFAULT now() NOT NULL,
    last_imported_at timestamp with time zone,
    seal_nos text,
    driver_licence text,
    tare_bridge text,
    tare_at timestamp with time zone,
    tare_by text,
    tare_source text,
    gross_bridge text,
    gross_at timestamp with time zone,
    gross_by text,
    gross_source text,
    second_ticket_no text,
    second_client_ref text,
    gate_pass_id uuid,
    usual_tare_kg numeric(12,1),
    tare_note text,
    gate_note text,
    bay_gross_kg numeric(12,1),
    delivery_appointment_id uuid,
    offloaded_at timestamp with time zone,
    offloaded_by text,
    offloaded_name text,
    offload_bay text,
    offload_note text,
    refused_at timestamp with time zone,
    refused_by text,
    refused_name text,
    refusal_reason text,
    CONSTRAINT tickets_bay_gross_kg_check CHECK (((bay_gross_kg > (0)::numeric) AND (bay_gross_kg <= (150000)::numeric))),
    CONSTRAINT tickets_bay_gross_over_tare CHECK (((bay_gross_kg IS NULL) OR (tare_kg IS NULL) OR (bay_gross_kg > tare_kg))),
    CONSTRAINT tickets_check CHECK (((gross_kg IS NULL) OR (tare_kg IS NULL) OR (gross_kg > tare_kg))),
    CONSTRAINT tickets_check3 CHECK (((operation = 'DISPATCH'::text) OR (slip_id IS NULL))),
    CONSTRAINT tickets_check4 CHECK (((operation = 'RECEIPT'::text) OR ((supplier_id IS NULL) AND (item_id IS NULL) AND (appointment_id IS NULL)))),
    CONSTRAINT tickets_check5 CHECK (((voided_at IS NULL) OR ((voided_by IS NOT NULL) AND (void_reason IS NOT NULL)))),
    CONSTRAINT tickets_driver_licence_check CHECK ((char_length(driver_licence) <= 40)),
    CONSTRAINT tickets_gate_note_check CHECK ((char_length(gate_note) <= 300)),
    CONSTRAINT tickets_gross_bridge_check CHECK ((gross_bridge = ANY (ARRAY['ENTRY'::text, 'EXIT'::text]))),
    CONSTRAINT tickets_gross_by_check CHECK ((char_length(gross_by) <= 120)),
    CONSTRAINT tickets_gross_kg_check CHECK (((gross_kg > (0)::numeric) AND (gross_kg <= (150000)::numeric))),
    CONSTRAINT tickets_gross_source_check CHECK ((gross_source = ANY (ARRAY['SCALE'::text, 'MANUAL'::text]))),
    CONSTRAINT tickets_manual_reviewed CHECK (((source <> 'MANUAL'::text) OR (review_status IS NOT NULL))),
    CONSTRAINT tickets_manual_weight CHECK (((source = 'SCALE'::text) OR (gross_kg IS NOT NULL) OR (tare_kg IS NOT NULL))),
    CONSTRAINT tickets_offload_bay_check CHECK ((offload_bay = ANY (ARRAY['CLINKER'::text, 'GYPSUM'::text, 'LIMESTONE'::text, 'OTHER'::text]))),
    CONSTRAINT tickets_offload_is_material_in CHECK (((operation = 'RECEIPT'::text) OR ((offloaded_at IS NULL) AND (refused_at IS NULL)))),
    CONSTRAINT tickets_offloaded_or_refused CHECK (((offloaded_at IS NULL) OR (refused_at IS NULL))),
    CONSTRAINT tickets_operation_check CHECK ((operation = ANY (ARRAY['DISPATCH'::text, 'RECEIPT'::text]))),
    CONSTRAINT tickets_outcome_check CHECK ((outcome = ANY (ARRAY['RECORDED'::text, 'UNMATCHED'::text, 'NOT_CLEARED'::text, 'WEIGHED_IN'::text, 'SALES_HOLD'::text, 'DISPATCHED'::text, 'RELOADED'::text, 'RECEIVED'::text, 'REFUSED'::text]))),
    CONSTRAINT tickets_refusal_has_reason CHECK (((refused_at IS NULL) OR (refusal_reason IS NOT NULL))),
    CONSTRAINT tickets_review_status_check CHECK ((review_status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text, 'REJECTED'::text]))),
    CONSTRAINT tickets_seal_nos_check CHECK ((char_length(seal_nos) <= 200)),
    CONSTRAINT tickets_second_client_ref_check CHECK ((char_length(second_client_ref) <= 100)),
    CONSTRAINT tickets_second_ticket_no_check CHECK (((length(second_ticket_no) >= 1) AND (length(second_ticket_no) <= 64))),
    CONSTRAINT tickets_source_check CHECK ((source = ANY (ARRAY['SCALE'::text, 'MANUAL'::text]))),
    CONSTRAINT tickets_status_check CHECK ((status = ANY (ARRAY['PENDING'::text, 'EXITED'::text, 'FLAGGED'::text]))),
    CONSTRAINT tickets_tare_bridge_check CHECK ((tare_bridge = ANY (ARRAY['ENTRY'::text, 'EXIT'::text]))),
    CONSTRAINT tickets_tare_by_check CHECK ((char_length(tare_by) <= 120)),
    CONSTRAINT tickets_tare_kg_check CHECK (((tare_kg > (0)::numeric) AND (tare_kg <= (150000)::numeric))),
    CONSTRAINT tickets_tare_note_check CHECK ((char_length(tare_note) <= 300)),
    CONSTRAINT tickets_tare_source_check CHECK ((tare_source = ANY (ARRAY['SCALE'::text, 'MANUAL'::text]))),
    CONSTRAINT tickets_ticket_no_check CHECK (((length(ticket_no) >= 1) AND (length(ticket_no) <= 64))),
    CONSTRAINT tickets_usual_tare_kg_check CHECK ((usual_tare_kg > (0)::numeric)),
    CONSTRAINT tickets_vehicle_reg_check CHECK (((length(vehicle_reg) >= 2) AND (length(vehicle_reg) <= 20))),
    CONSTRAINT tickets_waybill_kg_check CHECK ((waybill_kg > (0)::numeric)),
    CONSTRAINT tickets_weight_details CHECK ((((tare_kg IS NULL) = (tare_at IS NULL)) AND ((gross_kg IS NULL) = (gross_at IS NULL))))
);


--
-- Name: messages id; Type: DEFAULT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.messages ALTER COLUMN id SET DEFAULT nextval('chat.messages_id_seq'::regclass);


--
-- Name: positions id; Type: DEFAULT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.positions ALTER COLUMN id SET DEFAULT nextval('fleet.positions_id_seq'::regclass);


--
-- Name: action_items id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.action_items ALTER COLUMN id SET DEFAULT nextval('hr.action_items_id_seq'::regclass);


--
-- Name: announcement_branch id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_branch ALTER COLUMN id SET DEFAULT nextval('hr.announcement_branch_id_seq'::regclass);


--
-- Name: announcement_department id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_department ALTER COLUMN id SET DEFAULT nextval('hr.announcement_department_id_seq'::regclass);


--
-- Name: announcement_views id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_views ALTER COLUMN id SET DEFAULT nextval('hr.announcement_views_id_seq'::regclass);


--
-- Name: announcements id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcements ALTER COLUMN id SET DEFAULT nextval('hr.announcements_id_seq'::regclass);


--
-- Name: approval_steps id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.approval_steps ALTER COLUMN id SET DEFAULT nextval('hr.approval_steps_id_seq'::regclass);


--
-- Name: asset_assignments id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments ALTER COLUMN id SET DEFAULT nextval('hr.asset_assignments_id_seq'::regclass);


--
-- Name: asset_depreciations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_depreciations ALTER COLUMN id SET DEFAULT nextval('hr.asset_depreciations_id_seq'::regclass);


--
-- Name: asset_maintenances id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_maintenances ALTER COLUMN id SET DEFAULT nextval('hr.asset_maintenances_id_seq'::regclass);


--
-- Name: asset_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_types ALTER COLUMN id SET DEFAULT nextval('hr.asset_types_id_seq'::regclass);


--
-- Name: assets id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.assets ALTER COLUMN id SET DEFAULT nextval('hr.assets_id_seq'::regclass);


--
-- Name: attendance_breaks id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_breaks ALTER COLUMN id SET DEFAULT nextval('hr.attendance_breaks_id_seq'::regclass);


--
-- Name: attendance_face_verifications id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_face_verifications ALTER COLUMN id SET DEFAULT nextval('hr.attendance_face_verifications_id_seq'::regclass);


--
-- Name: attendance_policies id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_policies ALTER COLUMN id SET DEFAULT nextval('hr.attendance_policies_id_seq'::regclass);


--
-- Name: attendance_records id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records ALTER COLUMN id SET DEFAULT nextval('hr.attendance_records_id_seq'::regclass);


--
-- Name: attendance_regularizations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations ALTER COLUMN id SET DEFAULT nextval('hr.attendance_regularizations_id_seq'::regclass);


--
-- Name: award_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.award_types ALTER COLUMN id SET DEFAULT nextval('hr.award_types_id_seq'::regclass);


--
-- Name: awards id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.awards ALTER COLUMN id SET DEFAULT nextval('hr.awards_id_seq'::regclass);


--
-- Name: branches id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.branches ALTER COLUMN id SET DEFAULT nextval('hr.branches_id_seq'::regclass);


--
-- Name: candidate_assessments id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments ALTER COLUMN id SET DEFAULT nextval('hr.candidate_assessments_id_seq'::regclass);


--
-- Name: candidate_onboarding id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding ALTER COLUMN id SET DEFAULT nextval('hr.candidate_onboarding_id_seq'::regclass);


--
-- Name: candidate_sources id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_sources ALTER COLUMN id SET DEFAULT nextval('hr.candidate_sources_id_seq'::regclass);


--
-- Name: candidates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates ALTER COLUMN id SET DEFAULT nextval('hr.candidates_id_seq'::regclass);


--
-- Name: checklist_items id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.checklist_items ALTER COLUMN id SET DEFAULT nextval('hr.checklist_items_id_seq'::regclass);


--
-- Name: complaints id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints ALTER COLUMN id SET DEFAULT nextval('hr.complaints_id_seq'::regclass);


--
-- Name: contacts id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contacts ALTER COLUMN id SET DEFAULT nextval('hr.contacts_id_seq'::regclass);


--
-- Name: contract_renewals id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals ALTER COLUMN id SET DEFAULT nextval('hr.contract_renewals_id_seq'::regclass);


--
-- Name: contract_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_templates ALTER COLUMN id SET DEFAULT nextval('hr.contract_templates_id_seq'::regclass);


--
-- Name: contract_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_types ALTER COLUMN id SET DEFAULT nextval('hr.contract_types_id_seq'::regclass);


--
-- Name: currencies id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.currencies ALTER COLUMN id SET DEFAULT nextval('hr.currencies_id_seq'::regclass);


--
-- Name: custom_questions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.custom_questions ALTER COLUMN id SET DEFAULT nextval('hr.custom_questions_id_seq'::regclass);


--
-- Name: departments id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments ALTER COLUMN id SET DEFAULT nextval('hr.departments_id_seq'::regclass);


--
-- Name: designations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.designations ALTER COLUMN id SET DEFAULT nextval('hr.designations_id_seq'::regclass);


--
-- Name: document_acknowledgments id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments ALTER COLUMN id SET DEFAULT nextval('hr.document_acknowledgments_id_seq'::regclass);


--
-- Name: document_categories id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_categories ALTER COLUMN id SET DEFAULT nextval('hr.document_categories_id_seq'::regclass);


--
-- Name: document_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_templates ALTER COLUMN id SET DEFAULT nextval('hr.document_templates_id_seq'::regclass);


--
-- Name: document_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_types ALTER COLUMN id SET DEFAULT nextval('hr.document_types_id_seq'::regclass);


--
-- Name: email_template_langs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.email_template_langs ALTER COLUMN id SET DEFAULT nextval('hr.email_template_langs_id_seq'::regclass);


--
-- Name: email_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.email_templates ALTER COLUMN id SET DEFAULT nextval('hr.email_templates_id_seq'::regclass);


--
-- Name: employee_assessment_results id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_assessment_results ALTER COLUMN id SET DEFAULT nextval('hr.employee_assessment_results_id_seq'::regclass);


--
-- Name: employee_contracts id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts ALTER COLUMN id SET DEFAULT nextval('hr.employee_contracts_id_seq'::regclass);


--
-- Name: employee_documents id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_documents ALTER COLUMN id SET DEFAULT nextval('hr.employee_documents_id_seq'::regclass);


--
-- Name: employee_face_descriptors id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_face_descriptors ALTER COLUMN id SET DEFAULT nextval('hr.employee_face_descriptors_id_seq'::regclass);


--
-- Name: employee_goals id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_goals ALTER COLUMN id SET DEFAULT nextval('hr.employee_goals_id_seq'::regclass);


--
-- Name: employee_resources id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_resources ALTER COLUMN id SET DEFAULT nextval('hr.employee_resources_id_seq'::regclass);


--
-- Name: employee_review_ratings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_review_ratings ALTER COLUMN id SET DEFAULT nextval('hr.employee_review_ratings_id_seq'::regclass);


--
-- Name: employee_reviews id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews ALTER COLUMN id SET DEFAULT nextval('hr.employee_reviews_id_seq'::regclass);


--
-- Name: employee_salaries id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_salaries ALTER COLUMN id SET DEFAULT nextval('hr.employee_salaries_id_seq'::regclass);


--
-- Name: employee_trainings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings ALTER COLUMN id SET DEFAULT nextval('hr.employee_trainings_id_seq'::regclass);


--
-- Name: employee_transfers id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers ALTER COLUMN id SET DEFAULT nextval('hr.employee_transfers_id_seq'::regclass);


--
-- Name: employees id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees ALTER COLUMN id SET DEFAULT nextval('hr.employees_id_seq'::regclass);


--
-- Name: experience_certificate_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.experience_certificate_templates ALTER COLUMN id SET DEFAULT nextval('hr.experience_certificate_templates_id_seq'::regclass);


--
-- Name: failed_jobs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.failed_jobs ALTER COLUMN id SET DEFAULT nextval('hr.failed_jobs_id_seq'::regclass);


--
-- Name: goal_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.goal_types ALTER COLUMN id SET DEFAULT nextval('hr.goal_types_id_seq'::regclass);


--
-- Name: holiday_branch id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holiday_branch ALTER COLUMN id SET DEFAULT nextval('hr.holiday_branch_id_seq'::regclass);


--
-- Name: holidays id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holidays ALTER COLUMN id SET DEFAULT nextval('hr.holidays_id_seq'::regclass);


--
-- Name: hr_documents id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents ALTER COLUMN id SET DEFAULT nextval('hr.hr_documents_id_seq'::regclass);


--
-- Name: hr_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_types ALTER COLUMN id SET DEFAULT nextval('hr.hr_types_id_seq'::regclass);


--
-- Name: interview_feedback id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_feedback ALTER COLUMN id SET DEFAULT nextval('hr.interview_feedback_id_seq'::regclass);


--
-- Name: interview_rounds id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_rounds ALTER COLUMN id SET DEFAULT nextval('hr.interview_rounds_id_seq'::regclass);


--
-- Name: interview_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_types ALTER COLUMN id SET DEFAULT nextval('hr.interview_types_id_seq'::regclass);


--
-- Name: interviews id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews ALTER COLUMN id SET DEFAULT nextval('hr.interviews_id_seq'::regclass);


--
-- Name: ip_restrictions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.ip_restrictions ALTER COLUMN id SET DEFAULT nextval('hr.ip_restrictions_id_seq'::regclass);


--
-- Name: job_categories id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_categories ALTER COLUMN id SET DEFAULT nextval('hr.job_categories_id_seq'::regclass);


--
-- Name: job_locations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_locations ALTER COLUMN id SET DEFAULT nextval('hr.job_locations_id_seq'::regclass);


--
-- Name: job_postings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings ALTER COLUMN id SET DEFAULT nextval('hr.job_postings_id_seq'::regclass);


--
-- Name: job_requisitions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions ALTER COLUMN id SET DEFAULT nextval('hr.job_requisitions_id_seq'::regclass);


--
-- Name: job_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_types ALTER COLUMN id SET DEFAULT nextval('hr.job_types_id_seq'::regclass);


--
-- Name: jobs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.jobs ALTER COLUMN id SET DEFAULT nextval('hr.jobs_id_seq'::regclass);


--
-- Name: joining_letter_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.joining_letter_templates ALTER COLUMN id SET DEFAULT nextval('hr.joining_letter_templates_id_seq'::regclass);


--
-- Name: keycloak_sessions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.keycloak_sessions ALTER COLUMN id SET DEFAULT nextval('hr.keycloak_sessions_id_seq'::regclass);


--
-- Name: landing_page_custom_pages id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.landing_page_custom_pages ALTER COLUMN id SET DEFAULT nextval('hr.landing_page_custom_pages_id_seq'::regclass);


--
-- Name: landing_page_settings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.landing_page_settings ALTER COLUMN id SET DEFAULT nextval('hr.landing_page_settings_id_seq'::regclass);


--
-- Name: leave_application_approvals id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_application_approvals ALTER COLUMN id SET DEFAULT nextval('hr.leave_application_approvals_id_seq'::regclass);


--
-- Name: leave_applications id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications ALTER COLUMN id SET DEFAULT nextval('hr.leave_applications_id_seq'::regclass);


--
-- Name: leave_balance_syncs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balance_syncs ALTER COLUMN id SET DEFAULT nextval('hr.leave_balance_syncs_id_seq'::regclass);


--
-- Name: leave_balances id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances ALTER COLUMN id SET DEFAULT nextval('hr.leave_balances_id_seq'::regclass);


--
-- Name: leave_policies id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_policies ALTER COLUMN id SET DEFAULT nextval('hr.leave_policies_id_seq'::regclass);


--
-- Name: leave_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_types ALTER COLUMN id SET DEFAULT nextval('hr.leave_types_id_seq'::regclass);


--
-- Name: leave_workflow_settings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_workflow_settings ALTER COLUMN id SET DEFAULT nextval('hr.leave_workflow_settings_id_seq'::regclass);


--
-- Name: login_histories id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.login_histories ALTER COLUMN id SET DEFAULT nextval('hr.login_histories_id_seq'::regclass);


--
-- Name: meal_menu_schedules id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules ALTER COLUMN id SET DEFAULT nextval('hr.meal_menu_schedules_id_seq'::regclass);


--
-- Name: meal_menus id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menus ALTER COLUMN id SET DEFAULT nextval('hr.meal_menus_id_seq'::regclass);


--
-- Name: meal_selections id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections ALTER COLUMN id SET DEFAULT nextval('hr.meal_selections_id_seq'::regclass);


--
-- Name: media id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media ALTER COLUMN id SET DEFAULT nextval('hr.media_id_seq'::regclass);


--
-- Name: media_directories id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_directories ALTER COLUMN id SET DEFAULT nextval('hr.media_directories_id_seq'::regclass);


--
-- Name: media_items id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_items ALTER COLUMN id SET DEFAULT nextval('hr.media_items_id_seq'::regclass);


--
-- Name: meeting_attendees id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees ALTER COLUMN id SET DEFAULT nextval('hr.meeting_attendees_id_seq'::regclass);


--
-- Name: meeting_minutes id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_minutes ALTER COLUMN id SET DEFAULT nextval('hr.meeting_minutes_id_seq'::regclass);


--
-- Name: meeting_rooms id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_rooms ALTER COLUMN id SET DEFAULT nextval('hr.meeting_rooms_id_seq'::regclass);


--
-- Name: meeting_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_types ALTER COLUMN id SET DEFAULT nextval('hr.meeting_types_id_seq'::regclass);


--
-- Name: meetings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings ALTER COLUMN id SET DEFAULT nextval('hr.meetings_id_seq'::regclass);


--
-- Name: migrations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.migrations ALTER COLUMN id SET DEFAULT nextval('hr.migrations_id_seq'::regclass);


--
-- Name: news_letters id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.news_letters ALTER COLUMN id SET DEFAULT nextval('hr.news_letters_id_seq'::regclass);


--
-- Name: noc_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.noc_templates ALTER COLUMN id SET DEFAULT nextval('hr.noc_templates_id_seq'::regclass);


--
-- Name: offer_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offer_templates ALTER COLUMN id SET DEFAULT nextval('hr.offer_templates_id_seq'::regclass);


--
-- Name: offers id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers ALTER COLUMN id SET DEFAULT nextval('hr.offers_id_seq'::regclass);


--
-- Name: onboarding_checklists id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.onboarding_checklists ALTER COLUMN id SET DEFAULT nextval('hr.onboarding_checklists_id_seq'::regclass);


--
-- Name: payment_settings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payment_settings ALTER COLUMN id SET DEFAULT nextval('hr.payment_settings_id_seq'::regclass);


--
-- Name: payroll_entries id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries ALTER COLUMN id SET DEFAULT nextval('hr.payroll_entries_id_seq'::regclass);


--
-- Name: payroll_runs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_runs ALTER COLUMN id SET DEFAULT nextval('hr.payroll_runs_id_seq'::regclass);


--
-- Name: payslips id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips ALTER COLUMN id SET DEFAULT nextval('hr.payslips_id_seq'::regclass);


--
-- Name: performance_indicator_categories id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicator_categories ALTER COLUMN id SET DEFAULT nextval('hr.performance_indicator_categories_id_seq'::regclass);


--
-- Name: performance_indicators id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicators ALTER COLUMN id SET DEFAULT nextval('hr.performance_indicators_id_seq'::regclass);


--
-- Name: permissions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.permissions ALTER COLUMN id SET DEFAULT nextval('hr.permissions_id_seq'::regclass);


--
-- Name: promotions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.promotions ALTER COLUMN id SET DEFAULT nextval('hr.promotions_id_seq'::regclass);


--
-- Name: resignations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.resignations ALTER COLUMN id SET DEFAULT nextval('hr.resignations_id_seq'::regclass);


--
-- Name: review_cycles id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.review_cycles ALTER COLUMN id SET DEFAULT nextval('hr.review_cycles_id_seq'::regclass);


--
-- Name: roles id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.roles ALTER COLUMN id SET DEFAULT nextval('hr.roles_id_seq'::regclass);


--
-- Name: salary_components id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.salary_components ALTER COLUMN id SET DEFAULT nextval('hr.salary_components_id_seq'::regclass);


--
-- Name: settings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.settings ALTER COLUMN id SET DEFAULT nextval('hr.settings_id_seq'::regclass);


--
-- Name: shifts id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.shifts ALTER COLUMN id SET DEFAULT nextval('hr.shifts_id_seq'::regclass);


--
-- Name: terminations id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations ALTER COLUMN id SET DEFAULT nextval('hr.terminations_id_seq'::regclass);


--
-- Name: time_entries id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.time_entries ALTER COLUMN id SET DEFAULT nextval('hr.time_entries_id_seq'::regclass);


--
-- Name: training_assessments id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_assessments ALTER COLUMN id SET DEFAULT nextval('hr.training_assessments_id_seq'::regclass);


--
-- Name: training_programs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_programs ALTER COLUMN id SET DEFAULT nextval('hr.training_programs_id_seq'::regclass);


--
-- Name: training_session_attendance id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_attendance ALTER COLUMN id SET DEFAULT nextval('hr.training_session_attendance_id_seq'::regclass);


--
-- Name: training_session_trainer id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_trainer ALTER COLUMN id SET DEFAULT nextval('hr.training_session_trainer_id_seq'::regclass);


--
-- Name: training_sessions id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_sessions ALTER COLUMN id SET DEFAULT nextval('hr.training_sessions_id_seq'::regclass);


--
-- Name: training_type_department id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_type_department ALTER COLUMN id SET DEFAULT nextval('hr.training_type_department_id_seq'::regclass);


--
-- Name: training_types id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_types ALTER COLUMN id SET DEFAULT nextval('hr.training_types_id_seq'::regclass);


--
-- Name: trip_expenses id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trip_expenses ALTER COLUMN id SET DEFAULT nextval('hr.trip_expenses_id_seq'::regclass);


--
-- Name: trips id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trips ALTER COLUMN id SET DEFAULT nextval('hr.trips_id_seq'::regclass);


--
-- Name: user_email_templates id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.user_email_templates ALTER COLUMN id SET DEFAULT nextval('hr.user_email_templates_id_seq'::regclass);


--
-- Name: users id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.users ALTER COLUMN id SET DEFAULT nextval('hr.users_id_seq'::regclass);


--
-- Name: visitor_logs id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.visitor_logs ALTER COLUMN id SET DEFAULT nextval('hr.visitor_logs_id_seq'::regclass);


--
-- Name: warnings id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings ALTER COLUMN id SET DEFAULT nextval('hr.warnings_id_seq'::regclass);


--
-- Name: web_authn_credentials id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.web_authn_credentials ALTER COLUMN id SET DEFAULT nextval('hr.web_authn_credentials_id_seq'::regclass);


--
-- Name: webhooks id; Type: DEFAULT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.webhooks ALTER COLUMN id SET DEFAULT nextval('hr.webhooks_id_seq'::regclass);


--
-- Name: movements id; Type: DEFAULT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.movements ALTER COLUMN id SET DEFAULT nextval('inventory.movements_id_seq'::regclass);


--
-- Name: journal_lines id; Type: DEFAULT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_lines ALTER COLUMN id SET DEFAULT nextval('ledger.journal_lines_id_seq'::regclass);


--
-- Name: request_log id; Type: DEFAULT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.request_log ALTER COLUMN id SET DEFAULT nextval('platform.request_log_id_seq'::regclass);


--
-- Name: order_events id; Type: DEFAULT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_events ALTER COLUMN id SET DEFAULT nextval('sales.order_events_id_seq'::regclass);


--
-- Name: retailer_allocations seq; Type: DEFAULT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_allocations ALTER COLUMN seq SET DEFAULT nextval('sales.retailer_allocations_seq_seq'::regclass);


--
-- Name: stock_moves seq; Type: DEFAULT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stock_moves ALTER COLUMN seq SET DEFAULT nextval('sales.stock_moves_seq_seq'::regclass);


--
-- Name: ticket_logs id; Type: DEFAULT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.ticket_logs ALTER COLUMN id SET DEFAULT nextval('weighbridge.ticket_logs_id_seq'::regclass);


--
-- Name: policies policies_pkey; Type: CONSTRAINT; Schema: approvals; Owner: -
--

ALTER TABLE ONLY approvals.policies
    ADD CONSTRAINT policies_pkey PRIMARY KEY (id);


--
-- Name: requests requests_pkey; Type: CONSTRAINT; Schema: approvals; Owner: -
--

ALTER TABLE ONLY approvals.requests
    ADD CONSTRAINT requests_pkey PRIMARY KEY (id);


--
-- Name: requests requests_request_no_key; Type: CONSTRAINT; Schema: approvals; Owner: -
--

ALTER TABLE ONLY approvals.requests
    ADD CONSTRAINT requests_request_no_key UNIQUE (request_no);


--
-- Name: signatures signatures_pkey; Type: CONSTRAINT; Schema: approvals; Owner: -
--

ALTER TABLE ONLY approvals.signatures
    ADD CONSTRAINT signatures_pkey PRIMARY KEY (request_id, signer_id);


--
-- Name: bank_accounts bank_accounts_pkey; Type: CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.bank_accounts
    ADD CONSTRAINT bank_accounts_pkey PRIMARY KEY (id);


--
-- Name: payment_matches payment_matches_pkey; Type: CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.payment_matches
    ADD CONSTRAINT payment_matches_pkey PRIMARY KEY (line_id, kind, payment_id);


--
-- Name: statement_imports statement_imports_file_sha256_key; Type: CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.statement_imports
    ADD CONSTRAINT statement_imports_file_sha256_key UNIQUE (file_sha256);


--
-- Name: statement_imports statement_imports_pkey; Type: CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.statement_imports
    ADD CONSTRAINT statement_imports_pkey PRIMARY KEY (id);


--
-- Name: statement_lines statement_lines_pkey; Type: CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.statement_lines
    ADD CONSTRAINT statement_lines_pkey PRIMARY KEY (id);


--
-- Name: billable_items billable_items_pkey; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billable_items
    ADD CONSTRAINT billable_items_pkey PRIMARY KEY (id);


--
-- Name: billable_items billable_items_source_module_source_type_source_ref_line_no_key; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billable_items
    ADD CONSTRAINT billable_items_source_module_source_type_source_ref_line_no_key UNIQUE (source_module, source_type, source_ref, line_no);


--
-- Name: billing_runs billing_runs_pkey; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billing_runs
    ADD CONSTRAINT billing_runs_pkey PRIMARY KEY (id);


--
-- Name: billing_runs billing_runs_run_no_key; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billing_runs
    ADD CONSTRAINT billing_runs_run_no_key UNIQUE (run_no);


--
-- Name: invoice_lines invoice_lines_invoice_id_line_no_key; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_lines
    ADD CONSTRAINT invoice_lines_invoice_id_line_no_key UNIQUE (invoice_id, line_no);


--
-- Name: invoice_lines invoice_lines_pkey; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_lines
    ADD CONSTRAINT invoice_lines_pkey PRIMARY KEY (id);


--
-- Name: invoice_taxes invoice_taxes_pkey; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_taxes
    ADD CONSTRAINT invoice_taxes_pkey PRIMARY KEY (invoice_id, component);


--
-- Name: invoices invoices_invoice_no_key; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_invoice_no_key UNIQUE (invoice_no);


--
-- Name: invoices invoices_pkey; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_pkey PRIMARY KEY (id);


--
-- Name: invoices invoices_verify_token_key; Type: CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_verify_token_key UNIQUE (verify_token);


--
-- Name: budgets budgets_fiscal_year_version_key; Type: CONSTRAINT; Schema: budgets; Owner: -
--

ALTER TABLE ONLY budgets.budgets
    ADD CONSTRAINT budgets_fiscal_year_version_key UNIQUE (fiscal_year, version);


--
-- Name: budgets budgets_pkey; Type: CONSTRAINT; Schema: budgets; Owner: -
--

ALTER TABLE ONLY budgets.budgets
    ADD CONSTRAINT budgets_pkey PRIMARY KEY (id);


--
-- Name: lines lines_pkey; Type: CONSTRAINT; Schema: budgets; Owner: -
--

ALTER TABLE ONLY budgets.lines
    ADD CONSTRAINT lines_pkey PRIMARY KEY (budget_id, account_code, period);


--
-- Name: attachments attachments_pkey; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.attachments
    ADD CONSTRAINT attachments_pkey PRIMARY KEY (id);


--
-- Name: conversations conversations_pair_key_key; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.conversations
    ADD CONSTRAINT conversations_pair_key_key UNIQUE (pair_key);


--
-- Name: conversations conversations_pkey; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.conversations
    ADD CONSTRAINT conversations_pkey PRIMARY KEY (id);


--
-- Name: messages messages_pkey; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.messages
    ADD CONSTRAINT messages_pkey PRIMARY KEY (id);


--
-- Name: parties parties_pkey; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.parties
    ADD CONSTRAINT parties_pkey PRIMARY KEY (conversation_id, side);


--
-- Name: reads reads_pkey; Type: CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.reads
    ADD CONSTRAINT reads_pkey PRIMARY KEY (conversation_id, user_id);


--
-- Name: assignments assignments_pkey; Type: CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.assignments
    ADD CONSTRAINT assignments_pkey PRIMARY KEY (customer_id);


--
-- Name: notes notes_pkey; Type: CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.notes
    ADD CONSTRAINT notes_pkey PRIMARY KEY (id);


--
-- Name: promises promises_pkey; Type: CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.promises
    ADD CONSTRAINT promises_pkey PRIMARY KEY (id);


--
-- Name: reminder_policies reminder_policies_pkey; Type: CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.reminder_policies
    ADD CONSTRAINT reminder_policies_pkey PRIMARY KEY (id);


--
-- Name: reminders reminders_pkey; Type: CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.reminders
    ADD CONSTRAINT reminders_pkey PRIMARY KEY (invoice_id, policy_id);


--
-- Name: events events_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.events
    ADD CONSTRAINT events_pkey PRIMARY KEY (id);


--
-- Name: evidence evidence_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.evidence
    ADD CONSTRAINT evidence_pkey PRIMARY KEY (id);


--
-- Name: licence_files licence_files_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_files
    ADD CONSTRAINT licence_files_pkey PRIMARY KEY (id);


--
-- Name: licence_terms licence_terms_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_terms
    ADD CONSTRAINT licence_terms_pkey PRIMARY KEY (id);


--
-- Name: licence_types licence_types_department_name_key; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_types
    ADD CONSTRAINT licence_types_department_name_key UNIQUE (department, name);


--
-- Name: licence_types licence_types_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_types
    ADD CONSTRAINT licence_types_pkey PRIMARY KEY (id);


--
-- Name: licences licences_name_key; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licences
    ADD CONSTRAINT licences_name_key UNIQUE (name);


--
-- Name: licences licences_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licences
    ADD CONSTRAINT licences_pkey PRIMARY KEY (id);


--
-- Name: pillars pillars_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.pillars
    ADD CONSTRAINT pillars_pkey PRIMARY KEY (pillar);


--
-- Name: requests requests_pkey; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.requests
    ADD CONSTRAINT requests_pkey PRIMARY KEY (id);


--
-- Name: requests requests_request_no_key; Type: CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.requests
    ADD CONSTRAINT requests_request_no_key UNIQUE (request_no);


--
-- Name: cogs_lines cogs_lines_pkey; Type: CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.cogs_lines
    ADD CONSTRAINT cogs_lines_pkey PRIMARY KEY (id);


--
-- Name: cogs_postings cogs_postings_pkey; Type: CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.cogs_postings
    ADD CONSTRAINT cogs_postings_pkey PRIMARY KEY (invoice_id);


--
-- Name: production_inputs production_inputs_pkey; Type: CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.production_inputs
    ADD CONSTRAINT production_inputs_pkey PRIMARY KEY (id);


--
-- Name: production_output production_output_pkey; Type: CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.production_output
    ADD CONSTRAINT production_output_pkey PRIMARY KEY (period, sku);


--
-- Name: standard_costs standard_costs_pkey; Type: CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.standard_costs
    ADD CONSTRAINT standard_costs_pkey PRIMARY KEY (period, sku);


--
-- Name: checks checks_pkey; Type: CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.checks
    ADD CONSTRAINT checks_pkey PRIMARY KEY (id);


--
-- Name: hold_releases hold_releases_pkey; Type: CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.hold_releases
    ADD CONSTRAINT hold_releases_pkey PRIMARY KEY (id);


--
-- Name: holds holds_pkey; Type: CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.holds
    ADD CONSTRAINT holds_pkey PRIMARY KEY (id);


--
-- Name: overrides overrides_pkey; Type: CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.overrides
    ADD CONSTRAINT overrides_pkey PRIMARY KEY (id);


--
-- Name: reservations reservations_pkey; Type: CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.reservations
    ADD CONSTRAINT reservations_pkey PRIMARY KEY (id);


--
-- Name: contacts contacts_pkey; Type: CONSTRAINT; Schema: customers; Owner: -
--

ALTER TABLE ONLY customers.contacts
    ADD CONSTRAINT contacts_pkey PRIMARY KEY (id);


--
-- Name: customers customers_code_key; Type: CONSTRAINT; Schema: customers; Owner: -
--

ALTER TABLE ONLY customers.customers
    ADD CONSTRAINT customers_code_key UNIQUE (code);


--
-- Name: customers customers_external_ref_key; Type: CONSTRAINT; Schema: customers; Owner: -
--

ALTER TABLE ONLY customers.customers
    ADD CONSTRAINT customers_external_ref_key UNIQUE (external_ref);


--
-- Name: customers customers_pkey; Type: CONSTRAINT; Schema: customers; Owner: -
--

ALTER TABLE ONLY customers.customers
    ADD CONSTRAINT customers_pkey PRIMARY KEY (id);


--
-- Name: documents documents_doc_type_subject_id_version_key; Type: CONSTRAINT; Schema: documents; Owner: -
--

ALTER TABLE ONLY documents.documents
    ADD CONSTRAINT documents_doc_type_subject_id_version_key UNIQUE (doc_type, subject_id, version);


--
-- Name: documents documents_pkey; Type: CONSTRAINT; Schema: documents; Owner: -
--

ALTER TABLE ONLY documents.documents
    ADD CONSTRAINT documents_pkey PRIMARY KEY (id);


--
-- Name: documents documents_storage_key_key; Type: CONSTRAINT; Schema: documents; Owner: -
--

ALTER TABLE ONLY documents.documents
    ADD CONSTRAINT documents_storage_key_key UNIQUE (storage_key);


--
-- Name: appointment_trips appointment_trips_appointment_id_trip_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointment_trips
    ADD CONSTRAINT appointment_trips_appointment_id_trip_no_key UNIQUE (appointment_id, trip_no);


--
-- Name: appointment_trips appointment_trips_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointment_trips
    ADD CONSTRAINT appointment_trips_pkey PRIMARY KEY (id);


--
-- Name: appointments appointments_appt_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_appt_no_key UNIQUE (appt_no);


--
-- Name: appointments appointments_driver_free; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_driver_free EXCLUDE USING gist (driver_id WITH =, tstzrange(depart_at, return_by) WITH &&) WHERE ((status = ANY (ARRAY['SCHEDULED'::text, 'DEPARTED'::text, 'BETWEEN_TRIPS'::text])));


--
-- Name: appointments appointments_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_pkey PRIMARY KEY (id);


--
-- Name: appointments appointments_vehicle_free; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_vehicle_free EXCLUDE USING gist (vehicle_id WITH =, tstzrange(depart_at, return_by) WITH &&) WHERE ((status = ANY (ARRAY['SCHEDULED'::text, 'DEPARTED'::text, 'BETWEEN_TRIPS'::text])));


--
-- Name: breakdowns breakdowns_breakdown_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.breakdowns
    ADD CONSTRAINT breakdowns_breakdown_no_key UNIQUE (breakdown_no);


--
-- Name: breakdowns breakdowns_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.breakdowns
    ADD CONSTRAINT breakdowns_pkey PRIMARY KEY (id);


--
-- Name: bulk_bookings bulk_bookings_bulk_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.bulk_bookings
    ADD CONSTRAINT bulk_bookings_bulk_no_key UNIQUE (bulk_no);


--
-- Name: bulk_bookings bulk_bookings_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.bulk_bookings
    ADD CONSTRAINT bulk_bookings_pkey PRIMARY KEY (id);


--
-- Name: delivery_photos delivery_photos_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.delivery_photos
    ADD CONSTRAINT delivery_photos_pkey PRIMARY KEY (appointment_id);


--
-- Name: driver_events driver_events_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.driver_events
    ADD CONSTRAINT driver_events_pkey PRIMARY KEY (id);


--
-- Name: drivers drivers_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.drivers
    ADD CONSTRAINT drivers_pkey PRIMARY KEY (id);


--
-- Name: fuel_photos fuel_photos_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_photos
    ADD CONSTRAINT fuel_photos_pkey PRIMARY KEY (request_id);


--
-- Name: fuel_requests fuel_requests_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_requests
    ADD CONSTRAINT fuel_requests_pkey PRIMARY KEY (id);


--
-- Name: fuel_requests fuel_requests_request_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_requests
    ADD CONSTRAINT fuel_requests_request_no_key UNIQUE (request_no);


--
-- Name: incident_photos incident_photos_breakdown_id_seq_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.incident_photos
    ADD CONSTRAINT incident_photos_breakdown_id_seq_key UNIQUE (breakdown_id, seq);


--
-- Name: incident_photos incident_photos_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.incident_photos
    ADD CONSTRAINT incident_photos_pkey PRIMARY KEY (id);


--
-- Name: places places_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.places
    ADD CONSTRAINT places_pkey PRIMARY KEY (id);


--
-- Name: positions positions_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.positions
    ADD CONSTRAINT positions_pkey PRIMARY KEY (id);


--
-- Name: routes routes_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.routes
    ADD CONSTRAINT routes_pkey PRIMARY KEY (id);


--
-- Name: routes routes_route_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.routes
    ADD CONSTRAINT routes_route_no_key UNIQUE (route_no);


--
-- Name: service_records service_records_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.service_records
    ADD CONSTRAINT service_records_pkey PRIMARY KEY (id);


--
-- Name: trip_events trip_events_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_events
    ADD CONSTRAINT trip_events_pkey PRIMARY KEY (id);


--
-- Name: trip_routes trip_routes_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_routes
    ADD CONSTRAINT trip_routes_pkey PRIMARY KEY (id);


--
-- Name: trip_tracking trip_tracking_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_tracking
    ADD CONSTRAINT trip_tracking_pkey PRIMARY KEY (appointment_id);


--
-- Name: truck_changes truck_changes_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.truck_changes
    ADD CONSTRAINT truck_changes_pkey PRIMARY KEY (id);


--
-- Name: vehicles vehicles_fleet_no_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.vehicles
    ADD CONSTRAINT vehicles_fleet_no_key UNIQUE (fleet_no);


--
-- Name: vehicles vehicles_pkey; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.vehicles
    ADD CONSTRAINT vehicles_pkey PRIMARY KEY (id);


--
-- Name: vehicles vehicles_reg_key_key; Type: CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.vehicles
    ADD CONSTRAINT vehicles_reg_key_key UNIQUE (reg_key);


--
-- Name: action_items action_items_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.action_items
    ADD CONSTRAINT action_items_pkey PRIMARY KEY (id);


--
-- Name: announcement_branch announcement_branch_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_branch
    ADD CONSTRAINT announcement_branch_pkey PRIMARY KEY (id);


--
-- Name: announcement_department announcement_department_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_department
    ADD CONSTRAINT announcement_department_pkey PRIMARY KEY (id);


--
-- Name: announcement_views announcement_views_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_views
    ADD CONSTRAINT announcement_views_pkey PRIMARY KEY (id);


--
-- Name: announcements announcements_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcements
    ADD CONSTRAINT announcements_pkey PRIMARY KEY (id);


--
-- Name: approval_steps approval_steps_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.approval_steps
    ADD CONSTRAINT approval_steps_pkey PRIMARY KEY (id);


--
-- Name: asset_assignments asset_assignments_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments
    ADD CONSTRAINT asset_assignments_pkey PRIMARY KEY (id);


--
-- Name: asset_depreciations asset_depreciations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_depreciations
    ADD CONSTRAINT asset_depreciations_pkey PRIMARY KEY (id);


--
-- Name: asset_maintenances asset_maintenances_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_maintenances
    ADD CONSTRAINT asset_maintenances_pkey PRIMARY KEY (id);


--
-- Name: asset_types asset_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_types
    ADD CONSTRAINT asset_types_pkey PRIMARY KEY (id);


--
-- Name: assets assets_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.assets
    ADD CONSTRAINT assets_pkey PRIMARY KEY (id);


--
-- Name: attendance_breaks attendance_breaks_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_breaks
    ADD CONSTRAINT attendance_breaks_pkey PRIMARY KEY (id);


--
-- Name: attendance_face_verifications attendance_face_verifications_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_face_verifications
    ADD CONSTRAINT attendance_face_verifications_pkey PRIMARY KEY (id);


--
-- Name: attendance_policies attendance_policies_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_policies
    ADD CONSTRAINT attendance_policies_pkey PRIMARY KEY (id);


--
-- Name: attendance_records attendance_records_employee_id_date_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_employee_id_date_unique UNIQUE (employee_id, date);


--
-- Name: attendance_records attendance_records_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_pkey PRIMARY KEY (id);


--
-- Name: attendance_regularizations attendance_regularizations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations
    ADD CONSTRAINT attendance_regularizations_pkey PRIMARY KEY (id);


--
-- Name: award_types award_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.award_types
    ADD CONSTRAINT award_types_pkey PRIMARY KEY (id);


--
-- Name: awards awards_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.awards
    ADD CONSTRAINT awards_pkey PRIMARY KEY (id);


--
-- Name: branches branches_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.branches
    ADD CONSTRAINT branches_pkey PRIMARY KEY (id);


--
-- Name: cache_locks cache_locks_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.cache_locks
    ADD CONSTRAINT cache_locks_pkey PRIMARY KEY (key);


--
-- Name: cache cache_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.cache
    ADD CONSTRAINT cache_pkey PRIMARY KEY (key);


--
-- Name: candidate_assessments candidate_assessments_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments
    ADD CONSTRAINT candidate_assessments_pkey PRIMARY KEY (id);


--
-- Name: candidate_onboarding candidate_onboarding_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding
    ADD CONSTRAINT candidate_onboarding_pkey PRIMARY KEY (id);


--
-- Name: candidate_sources candidate_sources_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_sources
    ADD CONSTRAINT candidate_sources_pkey PRIMARY KEY (id);


--
-- Name: candidates candidates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_pkey PRIMARY KEY (id);


--
-- Name: checklist_items checklist_items_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.checklist_items
    ADD CONSTRAINT checklist_items_pkey PRIMARY KEY (id);


--
-- Name: complaints complaints_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_pkey PRIMARY KEY (id);


--
-- Name: contacts contacts_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contacts
    ADD CONSTRAINT contacts_pkey PRIMARY KEY (id);


--
-- Name: contract_renewals contract_renewals_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals
    ADD CONSTRAINT contract_renewals_pkey PRIMARY KEY (id);


--
-- Name: contract_templates contract_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_templates
    ADD CONSTRAINT contract_templates_pkey PRIMARY KEY (id);


--
-- Name: contract_types contract_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_types
    ADD CONSTRAINT contract_types_pkey PRIMARY KEY (id);


--
-- Name: currencies currencies_code_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.currencies
    ADD CONSTRAINT currencies_code_unique UNIQUE (code);


--
-- Name: currencies currencies_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.currencies
    ADD CONSTRAINT currencies_pkey PRIMARY KEY (id);


--
-- Name: custom_questions custom_questions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.custom_questions
    ADD CONSTRAINT custom_questions_pkey PRIMARY KEY (id);


--
-- Name: departments departments_name_branch_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments
    ADD CONSTRAINT departments_name_branch_id_unique UNIQUE (name, branch_id);


--
-- Name: departments departments_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments
    ADD CONSTRAINT departments_pkey PRIMARY KEY (id);


--
-- Name: designations designations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.designations
    ADD CONSTRAINT designations_pkey PRIMARY KEY (id);


--
-- Name: document_acknowledgments document_acknowledgments_document_id_user_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_document_id_user_id_unique UNIQUE (document_id, user_id);


--
-- Name: document_acknowledgments document_acknowledgments_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_pkey PRIMARY KEY (id);


--
-- Name: document_categories document_categories_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_categories
    ADD CONSTRAINT document_categories_pkey PRIMARY KEY (id);


--
-- Name: document_templates document_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_templates
    ADD CONSTRAINT document_templates_pkey PRIMARY KEY (id);


--
-- Name: document_types document_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_types
    ADD CONSTRAINT document_types_pkey PRIMARY KEY (id);


--
-- Name: email_template_langs email_template_langs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.email_template_langs
    ADD CONSTRAINT email_template_langs_pkey PRIMARY KEY (id);


--
-- Name: email_templates email_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.email_templates
    ADD CONSTRAINT email_templates_pkey PRIMARY KEY (id);


--
-- Name: employee_assessment_results employee_assessment_results_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_assessment_results
    ADD CONSTRAINT employee_assessment_results_pkey PRIMARY KEY (id);


--
-- Name: employee_contracts employee_contracts_contract_number_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_contract_number_unique UNIQUE (contract_number);


--
-- Name: employee_contracts employee_contracts_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_pkey PRIMARY KEY (id);


--
-- Name: employee_documents employee_documents_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_documents
    ADD CONSTRAINT employee_documents_pkey PRIMARY KEY (id);


--
-- Name: employee_face_descriptors employee_face_descriptors_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_face_descriptors
    ADD CONSTRAINT employee_face_descriptors_pkey PRIMARY KEY (id);


--
-- Name: employee_face_descriptors employee_face_descriptors_user_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_face_descriptors
    ADD CONSTRAINT employee_face_descriptors_user_id_unique UNIQUE (user_id);


--
-- Name: employee_goals employee_goals_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_goals
    ADD CONSTRAINT employee_goals_pkey PRIMARY KEY (id);


--
-- Name: employee_resources employee_resources_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_resources
    ADD CONSTRAINT employee_resources_pkey PRIMARY KEY (id);


--
-- Name: employee_review_ratings employee_review_ratings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_review_ratings
    ADD CONSTRAINT employee_review_ratings_pkey PRIMARY KEY (id);


--
-- Name: employee_reviews employee_reviews_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews
    ADD CONSTRAINT employee_reviews_pkey PRIMARY KEY (id);


--
-- Name: employee_salaries employee_salaries_employee_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_salaries
    ADD CONSTRAINT employee_salaries_employee_id_unique UNIQUE (employee_id);


--
-- Name: employee_salaries employee_salaries_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_salaries
    ADD CONSTRAINT employee_salaries_pkey PRIMARY KEY (id);


--
-- Name: employee_trainings employee_trainings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings
    ADD CONSTRAINT employee_trainings_pkey PRIMARY KEY (id);


--
-- Name: employee_transfers employee_transfers_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_pkey PRIMARY KEY (id);


--
-- Name: employees employees_employee_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_employee_id_unique UNIQUE (employee_id);


--
-- Name: employees employees_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_pkey PRIMARY KEY (id);


--
-- Name: experience_certificate_templates experience_certificate_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.experience_certificate_templates
    ADD CONSTRAINT experience_certificate_templates_pkey PRIMARY KEY (id);


--
-- Name: failed_jobs failed_jobs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.failed_jobs
    ADD CONSTRAINT failed_jobs_pkey PRIMARY KEY (id);


--
-- Name: failed_jobs failed_jobs_uuid_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.failed_jobs
    ADD CONSTRAINT failed_jobs_uuid_unique UNIQUE (uuid);


--
-- Name: goal_types goal_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.goal_types
    ADD CONSTRAINT goal_types_pkey PRIMARY KEY (id);


--
-- Name: holiday_branch holiday_branch_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holiday_branch
    ADD CONSTRAINT holiday_branch_pkey PRIMARY KEY (id);


--
-- Name: holidays holidays_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holidays
    ADD CONSTRAINT holidays_pkey PRIMARY KEY (id);


--
-- Name: hr_documents hr_documents_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents
    ADD CONSTRAINT hr_documents_pkey PRIMARY KEY (id);


--
-- Name: hr_types hr_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_types
    ADD CONSTRAINT hr_types_pkey PRIMARY KEY (id);


--
-- Name: interview_feedback interview_feedback_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_feedback
    ADD CONSTRAINT interview_feedback_pkey PRIMARY KEY (id);


--
-- Name: interview_rounds interview_rounds_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_rounds
    ADD CONSTRAINT interview_rounds_pkey PRIMARY KEY (id);


--
-- Name: interview_types interview_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_types
    ADD CONSTRAINT interview_types_pkey PRIMARY KEY (id);


--
-- Name: interviews interviews_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_pkey PRIMARY KEY (id);


--
-- Name: ip_restrictions ip_restrictions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.ip_restrictions
    ADD CONSTRAINT ip_restrictions_pkey PRIMARY KEY (id);


--
-- Name: job_batches job_batches_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_batches
    ADD CONSTRAINT job_batches_pkey PRIMARY KEY (id);


--
-- Name: job_categories job_categories_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_categories
    ADD CONSTRAINT job_categories_pkey PRIMARY KEY (id);


--
-- Name: job_locations job_locations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_locations
    ADD CONSTRAINT job_locations_pkey PRIMARY KEY (id);


--
-- Name: job_postings job_postings_code_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_code_unique UNIQUE (code);


--
-- Name: job_postings job_postings_job_code_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_job_code_unique UNIQUE (job_code);


--
-- Name: job_postings job_postings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_pkey PRIMARY KEY (id);


--
-- Name: job_requisitions job_requisitions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_pkey PRIMARY KEY (id);


--
-- Name: job_requisitions job_requisitions_requisition_code_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_requisition_code_unique UNIQUE (requisition_code);


--
-- Name: job_types job_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_types
    ADD CONSTRAINT job_types_pkey PRIMARY KEY (id);


--
-- Name: jobs jobs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.jobs
    ADD CONSTRAINT jobs_pkey PRIMARY KEY (id);


--
-- Name: joining_letter_templates joining_letter_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.joining_letter_templates
    ADD CONSTRAINT joining_letter_templates_pkey PRIMARY KEY (id);


--
-- Name: keycloak_sessions keycloak_sessions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.keycloak_sessions
    ADD CONSTRAINT keycloak_sessions_pkey PRIMARY KEY (id);


--
-- Name: keycloak_sessions keycloak_sessions_session_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.keycloak_sessions
    ADD CONSTRAINT keycloak_sessions_session_id_unique UNIQUE (session_id);


--
-- Name: landing_page_custom_pages landing_page_custom_pages_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.landing_page_custom_pages
    ADD CONSTRAINT landing_page_custom_pages_pkey PRIMARY KEY (id);


--
-- Name: landing_page_custom_pages landing_page_custom_pages_slug_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.landing_page_custom_pages
    ADD CONSTRAINT landing_page_custom_pages_slug_unique UNIQUE (slug);


--
-- Name: landing_page_settings landing_page_settings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.landing_page_settings
    ADD CONSTRAINT landing_page_settings_pkey PRIMARY KEY (id);


--
-- Name: leave_application_approvals leave_app_approval_stage_approver_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_application_approvals
    ADD CONSTRAINT leave_app_approval_stage_approver_unique UNIQUE (leave_application_id, stage, approver_id);


--
-- Name: leave_application_approvals leave_application_approvals_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_application_approvals
    ADD CONSTRAINT leave_application_approvals_pkey PRIMARY KEY (id);


--
-- Name: leave_applications leave_applications_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_pkey PRIMARY KEY (id);


--
-- Name: leave_balance_syncs leave_balance_syncs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balance_syncs
    ADD CONSTRAINT leave_balance_syncs_pkey PRIMARY KEY (id);


--
-- Name: leave_balances leave_balances_employee_id_leave_type_id_year_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_employee_id_leave_type_id_year_unique UNIQUE (employee_id, leave_type_id, year);


--
-- Name: leave_balances leave_balances_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_pkey PRIMARY KEY (id);


--
-- Name: leave_policies leave_policies_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_policies
    ADD CONSTRAINT leave_policies_pkey PRIMARY KEY (id);


--
-- Name: leave_types leave_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_types
    ADD CONSTRAINT leave_types_pkey PRIMARY KEY (id);


--
-- Name: leave_workflow_settings leave_workflow_settings_company_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_workflow_settings
    ADD CONSTRAINT leave_workflow_settings_company_id_unique UNIQUE (company_id);


--
-- Name: leave_workflow_settings leave_workflow_settings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_workflow_settings
    ADD CONSTRAINT leave_workflow_settings_pkey PRIMARY KEY (id);


--
-- Name: login_histories login_histories_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.login_histories
    ADD CONSTRAINT login_histories_pkey PRIMARY KEY (id);


--
-- Name: meal_menu_schedules meal_menu_schedules_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules
    ADD CONSTRAINT meal_menu_schedules_pkey PRIMARY KEY (id);


--
-- Name: meal_menu_schedules meal_menu_schedules_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules
    ADD CONSTRAINT meal_menu_schedules_unique UNIQUE (meal_menu_id, schedule_scope, schedule_date);


--
-- Name: meal_menus meal_menus_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menus
    ADD CONSTRAINT meal_menus_pkey PRIMARY KEY (id);


--
-- Name: meal_selections meal_selections_employee_id_service_date_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections
    ADD CONSTRAINT meal_selections_employee_id_service_date_unique UNIQUE (employee_id, service_date);


--
-- Name: meal_selections meal_selections_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections
    ADD CONSTRAINT meal_selections_pkey PRIMARY KEY (id);


--
-- Name: media_directories media_directories_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_directories
    ADD CONSTRAINT media_directories_pkey PRIMARY KEY (id);


--
-- Name: media_directories media_directories_slug_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_directories
    ADD CONSTRAINT media_directories_slug_unique UNIQUE (slug);


--
-- Name: media_items media_items_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_items
    ADD CONSTRAINT media_items_pkey PRIMARY KEY (id);


--
-- Name: media media_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media
    ADD CONSTRAINT media_pkey PRIMARY KEY (id);


--
-- Name: media media_uuid_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media
    ADD CONSTRAINT media_uuid_unique UNIQUE (uuid);


--
-- Name: meeting_attendees meeting_attendees_meeting_id_user_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees
    ADD CONSTRAINT meeting_attendees_meeting_id_user_id_unique UNIQUE (meeting_id, user_id);


--
-- Name: meeting_attendees meeting_attendees_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees
    ADD CONSTRAINT meeting_attendees_pkey PRIMARY KEY (id);


--
-- Name: meeting_minutes meeting_minutes_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_minutes
    ADD CONSTRAINT meeting_minutes_pkey PRIMARY KEY (id);


--
-- Name: meeting_rooms meeting_rooms_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_rooms
    ADD CONSTRAINT meeting_rooms_pkey PRIMARY KEY (id);


--
-- Name: meeting_types meeting_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_types
    ADD CONSTRAINT meeting_types_pkey PRIMARY KEY (id);


--
-- Name: meetings meetings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings
    ADD CONSTRAINT meetings_pkey PRIMARY KEY (id);


--
-- Name: migrations migrations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.migrations
    ADD CONSTRAINT migrations_pkey PRIMARY KEY (id);


--
-- Name: model_has_permissions model_has_permissions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.model_has_permissions
    ADD CONSTRAINT model_has_permissions_pkey PRIMARY KEY (permission_id, model_id, model_type);


--
-- Name: model_has_roles model_has_roles_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.model_has_roles
    ADD CONSTRAINT model_has_roles_pkey PRIMARY KEY (role_id, model_id, model_type);


--
-- Name: news_letters news_letters_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.news_letters
    ADD CONSTRAINT news_letters_pkey PRIMARY KEY (id);


--
-- Name: noc_templates noc_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.noc_templates
    ADD CONSTRAINT noc_templates_pkey PRIMARY KEY (id);


--
-- Name: offer_templates offer_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offer_templates
    ADD CONSTRAINT offer_templates_pkey PRIMARY KEY (id);


--
-- Name: offers offers_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_pkey PRIMARY KEY (id);


--
-- Name: onboarding_checklists onboarding_checklists_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.onboarding_checklists
    ADD CONSTRAINT onboarding_checklists_pkey PRIMARY KEY (id);


--
-- Name: password_reset_tokens password_reset_tokens_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.password_reset_tokens
    ADD CONSTRAINT password_reset_tokens_pkey PRIMARY KEY (email);


--
-- Name: payment_settings payment_settings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payment_settings
    ADD CONSTRAINT payment_settings_pkey PRIMARY KEY (id);


--
-- Name: payment_settings payment_settings_user_id_key_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payment_settings
    ADD CONSTRAINT payment_settings_user_id_key_unique UNIQUE (user_id, key);


--
-- Name: payroll_entries payroll_entries_payroll_run_id_employee_id_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries
    ADD CONSTRAINT payroll_entries_payroll_run_id_employee_id_unique UNIQUE (payroll_run_id, employee_id);


--
-- Name: payroll_entries payroll_entries_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries
    ADD CONSTRAINT payroll_entries_pkey PRIMARY KEY (id);


--
-- Name: payroll_runs payroll_runs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_runs
    ADD CONSTRAINT payroll_runs_pkey PRIMARY KEY (id);


--
-- Name: payslips payslips_payslip_number_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips
    ADD CONSTRAINT payslips_payslip_number_unique UNIQUE (payslip_number);


--
-- Name: payslips payslips_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips
    ADD CONSTRAINT payslips_pkey PRIMARY KEY (id);


--
-- Name: performance_indicator_categories performance_indicator_categories_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicator_categories
    ADD CONSTRAINT performance_indicator_categories_pkey PRIMARY KEY (id);


--
-- Name: performance_indicators performance_indicators_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicators
    ADD CONSTRAINT performance_indicators_pkey PRIMARY KEY (id);


--
-- Name: permissions permissions_name_guard_name_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.permissions
    ADD CONSTRAINT permissions_name_guard_name_unique UNIQUE (name, guard_name);


--
-- Name: permissions permissions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.permissions
    ADD CONSTRAINT permissions_pkey PRIMARY KEY (id);


--
-- Name: promotions promotions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.promotions
    ADD CONSTRAINT promotions_pkey PRIMARY KEY (id);


--
-- Name: resignations resignations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.resignations
    ADD CONSTRAINT resignations_pkey PRIMARY KEY (id);


--
-- Name: review_cycles review_cycles_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.review_cycles
    ADD CONSTRAINT review_cycles_pkey PRIMARY KEY (id);


--
-- Name: role_has_permissions role_has_permissions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.role_has_permissions
    ADD CONSTRAINT role_has_permissions_pkey PRIMARY KEY (permission_id, role_id);


--
-- Name: roles roles_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.roles
    ADD CONSTRAINT roles_pkey PRIMARY KEY (id);


--
-- Name: salary_components salary_components_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.salary_components
    ADD CONSTRAINT salary_components_pkey PRIMARY KEY (id);


--
-- Name: sessions sessions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.sessions
    ADD CONSTRAINT sessions_pkey PRIMARY KEY (id);


--
-- Name: settings settings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.settings
    ADD CONSTRAINT settings_pkey PRIMARY KEY (id);


--
-- Name: settings settings_user_id_key_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.settings
    ADD CONSTRAINT settings_user_id_key_unique UNIQUE (user_id, key);


--
-- Name: shifts shifts_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.shifts
    ADD CONSTRAINT shifts_pkey PRIMARY KEY (id);


--
-- Name: terminations terminations_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations
    ADD CONSTRAINT terminations_pkey PRIMARY KEY (id);


--
-- Name: time_entries time_entries_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.time_entries
    ADD CONSTRAINT time_entries_pkey PRIMARY KEY (id);


--
-- Name: training_assessments training_assessments_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_assessments
    ADD CONSTRAINT training_assessments_pkey PRIMARY KEY (id);


--
-- Name: training_programs training_programs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_programs
    ADD CONSTRAINT training_programs_pkey PRIMARY KEY (id);


--
-- Name: training_session_attendance training_session_attendance_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_attendance
    ADD CONSTRAINT training_session_attendance_pkey PRIMARY KEY (id);


--
-- Name: training_session_trainer training_session_trainer_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_trainer
    ADD CONSTRAINT training_session_trainer_pkey PRIMARY KEY (id);


--
-- Name: training_sessions training_sessions_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_sessions
    ADD CONSTRAINT training_sessions_pkey PRIMARY KEY (id);


--
-- Name: training_type_department training_type_department_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_type_department
    ADD CONSTRAINT training_type_department_pkey PRIMARY KEY (id);


--
-- Name: training_types training_types_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_types
    ADD CONSTRAINT training_types_pkey PRIMARY KEY (id);


--
-- Name: trip_expenses trip_expenses_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trip_expenses
    ADD CONSTRAINT trip_expenses_pkey PRIMARY KEY (id);


--
-- Name: trips trips_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trips
    ADD CONSTRAINT trips_pkey PRIMARY KEY (id);


--
-- Name: user_email_templates user_email_templates_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.user_email_templates
    ADD CONSTRAINT user_email_templates_pkey PRIMARY KEY (id);


--
-- Name: users users_email_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.users
    ADD CONSTRAINT users_email_unique UNIQUE (email);


--
-- Name: users users_keycloak_subject_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.users
    ADD CONSTRAINT users_keycloak_subject_unique UNIQUE (keycloak_subject);


--
-- Name: users users_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.users
    ADD CONSTRAINT users_pkey PRIMARY KEY (id);


--
-- Name: users users_slug_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.users
    ADD CONSTRAINT users_slug_unique UNIQUE (slug);


--
-- Name: visitor_logs visitor_logs_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.visitor_logs
    ADD CONSTRAINT visitor_logs_pkey PRIMARY KEY (id);


--
-- Name: warnings warnings_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_pkey PRIMARY KEY (id);


--
-- Name: web_authn_credentials web_authn_credentials_credential_id_hash_unique; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.web_authn_credentials
    ADD CONSTRAINT web_authn_credentials_credential_id_hash_unique UNIQUE (credential_id_hash);


--
-- Name: web_authn_credentials web_authn_credentials_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.web_authn_credentials
    ADD CONSTRAINT web_authn_credentials_pkey PRIMARY KEY (id);


--
-- Name: webhooks webhooks_pkey; Type: CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.webhooks
    ADD CONSTRAINT webhooks_pkey PRIMARY KEY (id);


--
-- Name: actions actions_action_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.actions
    ADD CONSTRAINT actions_action_no_key UNIQUE (action_no);


--
-- Name: actions actions_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.actions
    ADD CONSTRAINT actions_pkey PRIMARY KEY (id);


--
-- Name: contacts contacts_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.contacts
    ADD CONSTRAINT contacts_pkey PRIMARY KEY (id);


--
-- Name: document_reviews document_reviews_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.document_reviews
    ADD CONSTRAINT document_reviews_pkey PRIMARY KEY (id);


--
-- Name: documents documents_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.documents
    ADD CONSTRAINT documents_pkey PRIMARY KEY (id);


--
-- Name: env_limits env_limits_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.env_limits
    ADD CONSTRAINT env_limits_pkey PRIMARY KEY (parameter);


--
-- Name: env_readings env_readings_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.env_readings
    ADD CONSTRAINT env_readings_pkey PRIMARY KEY (id);


--
-- Name: files files_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.files
    ADD CONSTRAINT files_pkey PRIMARY KEY (id);


--
-- Name: hours hours_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.hours
    ADD CONSTRAINT hours_pkey PRIMARY KEY (month);


--
-- Name: incident_comments incident_comments_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incident_comments
    ADD CONSTRAINT incident_comments_pkey PRIMARY KEY (id);


--
-- Name: incident_notices incident_notices_incident_id_authority_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incident_notices
    ADD CONSTRAINT incident_notices_incident_id_authority_key UNIQUE (incident_id, authority);


--
-- Name: incident_notices incident_notices_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incident_notices
    ADD CONSTRAINT incident_notices_pkey PRIMARY KEY (id);


--
-- Name: incidents incidents_incident_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incidents
    ADD CONSTRAINT incidents_incident_no_key UNIQUE (incident_no);


--
-- Name: incidents incidents_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incidents
    ADD CONSTRAINT incidents_pkey PRIMARY KEY (id);


--
-- Name: inspections inspections_inspection_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.inspections
    ADD CONSTRAINT inspections_inspection_no_key UNIQUE (inspection_no);


--
-- Name: inspections inspections_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.inspections
    ADD CONSTRAINT inspections_pkey PRIMARY KEY (id);


--
-- Name: permits permits_permit_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.permits
    ADD CONSTRAINT permits_permit_no_key UNIQUE (permit_no);


--
-- Name: permits permits_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.permits
    ADD CONSTRAINT permits_pkey PRIMARY KEY (id);


--
-- Name: risks risks_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.risks
    ADD CONSTRAINT risks_pkey PRIMARY KEY (id);


--
-- Name: risks risks_risk_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.risks
    ADD CONSTRAINT risks_risk_no_key UNIQUE (risk_no);


--
-- Name: spills spills_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.spills
    ADD CONSTRAINT spills_pkey PRIMARY KEY (id);


--
-- Name: spills spills_spill_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.spills
    ADD CONSTRAINT spills_spill_no_key UNIQUE (spill_no);


--
-- Name: standards standards_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.standards
    ADD CONSTRAINT standards_pkey PRIMARY KEY (id);


--
-- Name: toolbox_tasks toolbox_tasks_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.toolbox_tasks
    ADD CONSTRAINT toolbox_tasks_pkey PRIMARY KEY (id);


--
-- Name: toolbox_tasks toolbox_tasks_training_id_seq_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.toolbox_tasks
    ADD CONSTRAINT toolbox_tasks_training_id_seq_key UNIQUE (training_id, seq);


--
-- Name: training_attendees training_attendees_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.training_attendees
    ADD CONSTRAINT training_attendees_pkey PRIMARY KEY (id);


--
-- Name: training_attendees training_attendees_training_id_name_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.training_attendees
    ADD CONSTRAINT training_attendees_training_id_name_key UNIQUE (training_id, name);


--
-- Name: trainings trainings_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.trainings
    ADD CONSTRAINT trainings_pkey PRIMARY KEY (id);


--
-- Name: waste_loads waste_loads_load_no_key; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.waste_loads
    ADD CONSTRAINT waste_loads_load_no_key UNIQUE (load_no);


--
-- Name: waste_loads waste_loads_pkey; Type: CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.waste_loads
    ADD CONSTRAINT waste_loads_pkey PRIMARY KEY (id);


--
-- Name: inbox inbox_pkey; Type: CONSTRAINT; Schema: integration; Owner: -
--

ALTER TABLE ONLY integration.inbox
    ADD CONSTRAINT inbox_pkey PRIMARY KEY (message_id);


--
-- Name: adjustments adjustments_adj_no_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.adjustments
    ADD CONSTRAINT adjustments_adj_no_key UNIQUE (adj_no);


--
-- Name: adjustments adjustments_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.adjustments
    ADD CONSTRAINT adjustments_pkey PRIMARY KEY (id);


--
-- Name: balances balances_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.balances
    ADD CONSTRAINT balances_pkey PRIMARY KEY (item_id, location);


--
-- Name: count_lines count_lines_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.count_lines
    ADD CONSTRAINT count_lines_pkey PRIMARY KEY (count_id, item_id);


--
-- Name: counts counts_count_no_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.counts
    ADD CONSTRAINT counts_count_no_key UNIQUE (count_no);


--
-- Name: counts counts_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.counts
    ADD CONSTRAINT counts_pkey PRIMARY KEY (id);


--
-- Name: disposals disposals_disposal_no_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.disposals
    ADD CONSTRAINT disposals_disposal_no_key UNIQUE (disposal_no);


--
-- Name: disposals disposals_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.disposals
    ADD CONSTRAINT disposals_pkey PRIMARY KEY (id);


--
-- Name: forecast_snapshots forecast_snapshots_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.forecast_snapshots
    ADD CONSTRAINT forecast_snapshots_pkey PRIMARY KEY (made_on, item_id, days);


--
-- Name: items items_code_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.items
    ADD CONSTRAINT items_code_key UNIQUE (code);


--
-- Name: items items_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.items
    ADD CONSTRAINT items_pkey PRIMARY KEY (id);


--
-- Name: items items_sku_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.items
    ADD CONSTRAINT items_sku_key UNIQUE (sku);


--
-- Name: loading_photos loading_photos_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.loading_photos
    ADD CONSTRAINT loading_photos_pkey PRIMARY KEY (id);


--
-- Name: movements movements_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.movements
    ADD CONSTRAINT movements_pkey PRIMARY KEY (id);


--
-- Name: movements movements_source_type_source_id_kind_item_id_location_key; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.movements
    ADD CONSTRAINT movements_source_type_source_id_kind_item_id_location_key UNIQUE (source_type, source_id, kind, item_id, location);


--
-- Name: planning_items planning_items_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.planning_items
    ADD CONSTRAINT planning_items_pkey PRIMARY KEY (item_id);


--
-- Name: planning_settings planning_settings_pkey; Type: CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.planning_settings
    ADD CONSTRAINT planning_settings_pkey PRIMARY KEY (id);


--
-- Name: accounts accounts_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.accounts
    ADD CONSTRAINT accounts_pkey PRIMARY KEY (code);


--
-- Name: accounts accounts_purpose_key; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.accounts
    ADD CONSTRAINT accounts_purpose_key UNIQUE (purpose);


--
-- Name: fiscal_periods fiscal_periods_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.fiscal_periods
    ADD CONSTRAINT fiscal_periods_pkey PRIMARY KEY (period);


--
-- Name: fx_rates fx_rates_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.fx_rates
    ADD CONSTRAINT fx_rates_pkey PRIMARY KEY (currency, rate_date);


--
-- Name: journal_entries journal_entries_entry_no_key; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_entries
    ADD CONSTRAINT journal_entries_entry_no_key UNIQUE (entry_no);


--
-- Name: journal_entries journal_entries_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_entries
    ADD CONSTRAINT journal_entries_pkey PRIMARY KEY (id);


--
-- Name: journal_entries journal_entries_reversal_of_key; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_entries
    ADD CONSTRAINT journal_entries_reversal_of_key UNIQUE (reversal_of);


--
-- Name: journal_lines journal_lines_entry_id_line_no_key; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_lines
    ADD CONSTRAINT journal_lines_entry_id_line_no_key UNIQUE (entry_id, line_no);


--
-- Name: journal_lines journal_lines_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_lines
    ADD CONSTRAINT journal_lines_pkey PRIMARY KEY (id);


--
-- Name: manual_journals manual_journals_journal_no_key; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.manual_journals
    ADD CONSTRAINT manual_journals_journal_no_key UNIQUE (journal_no);


--
-- Name: manual_journals manual_journals_pkey; Type: CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.manual_journals
    ADD CONSTRAINT manual_journals_pkey PRIMARY KEY (id);


--
-- Name: outbox outbox_dedupe_key_key; Type: CONSTRAINT; Schema: notifications; Owner: -
--

ALTER TABLE ONLY notifications.outbox
    ADD CONSTRAINT outbox_dedupe_key_key UNIQUE (dedupe_key);


--
-- Name: outbox outbox_pkey; Type: CONSTRAINT; Schema: notifications; Owner: -
--

ALTER TABLE ONLY notifications.outbox
    ADD CONSTRAINT outbox_pkey PRIMARY KEY (id);


--
-- Name: advance_applications advance_applications_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advance_applications
    ADD CONSTRAINT advance_applications_pkey PRIMARY KEY (id);


--
-- Name: advances advances_advance_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advances
    ADD CONSTRAINT advances_advance_no_key UNIQUE (advance_no);


--
-- Name: advances advances_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advances
    ADD CONSTRAINT advances_pkey PRIMARY KEY (id);


--
-- Name: bill_files bill_files_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_files
    ADD CONSTRAINT bill_files_pkey PRIMARY KEY (id);


--
-- Name: bill_lines bill_lines_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_lines
    ADD CONSTRAINT bill_lines_pkey PRIMARY KEY (id);


--
-- Name: bill_taxes bill_taxes_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_taxes
    ADD CONSTRAINT bill_taxes_pkey PRIMARY KEY (bill_id, component);


--
-- Name: bills bills_bill_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bills
    ADD CONSTRAINT bills_bill_no_key UNIQUE (bill_no);


--
-- Name: bills bills_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bills
    ADD CONSTRAINT bills_pkey PRIMARY KEY (id);


--
-- Name: debit_notes debit_notes_note_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.debit_notes
    ADD CONSTRAINT debit_notes_note_no_key UNIQUE (note_no);


--
-- Name: debit_notes debit_notes_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.debit_notes
    ADD CONSTRAINT debit_notes_pkey PRIMARY KEY (id);


--
-- Name: goods_received goods_received_grn_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.goods_received
    ADD CONSTRAINT goods_received_grn_no_key UNIQUE (grn_no);


--
-- Name: goods_received goods_received_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.goods_received
    ADD CONSTRAINT goods_received_pkey PRIMARY KEY (id);


--
-- Name: grn_returns grn_returns_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.grn_returns
    ADD CONSTRAINT grn_returns_pkey PRIMARY KEY (id);


--
-- Name: grn_returns grn_returns_return_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.grn_returns
    ADD CONSTRAINT grn_returns_return_no_key UNIQUE (return_no);


--
-- Name: landed_cost_allocations landed_cost_allocations_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.landed_cost_allocations
    ADD CONSTRAINT landed_cost_allocations_pkey PRIMARY KEY (id);


--
-- Name: payment_run_items payment_run_items_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_run_items
    ADD CONSTRAINT payment_run_items_pkey PRIMARY KEY (id);


--
-- Name: payment_runs payment_runs_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_runs
    ADD CONSTRAINT payment_runs_pkey PRIMARY KEY (id);


--
-- Name: payment_runs payment_runs_run_no_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_runs
    ADD CONSTRAINT payment_runs_run_no_key UNIQUE (run_no);


--
-- Name: ppv_closes ppv_closes_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.ppv_closes
    ADD CONSTRAINT ppv_closes_pkey PRIMARY KEY (id);


--
-- Name: supplier_files supplier_files_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.supplier_files
    ADD CONSTRAINT supplier_files_pkey PRIMARY KEY (id);


--
-- Name: suppliers suppliers_code_key; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.suppliers
    ADD CONSTRAINT suppliers_code_key UNIQUE (code);


--
-- Name: suppliers suppliers_pkey; Type: CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.suppliers
    ADD CONSTRAINT suppliers_pkey PRIMARY KEY (id);


--
-- Name: audit_log audit_log_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.audit_log
    ADD CONSTRAINT audit_log_pkey PRIMARY KEY (id);


--
-- Name: executive_cases executive_cases_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.executive_cases
    ADD CONSTRAINT executive_cases_pkey PRIMARY KEY (exception_key);


--
-- Name: idempotency_keys idempotency_keys_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.idempotency_keys
    ADD CONSTRAINT idempotency_keys_pkey PRIMARY KEY (scope, key);


--
-- Name: number_series number_series_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.number_series
    ADD CONSTRAINT number_series_pkey PRIMARY KEY (series, year);


--
-- Name: request_log request_log_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.request_log
    ADD CONSTRAINT request_log_pkey PRIMARY KEY (id);


--
-- Name: settings settings_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.settings
    ADD CONSTRAINT settings_pkey PRIMARY KEY (key);


--
-- Name: shedlock shedlock_pkey; Type: CONSTRAINT; Schema: platform; Owner: -
--

ALTER TABLE ONLY platform.shedlock
    ADD CONSTRAINT shedlock_pkey PRIMARY KEY (name);


--
-- Name: access_links access_links_pkey; Type: CONSTRAINT; Schema: portal; Owner: -
--

ALTER TABLE ONLY portal.access_links
    ADD CONSTRAINT access_links_pkey PRIMARY KEY (id);


--
-- Name: access_links access_links_token_hash_key; Type: CONSTRAINT; Schema: portal; Owner: -
--

ALTER TABLE ONLY portal.access_links
    ADD CONSTRAINT access_links_token_hash_key UNIQUE (token_hash);


--
-- Name: price_changes price_changes_change_no_key; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_changes
    ADD CONSTRAINT price_changes_change_no_key UNIQUE (change_no);


--
-- Name: price_changes price_changes_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_changes
    ADD CONSTRAINT price_changes_pkey PRIMARY KEY (id);


--
-- Name: price_list_items price_list_items_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_list_items
    ADD CONSTRAINT price_list_items_pkey PRIMARY KEY (id);


--
-- Name: price_list_items price_list_items_price_list_id_sku_uom_min_qty_daterange_excl; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_list_items
    ADD CONSTRAINT price_list_items_price_list_id_sku_uom_min_qty_daterange_excl EXCLUDE USING gist (price_list_id WITH =, sku WITH =, uom WITH =, min_qty WITH =, daterange(valid_from, COALESCE(valid_to, 'infinity'::date), '[]'::text) WITH &&);


--
-- Name: price_lists price_lists_code_key; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_lists
    ADD CONSTRAINT price_lists_code_key UNIQUE (code);


--
-- Name: price_lists price_lists_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_lists
    ADD CONSTRAINT price_lists_pkey PRIMARY KEY (id);


--
-- Name: products products_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.products
    ADD CONSTRAINT products_pkey PRIMARY KEY (sku);


--
-- Name: tax_codes tax_codes_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.tax_codes
    ADD CONSTRAINT tax_codes_pkey PRIMARY KEY (code);


--
-- Name: tax_components tax_components_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.tax_components
    ADD CONSTRAINT tax_components_pkey PRIMARY KEY (tax_code, seq);


--
-- Name: wht_exemptions wht_exemptions_pkey; Type: CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.wht_exemptions
    ADD CONSTRAINT wht_exemptions_pkey PRIMARY KEY (id);


--
-- Name: budgets budgets_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.budgets
    ADD CONSTRAINT budgets_pkey PRIMARY KEY (department, year);


--
-- Name: category_accounts category_accounts_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.category_accounts
    ADD CONSTRAINT category_accounts_pkey PRIMARY KEY (category);


--
-- Name: delivery_appointments delivery_appointments_appointment_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_appointment_no_key UNIQUE (appointment_no);


--
-- Name: delivery_appointments delivery_appointments_gate_pass_id_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_gate_pass_id_key UNIQUE (gate_pass_id);


--
-- Name: delivery_appointments delivery_appointments_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_pkey PRIMARY KEY (id);


--
-- Name: delivery_appointments delivery_appointments_ticket_id_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_ticket_id_key UNIQUE (ticket_id);


--
-- Name: files files_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.files
    ADD CONSTRAINT files_pkey PRIMARY KEY (id);


--
-- Name: invoice_lines invoice_lines_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoice_lines
    ADD CONSTRAINT invoice_lines_pkey PRIMARY KEY (invoice_id, order_line_id);


--
-- Name: invoices invoices_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoices
    ADD CONSTRAINT invoices_pkey PRIMARY KEY (id);


--
-- Name: order_lines order_lines_order_id_line_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.order_lines
    ADD CONSTRAINT order_lines_order_id_line_no_key UNIQUE (order_id, line_no);


--
-- Name: order_lines order_lines_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.order_lines
    ADD CONSTRAINT order_lines_pkey PRIMARY KEY (id);


--
-- Name: orders orders_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);


--
-- Name: orders orders_po_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.orders
    ADD CONSTRAINT orders_po_no_key UNIQUE (po_no);


--
-- Name: quote_lines quote_lines_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_lines
    ADD CONSTRAINT quote_lines_pkey PRIMARY KEY (quote_id, requisition_line_id);


--
-- Name: quote_requests quote_requests_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_requests
    ADD CONSTRAINT quote_requests_pkey PRIMARY KEY (id);


--
-- Name: quote_requests quote_requests_rfq_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_requests
    ADD CONSTRAINT quote_requests_rfq_no_key UNIQUE (rfq_no);


--
-- Name: quotes quotes_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quotes
    ADD CONSTRAINT quotes_pkey PRIMARY KEY (id);


--
-- Name: quotes quotes_quote_request_id_supplier_id_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quotes
    ADD CONSTRAINT quotes_quote_request_id_supplier_id_key UNIQUE (quote_request_id, supplier_id);


--
-- Name: receipt_lines receipt_lines_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipt_lines
    ADD CONSTRAINT receipt_lines_pkey PRIMARY KEY (id);


--
-- Name: receipt_lines receipt_lines_receipt_id_order_line_id_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipt_lines
    ADD CONSTRAINT receipt_lines_receipt_id_order_line_id_key UNIQUE (receipt_id, order_line_id);


--
-- Name: receipts receipts_grn_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipts
    ADD CONSTRAINT receipts_grn_no_key UNIQUE (grn_no);


--
-- Name: receipts receipts_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipts
    ADD CONSTRAINT receipts_pkey PRIMARY KEY (id);


--
-- Name: receipts receipts_ticket_id_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipts
    ADD CONSTRAINT receipts_ticket_id_key UNIQUE (ticket_id);


--
-- Name: requisition_lines requisition_lines_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisition_lines
    ADD CONSTRAINT requisition_lines_pkey PRIMARY KEY (id);


--
-- Name: requisition_lines requisition_lines_requisition_id_line_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisition_lines
    ADD CONSTRAINT requisition_lines_requisition_id_line_no_key UNIQUE (requisition_id, line_no);


--
-- Name: requisitions requisitions_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisitions
    ADD CONSTRAINT requisitions_pkey PRIMARY KEY (id);


--
-- Name: requisitions requisitions_req_no_key; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisitions
    ADD CONSTRAINT requisitions_req_no_key UNIQUE (req_no);


--
-- Name: settings settings_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.settings
    ADD CONSTRAINT settings_pkey PRIMARY KEY (id);


--
-- Name: supplier_profiles supplier_profiles_pkey; Type: CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.supplier_profiles
    ADD CONSTRAINT supplier_profiles_pkey PRIMARY KEY (supplier_id);


--
-- Name: boq_lines boq_lines_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.boq_lines
    ADD CONSTRAINT boq_lines_pkey PRIMARY KEY (boq_id, item_id);


--
-- Name: boqs boqs_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.boqs
    ADD CONSTRAINT boqs_pkey PRIMARY KEY (id);


--
-- Name: boqs boqs_product_sku_version_key; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.boqs
    ADD CONSTRAINT boqs_product_sku_version_key UNIQUE (product_sku, version);


--
-- Name: mill_logs mill_logs_log_date_hour_key; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.mill_logs
    ADD CONSTRAINT mill_logs_log_date_hour_key UNIQUE (log_date, hour);


--
-- Name: mill_logs mill_logs_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.mill_logs
    ADD CONSTRAINT mill_logs_pkey PRIMARY KEY (id);


--
-- Name: order_demands order_demands_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.order_demands
    ADD CONSTRAINT order_demands_pkey PRIMARY KEY (order_id, sales_order_id);


--
-- Name: order_materials order_materials_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.order_materials
    ADD CONSTRAINT order_materials_pkey PRIMARY KEY (order_id, item_id);


--
-- Name: orders orders_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);


--
-- Name: orders orders_prod_no_key; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.orders
    ADD CONSTRAINT orders_prod_no_key UNIQUE (prod_no);


--
-- Name: transactions transactions_pkey; Type: CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.transactions
    ADD CONSTRAINT transactions_pkey PRIMARY KEY (id);


--
-- Name: event_publication event_publication_pkey; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.event_publication
    ADD CONSTRAINT event_publication_pkey PRIMARY KEY (id);


--
-- Name: flyway_schema_history flyway_schema_history_pk; Type: CONSTRAINT; Schema: public; Owner: -
--

ALTER TABLE ONLY public.flyway_schema_history
    ADD CONSTRAINT flyway_schema_history_pk PRIMARY KEY (installed_rank);


--
-- Name: bag_checks bag_checks_check_no_key; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.bag_checks
    ADD CONSTRAINT bag_checks_check_no_key UNIQUE (check_no);


--
-- Name: bag_checks bag_checks_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.bag_checks
    ADD CONSTRAINT bag_checks_pkey PRIMARY KEY (id);


--
-- Name: feedback feedback_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.feedback
    ADD CONSTRAINT feedback_pkey PRIMARY KEY (id);


--
-- Name: releases releases_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.releases
    ADD CONSTRAINT releases_pkey PRIMARY KEY (id);


--
-- Name: results results_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.results
    ADD CONSTRAINT results_pkey PRIMARY KEY (id);


--
-- Name: results results_sample_id_parameter_key; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.results
    ADD CONSTRAINT results_sample_id_parameter_key UNIQUE (sample_id, parameter);


--
-- Name: samples samples_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.samples
    ADD CONSTRAINT samples_pkey PRIMARY KEY (id);


--
-- Name: samples samples_sample_no_key; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.samples
    ADD CONSTRAINT samples_sample_no_key UNIQUE (sample_no);


--
-- Name: settings settings_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.settings
    ADD CONSTRAINT settings_pkey PRIMARY KEY (id);


--
-- Name: specs specs_pkey; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.specs
    ADD CONSTRAINT specs_pkey PRIMARY KEY (id);


--
-- Name: specs specs_subject_parameter_key; Type: CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.specs
    ADD CONSTRAINT specs_subject_parameter_key UNIQUE (subject, parameter);


--
-- Name: allocation_batches allocation_batches_batch_no_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocation_batches
    ADD CONSTRAINT allocation_batches_batch_no_key UNIQUE (batch_no);


--
-- Name: allocation_batches allocation_batches_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocation_batches
    ADD CONSTRAINT allocation_batches_pkey PRIMARY KEY (id);


--
-- Name: allocations allocations_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocations
    ADD CONSTRAINT allocations_pkey PRIMARY KEY (id);


--
-- Name: auto_apply auto_apply_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.auto_apply
    ADD CONSTRAINT auto_apply_pkey PRIMARY KEY (customer_id);


--
-- Name: credit_notes credit_notes_cn_no_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.credit_notes
    ADD CONSTRAINT credit_notes_cn_no_key UNIQUE (cn_no);


--
-- Name: credit_notes credit_notes_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.credit_notes
    ADD CONSTRAINT credit_notes_pkey PRIMARY KEY (id);


--
-- Name: credit_notes credit_notes_verify_token_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.credit_notes
    ADD CONSTRAINT credit_notes_verify_token_key UNIQUE (verify_token);


--
-- Name: rebate_agreements rebate_agreements_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebate_agreements
    ADD CONSTRAINT rebate_agreements_pkey PRIMARY KEY (id);


--
-- Name: rebates rebates_agreement_id_period_start_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebates
    ADD CONSTRAINT rebates_agreement_id_period_start_key UNIQUE (agreement_id, period_start);


--
-- Name: rebates rebates_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebates
    ADD CONSTRAINT rebates_pkey PRIMARY KEY (id);


--
-- Name: receipts receipts_payment_id_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.receipts
    ADD CONSTRAINT receipts_payment_id_key UNIQUE (payment_id);


--
-- Name: receipts receipts_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.receipts
    ADD CONSTRAINT receipts_pkey PRIMARY KEY (id);


--
-- Name: receipts receipts_receipt_no_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.receipts
    ADD CONSTRAINT receipts_receipt_no_key UNIQUE (receipt_no);


--
-- Name: receipts receipts_verify_token_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.receipts
    ADD CONSTRAINT receipts_verify_token_key UNIQUE (verify_token);


--
-- Name: refunds refunds_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.refunds
    ADD CONSTRAINT refunds_pkey PRIMARY KEY (id);


--
-- Name: refunds refunds_refund_no_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.refunds
    ADD CONSTRAINT refunds_refund_no_key UNIQUE (refund_no);


--
-- Name: write_offs write_offs_pkey; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.write_offs
    ADD CONSTRAINT write_offs_pkey PRIMARY KEY (id);


--
-- Name: write_offs write_offs_write_off_no_key; Type: CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.write_offs
    ADD CONSTRAINT write_offs_write_off_no_key UNIQUE (write_off_no);


--
-- Name: activities activities_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.activities
    ADD CONSTRAINT activities_pkey PRIMARY KEY (id);


--
-- Name: activity_attachments activity_attachments_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.activity_attachments
    ADD CONSTRAINT activity_attachments_pkey PRIMARY KEY (id);


--
-- Name: application_files application_files_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.application_files
    ADD CONSTRAINT application_files_pkey PRIMARY KEY (id);


--
-- Name: applications applications_app_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.applications
    ADD CONSTRAINT applications_app_no_key UNIQUE (app_no);


--
-- Name: applications applications_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.applications
    ADD CONSTRAINT applications_pkey PRIMARY KEY (id);


--
-- Name: assignments assignments_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.assignments
    ADD CONSTRAINT assignments_pkey PRIMARY KEY (customer_id);


--
-- Name: claim_photos claim_photos_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claim_photos
    ADD CONSTRAINT claim_photos_pkey PRIMARY KEY (id);


--
-- Name: claims claims_claim_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claims
    ADD CONSTRAINT claims_claim_no_key UNIQUE (claim_no);


--
-- Name: claims claims_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claims
    ADD CONSTRAINT claims_pkey PRIMARY KEY (id);


--
-- Name: coaching coaching_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.coaching
    ADD CONSTRAINT coaching_pkey PRIMARY KEY (id);


--
-- Name: complaints complaints_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.complaints
    ADD CONSTRAINT complaints_pkey PRIMARY KEY (id);


--
-- Name: complaints complaints_reference_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.complaints
    ADD CONSTRAINT complaints_reference_key UNIQUE (reference);


--
-- Name: delivery_sites delivery_sites_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.delivery_sites
    ADD CONSTRAINT delivery_sites_pkey PRIMARY KEY (id);


--
-- Name: distributor_expenses distributor_expenses_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_expenses
    ADD CONSTRAINT distributor_expenses_pkey PRIMARY KEY (id);


--
-- Name: distributor_settings distributor_settings_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_settings
    ADD CONSTRAINT distributor_settings_pkey PRIMARY KEY (customer_id);


--
-- Name: distributor_stock distributor_stock_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_stock
    ADD CONSTRAINT distributor_stock_pkey PRIMARY KEY (customer_id, sku);


--
-- Name: distributor_users distributor_users_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_users
    ADD CONSTRAINT distributor_users_pkey PRIMARY KEY (user_id);


--
-- Name: forecast_snapshots forecast_snapshots_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.forecast_snapshots
    ADD CONSTRAINT forecast_snapshots_pkey PRIMARY KEY (id);


--
-- Name: loading_slips loading_slips_order_id_truck_seq_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_order_id_truck_seq_key UNIQUE (order_id, truck_seq);


--
-- Name: loading_slips loading_slips_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_pkey PRIMARY KEY (id);


--
-- Name: loading_slips loading_slips_slip_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_slip_no_key UNIQUE (slip_no);


--
-- Name: loading_slips loading_slips_token_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_token_key UNIQUE (token);


--
-- Name: order_events order_events_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_events
    ADD CONSTRAINT order_events_pkey PRIMARY KEY (id);


--
-- Name: order_lines order_lines_order_id_line_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_lines
    ADD CONSTRAINT order_lines_order_id_line_no_key UNIQUE (order_id, line_no);


--
-- Name: order_lines order_lines_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_lines
    ADD CONSTRAINT order_lines_pkey PRIMARY KEY (id);


--
-- Name: order_load_days order_load_days_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_load_days
    ADD CONSTRAINT order_load_days_pkey PRIMARY KEY (order_id, sku, load_index);


--
-- Name: order_load_sites order_load_sites_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_load_sites
    ADD CONSTRAINT order_load_sites_pkey PRIMARY KEY (order_id, sku, load_index);


--
-- Name: order_trucks order_trucks_order_id_truck_id_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_trucks
    ADD CONSTRAINT order_trucks_order_id_truck_id_key UNIQUE (order_id, truck_id);


--
-- Name: order_trucks order_trucks_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_trucks
    ADD CONSTRAINT order_trucks_pkey PRIMARY KEY (order_id, sku, load_index);


--
-- Name: orders orders_order_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.orders
    ADD CONSTRAINT orders_order_no_key UNIQUE (order_no);


--
-- Name: orders orders_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.orders
    ADD CONSTRAINT orders_pkey PRIMARY KEY (id);


--
-- Name: payment_notice_files payment_notice_files_notice_id_position_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notice_files
    ADD CONSTRAINT payment_notice_files_notice_id_position_key UNIQUE (notice_id, "position");


--
-- Name: payment_notice_files payment_notice_files_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notice_files
    ADD CONSTRAINT payment_notice_files_pkey PRIMARY KEY (id);


--
-- Name: payment_notices payment_notices_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notices
    ADD CONSTRAINT payment_notices_pkey PRIMARY KEY (id);


--
-- Name: portal_preferences portal_preferences_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.portal_preferences
    ADD CONSTRAINT portal_preferences_pkey PRIMARY KEY (user_id);


--
-- Name: price_requests price_requests_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.price_requests
    ADD CONSTRAINT price_requests_pkey PRIMARY KEY (id);


--
-- Name: prospects prospects_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.prospects
    ADD CONSTRAINT prospects_pkey PRIMARY KEY (id);


--
-- Name: registration_files registration_files_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.registration_files
    ADD CONSTRAINT registration_files_pkey PRIMARY KEY (id);


--
-- Name: registrations registrations_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.registrations
    ADD CONSTRAINT registrations_pkey PRIMARY KEY (id);


--
-- Name: registrations registrations_token_hash_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.registrations
    ADD CONSTRAINT registrations_token_hash_key UNIQUE (token_hash);


--
-- Name: retailer_accounts retailer_accounts_account_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_accounts
    ADD CONSTRAINT retailer_accounts_account_no_key UNIQUE (account_no);


--
-- Name: retailer_accounts retailer_accounts_customer_id_retailer_id_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_accounts
    ADD CONSTRAINT retailer_accounts_customer_id_retailer_id_key UNIQUE (customer_id, retailer_id);


--
-- Name: retailer_accounts retailer_accounts_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_accounts
    ADD CONSTRAINT retailer_accounts_pkey PRIMARY KEY (id);


--
-- Name: retailer_allocations retailer_allocations_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_allocations
    ADD CONSTRAINT retailer_allocations_pkey PRIMARY KEY (seq);


--
-- Name: retailer_billing_requests retailer_billing_requests_document_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_document_no_key UNIQUE (document_no);


--
-- Name: retailer_billing_requests retailer_billing_requests_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_pkey PRIMARY KEY (id);


--
-- Name: retailer_billing_requests retailer_billing_requests_verify_token_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_verify_token_key UNIQUE (verify_token);


--
-- Name: retailer_billing_settings retailer_billing_settings_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_settings
    ADD CONSTRAINT retailer_billing_settings_pkey PRIMARY KEY (customer_id);


--
-- Name: retailer_invoices retailer_invoices_invoice_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_invoice_no_key UNIQUE (invoice_no);


--
-- Name: retailer_invoices retailer_invoices_order_id_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_order_id_key UNIQUE (order_id);


--
-- Name: retailer_invoices retailer_invoices_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_pkey PRIMARY KEY (id);


--
-- Name: retailer_invoices retailer_invoices_verify_token_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_verify_token_key UNIQUE (verify_token);


--
-- Name: retailer_order_lines retailer_order_lines_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_order_lines
    ADD CONSTRAINT retailer_order_lines_pkey PRIMARY KEY (order_id, line_no);


--
-- Name: retailer_orders retailer_orders_order_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_orders
    ADD CONSTRAINT retailer_orders_order_no_key UNIQUE (order_no);


--
-- Name: retailer_orders retailer_orders_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_orders
    ADD CONSTRAINT retailer_orders_pkey PRIMARY KEY (id);


--
-- Name: retailer_payment_files retailer_payment_files_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payment_files
    ADD CONSTRAINT retailer_payment_files_pkey PRIMARY KEY (id);


--
-- Name: retailer_payments retailer_payments_customer_id_request_key_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_customer_id_request_key_key UNIQUE (customer_id, request_key);


--
-- Name: retailer_payments retailer_payments_payment_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_payment_no_key UNIQUE (payment_no);


--
-- Name: retailer_payments retailer_payments_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_pkey PRIMARY KEY (id);


--
-- Name: retailer_payments retailer_payments_receipt_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_receipt_no_key UNIQUE (receipt_no);


--
-- Name: retailer_payments retailer_payments_verify_token_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_verify_token_key UNIQUE (verify_token);


--
-- Name: staff_preferences staff_preferences_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.staff_preferences
    ADD CONSTRAINT staff_preferences_pkey PRIMARY KEY (user_id);


--
-- Name: stand_ins stand_ins_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stand_ins
    ADD CONSTRAINT stand_ins_pkey PRIMARY KEY (id);


--
-- Name: stock_moves stock_moves_id_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stock_moves
    ADD CONSTRAINT stock_moves_id_key UNIQUE (id);


--
-- Name: stock_moves stock_moves_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stock_moves
    ADD CONSTRAINT stock_moves_pkey PRIMARY KEY (seq);


--
-- Name: targets targets_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.targets
    ADD CONSTRAINT targets_pkey PRIMARY KEY (officer_id, month);


--
-- Name: trucks trucks_customer_id_reg_no_key; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.trucks
    ADD CONSTRAINT trucks_customer_id_reg_no_key UNIQUE (customer_id, reg_no);


--
-- Name: trucks trucks_pkey; Type: CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.trucks
    ADD CONSTRAINT trucks_pkey PRIMARY KEY (id);


--
-- Name: watch_state watch_state_pkey; Type: CONSTRAINT; Schema: staff; Owner: -
--

ALTER TABLE ONLY staff.watch_state
    ADD CONSTRAINT watch_state_pkey PRIMARY KEY (key);


--
-- Name: discharges discharges_discharge_no_key; Type: CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.discharges
    ADD CONSTRAINT discharges_discharge_no_key UNIQUE (discharge_no);


--
-- Name: discharges discharges_pkey; Type: CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.discharges
    ADD CONSTRAINT discharges_pkey PRIMARY KEY (id);


--
-- Name: loads loads_pkey; Type: CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.loads
    ADD CONSTRAINT loads_pkey PRIMARY KEY (ticket_id);


--
-- Name: alerts alerts_pkey; Type: CONSTRAINT; Schema: wallets; Owner: -
--

ALTER TABLE ONLY wallets.alerts
    ADD CONSTRAINT alerts_pkey PRIMARY KEY (customer_id, alert_date);


--
-- Name: gate_passes gate_passes_delivery_appointment_id_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gate_passes
    ADD CONSTRAINT gate_passes_delivery_appointment_id_key UNIQUE (delivery_appointment_id);


--
-- Name: gate_passes gate_passes_pass_no_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gate_passes
    ADD CONSTRAINT gate_passes_pass_no_key UNIQUE (pass_no);


--
-- Name: gate_passes gate_passes_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gate_passes
    ADD CONSTRAINT gate_passes_pkey PRIMARY KEY (id);


--
-- Name: gateways gateways_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gateways
    ADD CONSTRAINT gateways_pkey PRIMARY KEY (client_id, source);


--
-- Name: scale_submissions scale_submissions_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_submissions
    ADD CONSTRAINT scale_submissions_pkey PRIMARY KEY (id);


--
-- Name: scale_tickets scale_tickets_internal_no_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_tickets
    ADD CONSTRAINT scale_tickets_internal_no_key UNIQUE (internal_no);


--
-- Name: scale_tickets scale_tickets_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_tickets
    ADD CONSTRAINT scale_tickets_pkey PRIMARY KEY (scale_id, source_ticket_no);


--
-- Name: scales scales_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scales
    ADD CONSTRAINT scales_pkey PRIMARY KEY (scale_id);


--
-- Name: ticket_logs ticket_logs_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.ticket_logs
    ADD CONSTRAINT ticket_logs_pkey PRIMARY KEY (id);


--
-- Name: ticket_photos ticket_photos_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.ticket_photos
    ADD CONSTRAINT ticket_photos_pkey PRIMARY KEY (ticket_id);


--
-- Name: tickets tickets_client_ref_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_client_ref_key UNIQUE (client_ref);


--
-- Name: tickets tickets_pkey; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_pkey PRIMARY KEY (id);


--
-- Name: tickets tickets_second_client_ref_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_second_client_ref_key UNIQUE (second_client_ref);


--
-- Name: tickets tickets_second_ticket_no_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_second_ticket_no_key UNIQUE (second_ticket_no);


--
-- Name: tickets tickets_ticket_no_key; Type: CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_ticket_no_key UNIQUE (ticket_no);


--
-- Name: ix_policies_action; Type: INDEX; Schema: approvals; Owner: -
--

CREATE INDEX ix_policies_action ON approvals.policies USING btree (action_type, min_amount);


--
-- Name: ix_requests_status; Type: INDEX; Schema: approvals; Owner: -
--

CREATE INDEX ix_requests_status ON approvals.requests USING btree (status, requested_at);


--
-- Name: ix_requests_subject; Type: INDEX; Schema: approvals; Owner: -
--

CREATE INDEX ix_requests_subject ON approvals.requests USING btree (subject_type, subject_id);


--
-- Name: ix_lines_import; Type: INDEX; Schema: banking; Owner: -
--

CREATE INDEX ix_lines_import ON banking.statement_lines USING btree (import_id);


--
-- Name: ix_lines_status; Type: INDEX; Schema: banking; Owner: -
--

CREATE INDEX ix_lines_status ON banking.statement_lines USING btree (status, line_date);


--
-- Name: ix_payment_matches; Type: INDEX; Schema: banking; Owner: -
--

CREATE INDEX ix_payment_matches ON banking.payment_matches USING btree (kind, payment_id);


--
-- Name: ux_payment_matched; Type: INDEX; Schema: banking; Owner: -
--

CREATE UNIQUE INDEX ux_payment_matched ON banking.payment_matches USING btree (kind, payment_id) WHERE matched;


--
-- Name: ix_invoices_customer; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_invoices_customer ON billing.invoices USING btree (customer_id, status);


--
-- Name: ix_invoices_date; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_invoices_date ON billing.invoices USING btree (invoice_date);


--
-- Name: ix_invoices_status_due; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_invoices_status_due ON billing.invoices USING btree (status, due_date);


--
-- Name: ix_items_customer; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_items_customer ON billing.billable_items USING btree (customer_id, status);


--
-- Name: ix_items_order; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_items_order ON billing.billable_items USING btree (order_ref) WHERE (order_ref IS NOT NULL);


--
-- Name: ix_items_status_date; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_items_status_date ON billing.billable_items USING btree (status, delivery_date);


--
-- Name: ix_lines_invoice; Type: INDEX; Schema: billing; Owner: -
--

CREATE INDEX ix_lines_invoice ON billing.invoice_lines USING btree (invoice_id);


--
-- Name: ux_lines_active_item; Type: INDEX; Schema: billing; Owner: -
--

CREATE UNIQUE INDEX ux_lines_active_item ON billing.invoice_lines USING btree (active_item_id) WHERE (active_item_id IS NOT NULL);


--
-- Name: ix_chat_attachments_unattached; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_attachments_unattached ON chat.attachments USING btree (created_at) WHERE (conversation_id IS NULL);


--
-- Name: ix_chat_conversations_recent; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_conversations_recent ON chat.conversations USING btree (last_message_at DESC NULLS LAST);


--
-- Name: ix_chat_conversations_topic; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_conversations_topic ON chat.conversations USING btree (topic_type, topic_id);


--
-- Name: ix_chat_messages_conversation; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_messages_conversation ON chat.messages USING btree (conversation_id, id DESC);


--
-- Name: ix_chat_parties_party; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_parties_party ON chat.parties USING btree (party_type, party_key);


--
-- Name: ix_chat_reads_user; Type: INDEX; Schema: chat; Owner: -
--

CREATE INDEX ix_chat_reads_user ON chat.reads USING btree (user_id);


--
-- Name: ux_chat_messages_client; Type: INDEX; Schema: chat; Owner: -
--

CREATE UNIQUE INDEX ux_chat_messages_client ON chat.messages USING btree (conversation_id, sender_id, client_id) WHERE (client_id IS NOT NULL);


--
-- Name: ix_notes_customer; Type: INDEX; Schema: collections; Owner: -
--

CREATE INDEX ix_notes_customer ON collections.notes USING btree (customer_id, created_at);


--
-- Name: ix_compliance_events_request; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_compliance_events_request ON compliance.events USING btree (request_id, at);


--
-- Name: ix_compliance_evidence_request; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_compliance_evidence_request ON compliance.evidence USING btree (request_id, uploaded_at);


--
-- Name: ix_compliance_requests_approver; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_compliance_requests_approver ON compliance.requests USING btree (approver_id, status);


--
-- Name: ix_compliance_requests_done; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_compliance_requests_done ON compliance.requests USING btree (pillar, completed_at) WHERE (status = 'COMPLETED'::text);


--
-- Name: ix_compliance_requests_open; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_compliance_requests_open ON compliance.requests USING btree (status, due_on);


--
-- Name: ix_licence_files; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_licence_files ON compliance.licence_files USING btree (licence_id, uploaded_at);


--
-- Name: ix_licence_terms; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_licence_terms ON compliance.licence_terms USING btree (licence_id, renewed_at);


--
-- Name: ix_licences_department; Type: INDEX; Schema: compliance; Owner: -
--

CREATE INDEX ix_licences_department ON compliance.licences USING btree (department);


--
-- Name: ux_compliance_pillars_label; Type: INDEX; Schema: compliance; Owner: -
--

CREATE UNIQUE INDEX ux_compliance_pillars_label ON compliance.pillars USING btree (lower(label));


--
-- Name: ix_cogs_lines_date; Type: INDEX; Schema: costing; Owner: -
--

CREATE INDEX ix_cogs_lines_date ON costing.cogs_lines USING btree (on_date);


--
-- Name: ix_cogs_lines_invoice; Type: INDEX; Schema: costing; Owner: -
--

CREATE INDEX ix_cogs_lines_invoice ON costing.cogs_lines USING btree (invoice_id);


--
-- Name: ix_cogs_lines_sku; Type: INDEX; Schema: costing; Owner: -
--

CREATE INDEX ix_cogs_lines_sku ON costing.cogs_lines USING btree (sku) WHERE (NOT reversed);


--
-- Name: ix_inputs_period; Type: INDEX; Schema: costing; Owner: -
--

CREATE INDEX ix_inputs_period ON costing.production_inputs USING btree (period, sku);


--
-- Name: ix_checks_customer; Type: INDEX; Schema: creditcontrol; Owner: -
--

CREATE INDEX ix_checks_customer ON creditcontrol.checks USING btree (customer_id, created_at);


--
-- Name: ix_hold_releases_hold; Type: INDEX; Schema: creditcontrol; Owner: -
--

CREATE INDEX ix_hold_releases_hold ON creditcontrol.hold_releases USING btree (hold_id);


--
-- Name: ix_holds_active; Type: INDEX; Schema: creditcontrol; Owner: -
--

CREATE INDEX ix_holds_active ON creditcontrol.holds USING btree (customer_id) WHERE active;


--
-- Name: ix_reservations_active; Type: INDEX; Schema: creditcontrol; Owner: -
--

CREATE INDEX ix_reservations_active ON creditcontrol.reservations USING btree (customer_id, status, expires_at);


--
-- Name: reservations_customer_ended; Type: INDEX; Schema: creditcontrol; Owner: -
--

CREATE INDEX reservations_customer_ended ON creditcontrol.reservations USING btree (customer_id, released_at DESC) WHERE (released_at IS NOT NULL);


--
-- Name: ix_contacts_customer; Type: INDEX; Schema: customers; Owner: -
--

CREATE INDEX ix_contacts_customer ON customers.contacts USING btree (customer_id);


--
-- Name: ix_customers_name; Type: INDEX; Schema: customers; Owner: -
--

CREATE INDEX ix_customers_name ON customers.customers USING btree (lower(name));


--
-- Name: ix_customers_pending; Type: INDEX; Schema: customers; Owner: -
--

CREATE INDEX ix_customers_pending ON customers.customers USING btree (status) WHERE (status = 'PENDING'::text);


--
-- Name: ix_customers_type; Type: INDEX; Schema: customers; Owner: -
--

CREATE INDEX ix_customers_type ON customers.customers USING btree (account_type, status);


--
-- Name: ux_customers_tin; Type: INDEX; Schema: customers; Owner: -
--

CREATE UNIQUE INDEX ux_customers_tin ON customers.customers USING btree (upper(tin)) WHERE (tin IS NOT NULL);


--
-- Name: documents_layout_idx; Type: INDEX; Schema: documents; Owner: -
--

CREATE INDEX documents_layout_idx ON documents.documents USING btree (layout, doc_type);


--
-- Name: ix_documents_subject; Type: INDEX; Schema: documents; Owner: -
--

CREATE INDEX ix_documents_subject ON documents.documents USING btree (subject_id);


--
-- Name: ix_documents_token; Type: INDEX; Schema: documents; Owner: -
--

CREATE INDEX ix_documents_token ON documents.documents USING btree (verify_token);


--
-- Name: appointments_inbound_token_idx; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX appointments_inbound_token_idx ON fleet.appointments USING btree (inbound_token);


--
-- Name: appointments_outbound_token_idx; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX appointments_outbound_token_idx ON fleet.appointments USING btree (outbound_token);


--
-- Name: ix_appointments_bulk; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_appointments_bulk ON fleet.appointments USING btree (bulk_id) WHERE (bulk_id IS NOT NULL);


--
-- Name: ix_appointments_depart; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_appointments_depart ON fleet.appointments USING btree (depart_at);


--
-- Name: ix_appointments_discharge; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_appointments_discharge ON fleet.appointments USING btree (discharge_id) WHERE (discharge_id IS NOT NULL);


--
-- Name: ix_appointments_driver; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_appointments_driver ON fleet.appointments USING btree (driver_id, depart_at);


--
-- Name: ix_appointments_order; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_appointments_order ON fleet.appointments USING btree (order_id) WHERE (order_id IS NOT NULL);


--
-- Name: ix_breakdowns_trip; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_breakdowns_trip ON fleet.breakdowns USING btree (appointment_id) WHERE (appointment_id IS NOT NULL);


--
-- Name: ix_bulk_bookings_created; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_bulk_bookings_created ON fleet.bulk_bookings USING btree (created_at DESC);


--
-- Name: ix_bulk_bookings_discharge; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_bulk_bookings_discharge ON fleet.bulk_bookings USING btree (discharge_id) WHERE (discharge_id IS NOT NULL);


--
-- Name: ix_driver_events_driver; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_driver_events_driver ON fleet.driver_events USING btree (driver_id, happened_on DESC, created_at DESC);


--
-- Name: ix_fuel_vehicle; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_fuel_vehicle ON fleet.fuel_requests USING btree (vehicle_id, requested_at DESC);


--
-- Name: ix_fuel_waiting; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_fuel_waiting ON fleet.fuel_requests USING btree (requested_at) WHERE (status = 'PENDING'::text);


--
-- Name: ix_routes_places; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_routes_places ON fleet.routes USING btree (origin_id, destination_id) WHERE (status = 'ACTIVE'::text);


--
-- Name: ix_service_records_vehicle; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_service_records_vehicle ON fleet.service_records USING btree (vehicle_id, done_on DESC);


--
-- Name: ix_trip_events_trip; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_trip_events_trip ON fleet.trip_events USING btree (appointment_id, at);


--
-- Name: ix_trip_routes_trip; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_trip_routes_trip ON fleet.trip_routes USING btree (appointment_id, proposed_at DESC);


--
-- Name: ix_trip_routes_waiting; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_trip_routes_waiting ON fleet.trip_routes USING btree (proposed_at) WHERE (status = 'PROPOSED'::text);


--
-- Name: ix_truck_changes_appointment; Type: INDEX; Schema: fleet; Owner: -
--

CREATE INDEX ix_truck_changes_appointment ON fleet.truck_changes USING btree (appointment_id, changed_at);


--
-- Name: ux_appointment_trips_open; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_appointment_trips_open ON fleet.appointment_trips USING btree (appointment_id) WHERE (status = ANY (ARRAY['OUT'::text, 'LOADED'::text]));


--
-- Name: ux_appointments_one_trip; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_appointments_one_trip ON fleet.appointments USING btree (vehicle_id) WHERE (status = ANY (ARRAY['DEPARTED'::text, 'RETURNED'::text]));


--
-- Name: ux_appointments_relief; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_appointments_relief ON fleet.appointments USING btree (replaces_id) WHERE ((replaces_id IS NOT NULL) AND (status <> 'CANCELLED'::text));


--
-- Name: ux_breakdowns_open; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_breakdowns_open ON fleet.breakdowns USING btree (vehicle_id) WHERE (status = 'OPEN'::text);


--
-- Name: ux_drivers_licence; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_drivers_licence ON fleet.drivers USING btree (upper(licence_no));


--
-- Name: ux_drivers_staff_no; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_drivers_staff_no ON fleet.drivers USING btree (upper(staff_no)) WHERE (staff_no IS NOT NULL);


--
-- Name: ux_drivers_user; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_drivers_user ON fleet.drivers USING btree (user_id) WHERE (user_id IS NOT NULL);


--
-- Name: ux_fuel_open; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_fuel_open ON fleet.fuel_requests USING btree (vehicle_id) WHERE (status = ANY (ARRAY['PENDING'::text, 'APPROVED'::text]));


--
-- Name: ux_places_name; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_places_name ON fleet.places USING btree (lower(name)) WHERE active;


--
-- Name: ux_places_plant; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_places_plant ON fleet.places USING btree (kind) WHERE ((kind = 'PLANT'::text) AND active);


--
-- Name: ux_positions_point; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_positions_point ON fleet.positions USING btree (appointment_id, recorded_at);


--
-- Name: ux_routes_name; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_routes_name ON fleet.routes USING btree (lower(name)) WHERE (status = 'ACTIVE'::text);


--
-- Name: ux_trip_routes_live; Type: INDEX; Schema: fleet; Owner: -
--

CREATE UNIQUE INDEX ux_trip_routes_live ON fleet.trip_routes USING btree (appointment_id) WHERE (status = ANY (ARRAY['PROPOSED'::text, 'APPROVED'::text]));


--
-- Name: approval_steps_lookup_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX approval_steps_lookup_index ON hr.approval_steps USING btree (approvable_type, approvable_id, action, status);


--
-- Name: attendance_breaks_attendance_record_id_resumed_at_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX attendance_breaks_attendance_record_id_resumed_at_index ON hr.attendance_breaks USING btree (attendance_record_id, resumed_at);


--
-- Name: attendance_face_verifications_action_created_at_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX attendance_face_verifications_action_created_at_index ON hr.attendance_face_verifications USING btree (action, created_at);


--
-- Name: attendance_face_verifications_attendance_record_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX attendance_face_verifications_attendance_record_id_index ON hr.attendance_face_verifications USING btree (attendance_record_id);


--
-- Name: attendance_face_verifications_user_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX attendance_face_verifications_user_id_index ON hr.attendance_face_verifications USING btree (user_id);


--
-- Name: employee_resources_status_created_by_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX employee_resources_status_created_by_index ON hr.employee_resources USING btree (status, created_by);


--
-- Name: hr_types_category_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX hr_types_category_index ON hr.hr_types USING btree (category);


--
-- Name: hr_types_category_status_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX hr_types_category_status_index ON hr.hr_types USING btree (category, status);


--
-- Name: jobs_queue_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX jobs_queue_index ON hr.jobs USING btree (queue);


--
-- Name: keycloak_sessions_sid_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX keycloak_sessions_sid_index ON hr.keycloak_sessions USING btree (sid);


--
-- Name: meal_menu_schedules_lookup; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX meal_menu_schedules_lookup ON hr.meal_menu_schedules USING btree (created_by, schedule_scope, schedule_date);


--
-- Name: meal_menus_created_by_is_active_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX meal_menus_created_by_is_active_index ON hr.meal_menus USING btree (created_by, is_active);


--
-- Name: meal_selections_created_by_service_date_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX meal_selections_created_by_service_date_index ON hr.meal_selections USING btree (created_by, service_date);


--
-- Name: media_model_type_model_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX media_model_type_model_id_index ON hr.media USING btree (model_type, model_id);


--
-- Name: media_order_column_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX media_order_column_index ON hr.media USING btree (order_column);


--
-- Name: model_has_permissions_model_id_model_type_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX model_has_permissions_model_id_model_type_index ON hr.model_has_permissions USING btree (model_id, model_type);


--
-- Name: model_has_roles_model_id_model_type_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX model_has_roles_model_id_model_type_index ON hr.model_has_roles USING btree (model_id, model_type);


--
-- Name: payment_settings_user_id_key_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX payment_settings_user_id_key_index ON hr.payment_settings USING btree (user_id, key);


--
-- Name: sessions_last_activity_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX sessions_last_activity_index ON hr.sessions USING btree (last_activity);


--
-- Name: sessions_user_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX sessions_user_id_index ON hr.sessions USING btree (user_id);


--
-- Name: visitor_logs_created_by_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX visitor_logs_created_by_index ON hr.visitor_logs USING btree (created_by);


--
-- Name: visitor_logs_host_user_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX visitor_logs_host_user_id_index ON hr.visitor_logs USING btree (host_user_id);


--
-- Name: visitor_logs_logged_by_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX visitor_logs_logged_by_index ON hr.visitor_logs USING btree (logged_by);


--
-- Name: visitor_logs_status_check_in_at_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX visitor_logs_status_check_in_at_index ON hr.visitor_logs USING btree (status, check_in_at);


--
-- Name: web_authn_credentials_user_id_index; Type: INDEX; Schema: hr; Owner: -
--

CREATE INDEX web_authn_credentials_user_id_index ON hr.web_authn_credentials USING btree (user_id);


--
-- Name: ix_hse_actions_escalation; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_actions_escalation ON hse.actions USING btree (due_on) WHERE ((status = 'OPEN'::text) AND (priority = 'HIGH'::text));


--
-- Name: ix_hse_actions_open; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_actions_open ON hse.actions USING btree (status, due_on);


--
-- Name: ix_hse_actions_source; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_actions_source ON hse.actions USING btree (source_id);


--
-- Name: ix_hse_document_reviews; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_document_reviews ON hse.document_reviews USING btree (document_id, reviewed_on DESC);


--
-- Name: ix_hse_env_readings; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_env_readings ON hse.env_readings USING btree (parameter, measured_at DESC);


--
-- Name: ix_hse_files_subject; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_files_subject ON hse.files USING btree (subject_id, uploaded_at);


--
-- Name: ix_hse_incidents_kind; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_incidents_kind ON hse.incidents USING btree (kind, occurred_at DESC);


--
-- Name: ix_hse_incidents_open; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_incidents_open ON hse.incidents USING btree (status, occurred_at DESC);


--
-- Name: ix_hse_incidents_stopped; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_incidents_stopped ON hse.incidents USING btree (work_stopped_at) WHERE ((work_stopped_at IS NOT NULL) AND (work_resumed_at IS NULL));


--
-- Name: ix_hse_inspections_on; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_inspections_on ON hse.inspections USING btree (inspected_on DESC);


--
-- Name: ix_hse_permits_status; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_permits_status ON hse.permits USING btree (status, valid_from DESC);


--
-- Name: ix_hse_risks_active; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_risks_active ON hse.risks USING btree (status, residual_score DESC);


--
-- Name: ix_hse_trainings_on; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_hse_trainings_on ON hse.trainings USING btree (held_on DESC);


--
-- Name: ix_incident_comments; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_incident_comments ON hse.incident_comments USING btree (incident_id, created_at);


--
-- Name: ix_spills_occurred; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_spills_occurred ON hse.spills USING btree (occurred_at DESC);


--
-- Name: ix_training_attendees_training; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_training_attendees_training ON hse.training_attendees USING btree (training_id);


--
-- Name: ix_waste_loads_date; Type: INDEX; Schema: hse; Owner: -
--

CREATE INDEX ix_waste_loads_date ON hse.waste_loads USING btree (on_date DESC);


--
-- Name: ux_hse_documents_name; Type: INDEX; Schema: hse; Owner: -
--

CREATE UNIQUE INDEX ux_hse_documents_name ON hse.documents USING btree (lower(name));


--
-- Name: ux_hse_standards_reference; Type: INDEX; Schema: hse; Owner: -
--

CREATE UNIQUE INDEX ux_hse_standards_reference ON hse.standards USING btree (lower(reference)) WHERE (removed_at IS NULL);


--
-- Name: ix_disposals_requested; Type: INDEX; Schema: inventory; Owner: -
--

CREATE INDEX ix_disposals_requested ON inventory.disposals USING btree (requested_at DESC);


--
-- Name: ix_loading_photos_slip; Type: INDEX; Schema: inventory; Owner: -
--

CREATE INDEX ix_loading_photos_slip ON inventory.loading_photos USING btree (slip_id, taken_at DESC);


--
-- Name: ix_movements_item; Type: INDEX; Schema: inventory; Owner: -
--

CREATE INDEX ix_movements_item ON inventory.movements USING btree (item_id, location, id DESC);


--
-- Name: ix_movements_occurred; Type: INDEX; Schema: inventory; Owner: -
--

CREATE INDEX ix_movements_occurred ON inventory.movements USING btree (occurred_at DESC);


--
-- Name: ux_disposals_appointment; Type: INDEX; Schema: inventory; Owner: -
--

CREATE UNIQUE INDEX ux_disposals_appointment ON inventory.disposals USING btree (appointment_id) WHERE (appointment_id IS NOT NULL);


--
-- Name: ix_entries_date; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_entries_date ON ledger.journal_entries USING btree (entry_date);


--
-- Name: ix_entries_source; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_entries_source ON ledger.journal_entries USING btree (source_type, source_id);


--
-- Name: ix_entries_source_id; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_entries_source_id ON ledger.journal_entries USING btree (source_id);


--
-- Name: ix_lines_account_date; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_lines_account_date ON ledger.journal_lines USING btree (account_code, entry_date);


--
-- Name: ix_lines_customer; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_lines_customer ON ledger.journal_lines USING btree (customer_id, account_code) WHERE (customer_id IS NOT NULL);


--
-- Name: ix_lines_date; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_lines_date ON ledger.journal_lines USING btree (entry_date);


--
-- Name: ix_lines_supplier; Type: INDEX; Schema: ledger; Owner: -
--

CREATE INDEX ix_lines_supplier ON ledger.journal_lines USING btree (supplier_id, account_code) WHERE (supplier_id IS NOT NULL);


--
-- Name: ix_outbox_due; Type: INDEX; Schema: notifications; Owner: -
--

CREATE INDEX ix_outbox_due ON notifications.outbox USING btree (status, next_attempt_at);


--
-- Name: ix_advance_applications_bill; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_advance_applications_bill ON payables.advance_applications USING btree (bill_id);


--
-- Name: ix_advances_supplier; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_advances_supplier ON payables.advances USING btree (supplier_id, status);


--
-- Name: ix_bill_files; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_bill_files ON payables.bill_files USING btree (bill_id, uploaded_at);


--
-- Name: ix_bill_lines_grn; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_bill_lines_grn ON payables.bill_lines USING btree (grn_no) WHERE (grn_no IS NOT NULL);


--
-- Name: ix_bills_status_due; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_bills_status_due ON payables.bills USING btree (status, due_date);


--
-- Name: ix_debit_notes_bill; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_debit_notes_bill ON payables.debit_notes USING btree (bill_id);


--
-- Name: ix_grn_returns_grn; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_grn_returns_grn ON payables.grn_returns USING btree (grn_id);


--
-- Name: ix_landed_bill; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_landed_bill ON payables.landed_cost_allocations USING btree (bill_id);


--
-- Name: ix_landed_grn; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_landed_grn ON payables.landed_cost_allocations USING btree (grn_no);


--
-- Name: ix_ppv_closes_period; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_ppv_closes_period ON payables.ppv_closes USING btree (period);


--
-- Name: ix_run_items_run; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_run_items_run ON payables.payment_run_items USING btree (run_id);


--
-- Name: ix_supplier_files; Type: INDEX; Schema: payables; Owner: -
--

CREATE INDEX ix_supplier_files ON payables.supplier_files USING btree (supplier_id, kind, uploaded_at DESC);


--
-- Name: ux_bills_supplier_invoice; Type: INDEX; Schema: payables; Owner: -
--

CREATE UNIQUE INDEX ux_bills_supplier_invoice ON payables.bills USING btree (supplier_id, supplier_invoice_no) WHERE (status <> ALL (ARRAY['REJECTED'::text, 'VOID'::text]));


--
-- Name: ux_debit_notes_ref; Type: INDEX; Schema: payables; Owner: -
--

CREATE UNIQUE INDEX ux_debit_notes_ref ON payables.debit_notes USING btree (supplier_id, supplier_credit_ref) WHERE (status <> ALL (ARRAY['REJECTED'::text, 'CANCELLED'::text]));


--
-- Name: ux_goods_received_ticket; Type: INDEX; Schema: payables; Owner: -
--

CREATE UNIQUE INDEX ux_goods_received_ticket ON payables.goods_received USING btree (ticket_no) WHERE (ticket_no IS NOT NULL);


--
-- Name: ix_audit_action; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_audit_action ON platform.audit_log USING btree (action, at);


--
-- Name: ix_audit_at; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_audit_at ON platform.audit_log USING btree (at);


--
-- Name: ix_audit_entity; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_audit_entity ON platform.audit_log USING btree (entity_type, entity_id);


--
-- Name: ix_executive_cases_due; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_executive_cases_due ON platform.executive_cases USING btree (due_date);


--
-- Name: ix_request_log_actor; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_request_log_actor ON platform.request_log USING btree (actor_id, at DESC);


--
-- Name: ix_request_log_at; Type: INDEX; Schema: platform; Owner: -
--

CREATE INDEX ix_request_log_at ON platform.request_log USING btree (at DESC);


--
-- Name: ix_price_items_lookup; Type: INDEX; Schema: pricing; Owner: -
--

CREATE INDEX ix_price_items_lookup ON pricing.price_list_items USING btree (sku, uom, valid_from);


--
-- Name: ix_wht_exemptions_valid; Type: INDEX; Schema: pricing; Owner: -
--

CREATE INDEX ix_wht_exemptions_valid ON pricing.wht_exemptions USING btree (valid_from, valid_to) WHERE (revoked_at IS NULL);


--
-- Name: ix_procurement_files_subject; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_files_subject ON procurement.files USING btree (subject_id, uploaded_at);


--
-- Name: ix_procurement_invoices_status; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_invoices_status ON procurement.invoices USING btree (status, created_at);


--
-- Name: ix_procurement_orders_requisition; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_orders_requisition ON procurement.orders USING btree (requisition_id);


--
-- Name: ix_procurement_orders_status; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_orders_status ON procurement.orders USING btree (status, deliver_by);


--
-- Name: ix_procurement_orders_supplier; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_orders_supplier ON procurement.orders USING btree (supplier_id, status);


--
-- Name: ix_procurement_receipt_lines_order_line; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_receipt_lines_order_line ON procurement.receipt_lines USING btree (order_line_id);


--
-- Name: ix_procurement_receipts_order; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_receipts_order ON procurement.receipts USING btree (order_id, received_on);


--
-- Name: ix_procurement_requisitions_requester; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_requisitions_requester ON procurement.requisitions USING btree (requester_id, created_at DESC);


--
-- Name: ix_procurement_requisitions_status; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_procurement_requisitions_status ON procurement.requisitions USING btree (status, created_at DESC);


--
-- Name: ix_supplier_arrival_day; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_supplier_arrival_day ON procurement.delivery_appointments USING btree (arrival_from, status);


--
-- Name: ix_supplier_arrival_vehicle; Type: INDEX; Schema: procurement; Owner: -
--

CREATE INDEX ix_supplier_arrival_vehicle ON procurement.delivery_appointments USING btree (vehicle_key, status);


--
-- Name: ux_procurement_active_delivery_appointment; Type: INDEX; Schema: procurement; Owner: -
--

CREATE UNIQUE INDEX ux_procurement_active_delivery_appointment ON procurement.receipts USING btree (delivery_appointment_id) WHERE ((delivery_appointment_id IS NOT NULL) AND (voided_at IS NULL));


--
-- Name: ux_procurement_invoices_supplier_no; Type: INDEX; Schema: procurement; Owner: -
--

CREATE UNIQUE INDEX ux_procurement_invoices_supplier_no ON procurement.invoices USING btree (supplier_id, lower(invoice_no)) WHERE ((status <> 'REJECTED'::text) AND (superseded_at IS NULL));


--
-- Name: ux_procurement_quote_requests_open; Type: INDEX; Schema: procurement; Owner: -
--

CREATE UNIQUE INDEX ux_procurement_quote_requests_open ON procurement.quote_requests USING btree (requisition_id) WHERE (status = 'OPEN'::text);


--
-- Name: ix_order_demands_sales; Type: INDEX; Schema: production; Owner: -
--

CREATE INDEX ix_order_demands_sales ON production.order_demands USING btree (sales_order_id);


--
-- Name: ix_production_orders_status; Type: INDEX; Schema: production; Owner: -
--

CREATE INDEX ix_production_orders_status ON production.orders USING btree (status, planned_for);


--
-- Name: ix_production_tx_order; Type: INDEX; Schema: production; Owner: -
--

CREATE INDEX ix_production_tx_order ON production.transactions USING btree (order_id, recorded_at);


--
-- Name: ux_boqs_active; Type: INDEX; Schema: production; Owner: -
--

CREATE UNIQUE INDEX ux_boqs_active ON production.boqs USING btree (product_sku) WHERE (status = 'ACTIVE'::text);


--
-- Name: event_publication_by_completion_date_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX event_publication_by_completion_date_idx ON public.event_publication USING btree (completion_date);


--
-- Name: event_publication_serialized_event_hash_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX event_publication_serialized_event_hash_idx ON public.event_publication USING hash (serialized_event);


--
-- Name: flyway_schema_history_s_idx; Type: INDEX; Schema: public; Owner: -
--

CREATE INDEX flyway_schema_history_s_idx ON public.flyway_schema_history USING btree (success);


--
-- Name: ix_quality_bags_at; Type: INDEX; Schema: quality; Owner: -
--

CREATE INDEX ix_quality_bags_at ON quality.bag_checks USING btree (checked_at DESC);


--
-- Name: ix_quality_releases_silo; Type: INDEX; Schema: quality; Owner: -
--

CREATE INDEX ix_quality_releases_silo ON quality.releases USING btree (lower(silo), decided_at DESC);


--
-- Name: ix_quality_results_tested; Type: INDEX; Schema: quality; Owner: -
--

CREATE INDEX ix_quality_results_tested ON quality.results USING btree (tested_at DESC);


--
-- Name: ix_quality_samples_open; Type: INDEX; Schema: quality; Owner: -
--

CREATE INDEX ix_quality_samples_open ON quality.samples USING btree (status, sampled_at DESC);


--
-- Name: ix_quality_samples_stage; Type: INDEX; Schema: quality; Owner: -
--

CREATE INDEX ix_quality_samples_stage ON quality.samples USING btree (stage, sampled_at DESC);


--
-- Name: ux_quality_feedback_open; Type: INDEX; Schema: quality; Owner: -
--

CREATE UNIQUE INDEX ux_quality_feedback_open ON quality.feedback USING btree (result_id) WHERE (status = 'OPEN'::text);


--
-- Name: ux_quality_samples_ticket; Type: INDEX; Schema: quality; Owner: -
--

CREATE UNIQUE INDEX ux_quality_samples_ticket ON quality.samples USING btree (ticket_id) WHERE ((ticket_id IS NOT NULL) AND (status <> 'CANCELLED'::text) AND (stage = 'RAW_MATERIAL'::text));


--
-- Name: ix_alloc_batch; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_batch ON receivables.allocations USING btree (batch_id) WHERE (batch_id IS NOT NULL);


--
-- Name: ix_alloc_batches_created; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_batches_created ON receivables.allocation_batches USING btree (created_at DESC);


--
-- Name: ix_alloc_batches_customer; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_batches_customer ON receivables.allocation_batches USING btree (customer_id, created_at DESC);


--
-- Name: ix_alloc_invoice; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_invoice ON receivables.allocations USING btree (invoice_id);


--
-- Name: ix_alloc_receipt; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_receipt ON receivables.allocations USING btree (receipt_id);


--
-- Name: ix_alloc_source; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_alloc_source ON receivables.allocations USING btree (source_receipt_id) WHERE (source_receipt_id IS NOT NULL);


--
-- Name: ix_cn_invoice; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_cn_invoice ON receivables.credit_notes USING btree (invoice_id);


--
-- Name: ix_cn_status; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_cn_status ON receivables.credit_notes USING btree (status);


--
-- Name: ix_credit_notes_awaiting_store; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_credit_notes_awaiting_store ON receivables.credit_notes USING btree (decided_at) WHERE (return_status = 'AWAITING_STORE'::text);


--
-- Name: ix_rebate_agreements_customer; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_rebate_agreements_customer ON receivables.rebate_agreements USING btree (customer_id);


--
-- Name: ix_rebates_status; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_rebates_status ON receivables.rebates USING btree (status, period_end DESC);


--
-- Name: ix_receipts_customer; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_receipts_customer ON receivables.receipts USING btree (customer_id, received_at);


--
-- Name: ix_receipts_date; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_receipts_date ON receivables.receipts USING btree (received_at);


--
-- Name: ix_receipts_normalized_reference; Type: INDEX; Schema: receivables; Owner: -
--

CREATE INDEX ix_receipts_normalized_reference ON receivables.receipts USING btree (method, upper(TRIM(BOTH FROM reference))) WHERE ((reference IS NOT NULL) AND (status = 'POSTED'::text));


--
-- Name: ux_receipts_reference; Type: INDEX; Schema: receivables; Owner: -
--

CREATE UNIQUE INDEX ux_receipts_reference ON receivables.receipts USING btree (method, reference) WHERE ((reference IS NOT NULL) AND (status = 'POSTED'::text));


--
-- Name: distributor_expenses_customer_id_expense_date_idx; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX distributor_expenses_customer_id_expense_date_idx ON sales.distributor_expenses USING btree (customer_id, expense_date DESC);


--
-- Name: idx_payment_notice_reference; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX idx_payment_notice_reference ON sales.payment_notices USING btree (reference_key);


--
-- Name: ix_activities_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_activities_customer ON sales.activities USING btree (customer_id, created_at DESC);


--
-- Name: ix_activity_attachments_activity; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_activity_attachments_activity ON sales.activity_attachments USING btree (activity_id);


--
-- Name: ix_assignments_officer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_assignments_officer ON sales.assignments USING btree (officer_id);


--
-- Name: ix_complaints_status; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_complaints_status ON sales.complaints USING btree (status, received_on DESC);


--
-- Name: ix_distributor_users_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_distributor_users_customer ON sales.distributor_users USING btree (customer_id);


--
-- Name: ix_order_events_order; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_order_events_order ON sales.order_events USING btree (order_id, id);


--
-- Name: ix_orders_created_by; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_orders_created_by ON sales.orders USING btree (created_by, created_at DESC);


--
-- Name: ix_orders_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_orders_customer ON sales.orders USING btree (customer_id, created_at DESC);


--
-- Name: ix_orders_date; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_orders_date ON sales.orders USING btree (scheduled_date) WHERE (status = ANY (ARRAY['CONFIRMED'::text, 'LOADING'::text, 'APPROVED'::text, 'CREDIT_HOLD'::text]));


--
-- Name: ix_orders_review_pending; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_orders_review_pending ON sales.orders USING btree (customer_id, review_requested_at) WHERE (review_status = 'PENDING'::text);


--
-- Name: ix_orders_status; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_orders_status ON sales.orders USING btree (status, submitted_at);


--
-- Name: ix_payment_notices_raised_by; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_payment_notices_raised_by ON sales.payment_notices USING btree (raised_by, created_at DESC);


--
-- Name: ix_price_requests_order; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_price_requests_order ON sales.price_requests USING btree (order_id, requested_at DESC);


--
-- Name: ix_prospects_owner; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_prospects_owner ON sales.prospects USING btree (owner_id, stage);


--
-- Name: ix_registration_files_registration; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_registration_files_registration ON sales.registration_files USING btree (registration_id);


--
-- Name: ix_registrations_email; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_registrations_email ON sales.registrations USING btree (lower(email), created_at DESC);


--
-- Name: ix_registrations_expiry; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_registrations_expiry ON sales.registrations USING btree (expires_at) WHERE (verified_at IS NULL);


--
-- Name: ix_registrations_ip; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_registrations_ip ON sales.registrations USING btree (ip, created_at DESC);


--
-- Name: ix_retailer_allocation_invoice; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_allocation_invoice ON sales.retailer_allocations USING btree (invoice_id);


--
-- Name: ix_retailer_invoice_account; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_invoice_account ON sales.retailer_invoices USING btree (account_id, invoice_date);


--
-- Name: ix_retailer_order_lines_sku; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_order_lines_sku ON sales.retailer_order_lines USING btree (sku);


--
-- Name: ix_retailer_orders_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_orders_customer ON sales.retailer_orders USING btree (customer_id, status, created_at DESC);


--
-- Name: ix_retailer_orders_retailer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_orders_retailer ON sales.retailer_orders USING btree (customer_id, retailer_id, created_at DESC);


--
-- Name: ix_retailer_payment_account; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_payment_account ON sales.retailer_payments USING btree (account_id, created_at);


--
-- Name: ix_retailer_request_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_retailer_request_customer ON sales.retailer_billing_requests USING btree (customer_id, status);


--
-- Name: ix_sales_applications_tin; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_sales_applications_tin ON sales.applications USING btree (upper(tin)) WHERE (status = ANY (ARRAY['DRAFT'::text, 'SUBMITTED'::text]));


--
-- Name: ix_slips_status; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_slips_status ON sales.loading_slips USING btree (status);


--
-- Name: ix_stock_moves_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_stock_moves_customer ON sales.stock_moves USING btree (customer_id, seq DESC);


--
-- Name: ix_stock_moves_product; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX ix_stock_moves_product ON sales.stock_moves USING btree (customer_id, sku, seq DESC);


--
-- Name: loading_slips_awaiting_confirmation; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX loading_slips_awaiting_confirmation ON sales.loading_slips USING btree (dispatched_at) WHERE (company_truck AND (status = 'DISPATCHED'::text) AND (delivery_confirmed_at IS NULL));


--
-- Name: loading_slips_day; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX loading_slips_day ON sales.loading_slips USING btree (collect_on);


--
-- Name: loading_slips_due; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX loading_slips_due ON sales.loading_slips USING btree (collect_by) WHERE ((status = 'ISSUED'::text) AND (expired_at IS NULL));


--
-- Name: order_load_days_day; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX order_load_days_day ON sales.order_load_days USING btree (collect_on);


--
-- Name: orders_pickup_deadline_idx; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX orders_pickup_deadline_idx ON sales.orders USING btree (pickup_deadline) WHERE ((pickup_deadline IS NOT NULL) AND (pickup_expired_at IS NULL));


--
-- Name: payment_notices_customer; Type: INDEX; Schema: sales; Owner: -
--

CREATE INDEX payment_notices_customer ON sales.payment_notices USING btree (customer_id, created_at DESC);


--
-- Name: uq_verified_notice_receipt; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX uq_verified_notice_receipt ON sales.payment_notices USING btree (receipt_id) WHERE (receipt_id IS NOT NULL);


--
-- Name: uq_verified_notice_reference; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX uq_verified_notice_reference ON sales.payment_notices USING btree (verified_reference_key) WHERE (verified_reference_key IS NOT NULL);


--
-- Name: ux_distributor_users_primary; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_distributor_users_primary ON sales.distributor_users USING btree (customer_id) WHERE (primary_owner AND (deleted_at IS NULL));


--
-- Name: ux_price_requests_pending; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_price_requests_pending ON sales.price_requests USING btree (order_id) WHERE (status = 'PENDING'::text);


--
-- Name: ux_retailer_transfer_reference; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_retailer_transfer_reference ON sales.retailer_payments USING btree (customer_id, method, lower(reference)) WHERE ((method <> 'CASH'::text) AND (status = ANY (ARRAY['REPORTED'::text, 'CONFIRMED'::text])));


--
-- Name: ux_stock_moves_claim; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_stock_moves_claim ON sales.stock_moves USING btree (ref) WHERE (kind = 'CLAIM'::text);


--
-- Name: ux_stock_moves_handed_over; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_stock_moves_handed_over ON sales.stock_moves USING btree (retailer_order_id, sku) WHERE (kind = 'DELIVERED'::text);


--
-- Name: ux_stock_moves_received; Type: INDEX; Schema: sales; Owner: -
--

CREATE UNIQUE INDEX ux_stock_moves_received ON sales.stock_moves USING btree (order_id, sku) WHERE (kind = 'RECEIVED'::text);


--
-- Name: ix_discharges_open; Type: INDEX; Schema: supply; Owner: -
--

CREATE INDEX ix_discharges_open ON supply.discharges USING btree (item_id, supplier_id) WHERE (status = 'OPEN'::text);


--
-- Name: ix_discharges_status; Type: INDEX; Schema: supply; Owner: -
--

CREATE INDEX ix_discharges_status ON supply.discharges USING btree (status, starts_on DESC);


--
-- Name: ix_loads_discharge; Type: INDEX; Schema: supply; Owner: -
--

CREATE INDEX ix_loads_discharge ON supply.loads USING btree (discharge_id, assigned_at);


--
-- Name: ix_gate_entered; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_gate_entered ON weighbridge.gate_passes USING btree (entered_at);


--
-- Name: ix_gate_exited; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_gate_exited ON weighbridge.gate_passes USING btree (exited_at) WHERE (exited_at IS NOT NULL);


--
-- Name: ix_gate_vehicle_departed; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_gate_vehicle_departed ON weighbridge.gate_passes USING btree (vehicle_key, exited_at DESC) WHERE (exited_at IS NOT NULL);


--
-- Name: ix_scale_submissions_ticket; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_scale_submissions_ticket ON weighbridge.scale_submissions USING btree (scale_id, source_ticket_no, id);


--
-- Name: ix_scale_tickets_feed; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_scale_tickets_feed ON weighbridge.scale_tickets USING btree (scale_id, updated_at DESC, source_ticket_no);


--
-- Name: ix_scale_tickets_visit; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_scale_tickets_visit ON weighbridge.scale_tickets USING btree (ticket_id);


--
-- Name: ix_tickets_to_offload; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_tickets_to_offload ON weighbridge.tickets USING btree (weighed_at) WHERE ((operation = 'RECEIPT'::text) AND (voided_at IS NULL) AND (gross_kg IS NOT NULL) AND (offloaded_at IS NULL) AND (refused_at IS NULL));


--
-- Name: ix_wb_latest_import; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_latest_import ON weighbridge.tickets USING btree (last_imported_at DESC, id DESC) WHERE (source = 'SCALE'::text);


--
-- Name: ix_wb_ticket_logs; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_ticket_logs ON weighbridge.ticket_logs USING btree (ticket_id, at);


--
-- Name: ix_wb_tickets_corrects; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_corrects ON weighbridge.tickets USING btree (corrects_ticket_no) WHERE (corrects_ticket_no IS NOT NULL);


--
-- Name: ix_wb_tickets_gate_note; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_gate_note ON weighbridge.tickets USING btree (weighed_at DESC) WHERE ((gate_note IS NOT NULL) AND (voided_at IS NULL));


--
-- Name: ix_wb_tickets_gate_pass; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_gate_pass ON weighbridge.tickets USING btree (gate_pass_id) WHERE (gate_pass_id IS NOT NULL);


--
-- Name: ix_wb_tickets_open; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_open ON weighbridge.tickets USING btree (vehicle_key, weighed_at DESC) WHERE ((voided_at IS NULL) AND ((gross_kg IS NULL) <> (tare_kg IS NULL)));


--
-- Name: ix_wb_tickets_outcome; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_outcome ON weighbridge.tickets USING btree (outcome) WHERE (voided_at IS NULL);


--
-- Name: ix_wb_tickets_review; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_review ON weighbridge.tickets USING btree (review_status, weighed_at DESC) WHERE (source = 'MANUAL'::text);


--
-- Name: ix_wb_tickets_slip; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_slip ON weighbridge.tickets USING btree (slip_id) WHERE (slip_id IS NOT NULL);


--
-- Name: ix_wb_tickets_vehicle; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_vehicle ON weighbridge.tickets USING btree (vehicle_key, weighed_at DESC);


--
-- Name: ix_wb_tickets_weighed; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE INDEX ix_wb_tickets_weighed ON weighbridge.tickets USING btree (weighed_at DESC);


--
-- Name: ux_gate_on_site; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE UNIQUE INDEX ux_gate_on_site ON weighbridge.gate_passes USING btree (vehicle_key) WHERE (status = 'ON_SITE'::text);


--
-- Name: ux_gate_slip; Type: INDEX; Schema: weighbridge; Owner: -
--

CREATE UNIQUE INDEX ux_gate_slip ON weighbridge.gate_passes USING btree (slip_id) WHERE ((slip_id IS NOT NULL) AND (broke_down_at IS NULL));


--
-- Name: requests trg_requests_locked; Type: TRIGGER; Schema: approvals; Owner: -
--

CREATE TRIGGER trg_requests_locked BEFORE UPDATE ON approvals.requests FOR EACH ROW EXECUTE FUNCTION approvals.lock_decided();


--
-- Name: requests trg_requests_no_delete; Type: TRIGGER; Schema: approvals; Owner: -
--

CREATE TRIGGER trg_requests_no_delete BEFORE DELETE ON approvals.requests FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: signatures trg_signatures_no_delete; Type: TRIGGER; Schema: approvals; Owner: -
--

CREATE TRIGGER trg_signatures_no_delete BEFORE DELETE ON approvals.signatures FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: signatures trg_signatures_no_update; Type: TRIGGER; Schema: approvals; Owner: -
--

CREATE TRIGGER trg_signatures_no_update BEFORE UPDATE ON approvals.signatures FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: invoices trg_invoices_locked; Type: TRIGGER; Schema: billing; Owner: -
--

CREATE TRIGGER trg_invoices_locked BEFORE UPDATE ON billing.invoices FOR EACH ROW EXECUTE FUNCTION billing.lock_issued_invoice();


--
-- Name: invoices trg_invoices_no_delete; Type: TRIGGER; Schema: billing; Owner: -
--

CREATE TRIGGER trg_invoices_no_delete BEFORE DELETE ON billing.invoices FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: invoice_lines trg_lines_locked; Type: TRIGGER; Schema: billing; Owner: -
--

CREATE TRIGGER trg_lines_locked BEFORE DELETE OR UPDATE ON billing.invoice_lines FOR EACH ROW EXECUTE FUNCTION billing.lock_issued_lines();


--
-- Name: events events_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER events_keep BEFORE DELETE ON compliance.events FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete();


--
-- Name: evidence evidence_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER evidence_keep BEFORE DELETE ON compliance.evidence FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete();


--
-- Name: licence_files licence_files_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER licence_files_keep BEFORE DELETE OR UPDATE ON compliance.licence_files FOR EACH ROW EXECUTE FUNCTION compliance.keep_licence_file();


--
-- Name: licence_terms licence_terms_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER licence_terms_keep BEFORE DELETE OR UPDATE ON compliance.licence_terms FOR EACH ROW EXECUTE FUNCTION compliance.keep_licence_term();


--
-- Name: licences licences_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER licences_keep BEFORE DELETE ON compliance.licences FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete();


--
-- Name: requests requests_keep; Type: TRIGGER; Schema: compliance; Owner: -
--

CREATE TRIGGER requests_keep BEFORE DELETE ON compliance.requests FOR EACH ROW EXECUTE FUNCTION compliance.refuse_delete();


--
-- Name: documents trg_documents_immutable; Type: TRIGGER; Schema: documents; Owner: -
--

CREATE TRIGGER trg_documents_immutable BEFORE DELETE OR UPDATE ON documents.documents FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: appointment_trips appointment_trips_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER appointment_trips_keep BEFORE DELETE ON fleet.appointment_trips FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: appointments appointments_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER appointments_keep BEFORE DELETE ON fleet.appointments FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: breakdowns breakdowns_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER breakdowns_keep BEFORE DELETE ON fleet.breakdowns FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: bulk_bookings bulk_bookings_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER bulk_bookings_keep BEFORE DELETE ON fleet.bulk_bookings FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: appointments consume_appointment_passes; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER consume_appointment_passes BEFORE INSERT OR UPDATE ON fleet.appointments FOR EACH ROW EXECUTE FUNCTION fleet.consume_appointment_passes();


--
-- Name: driver_events driver_events_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER driver_events_keep BEFORE DELETE ON fleet.driver_events FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: drivers drivers_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER drivers_keep BEFORE DELETE ON fleet.drivers FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: fuel_photos fuel_photos_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER fuel_photos_keep BEFORE DELETE ON fleet.fuel_photos FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: fuel_requests fuel_requests_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER fuel_requests_keep BEFORE DELETE ON fleet.fuel_requests FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: incident_photos incident_photos_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER incident_photos_keep BEFORE DELETE ON fleet.incident_photos FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: places places_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER places_keep BEFORE DELETE ON fleet.places FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: routes routes_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER routes_keep BEFORE DELETE ON fleet.routes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: service_records service_records_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER service_records_keep BEFORE DELETE ON fleet.service_records FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: trip_events trip_events_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER trip_events_keep BEFORE DELETE ON fleet.trip_events FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: trip_routes trip_routes_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER trip_routes_keep BEFORE DELETE ON fleet.trip_routes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: truck_changes truck_changes_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER truck_changes_keep BEFORE DELETE ON fleet.truck_changes FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: vehicles vehicles_keep; Type: TRIGGER; Schema: fleet; Owner: -
--

CREATE TRIGGER vehicles_keep BEFORE DELETE ON fleet.vehicles FOR EACH ROW EXECUTE FUNCTION fleet.refuse_delete();


--
-- Name: actions actions_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER actions_keep BEFORE DELETE ON hse.actions FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: document_reviews document_reviews_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER document_reviews_keep BEFORE DELETE OR UPDATE ON hse.document_reviews FOR EACH ROW EXECUTE FUNCTION hse.keep_document_review();


--
-- Name: documents documents_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER documents_keep BEFORE DELETE ON hse.documents FOR EACH ROW EXECUTE FUNCTION hse.keep_document();


--
-- Name: env_readings env_readings_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER env_readings_keep BEFORE DELETE ON hse.env_readings FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: files files_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER files_keep BEFORE DELETE ON hse.files FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: incident_comments incident_comments_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER incident_comments_keep BEFORE DELETE OR UPDATE ON hse.incident_comments FOR EACH ROW EXECUTE FUNCTION hse.keep_incident_comment();


--
-- Name: incident_notices incident_notices_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER incident_notices_keep BEFORE DELETE OR UPDATE ON hse.incident_notices FOR EACH ROW EXECUTE FUNCTION hse.keep_incident_notice();


--
-- Name: incidents incidents_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER incidents_keep BEFORE DELETE ON hse.incidents FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: inspections inspections_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER inspections_keep BEFORE DELETE ON hse.inspections FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: permits permits_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER permits_keep BEFORE DELETE ON hse.permits FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: risks risks_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER risks_keep BEFORE DELETE ON hse.risks FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: standards standards_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER standards_keep BEFORE DELETE ON hse.standards FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: trainings trainings_keep; Type: TRIGGER; Schema: hse; Owner: -
--

CREATE TRIGGER trainings_keep BEFORE DELETE ON hse.trainings FOR EACH ROW EXECUTE FUNCTION hse.refuse_delete();


--
-- Name: adjustments adjustments_lock; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER adjustments_lock BEFORE DELETE OR UPDATE ON inventory.adjustments FOR EACH ROW EXECUTE FUNCTION inventory.lock_decided();


--
-- Name: balances balances_guard; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER balances_guard BEFORE INSERT OR DELETE OR UPDATE ON inventory.balances FOR EACH ROW EXECUTE FUNCTION inventory.guard_balance();


--
-- Name: count_lines count_lines_lock; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER count_lines_lock BEFORE DELETE OR UPDATE ON inventory.count_lines FOR EACH ROW EXECUTE FUNCTION inventory.lock_count_lines();


--
-- Name: counts counts_lock; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER counts_lock BEFORE DELETE OR UPDATE ON inventory.counts FOR EACH ROW EXECUTE FUNCTION inventory.lock_decided();


--
-- Name: disposals disposals_keep; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER disposals_keep BEFORE DELETE ON inventory.disposals FOR EACH ROW EXECUTE FUNCTION inventory.keep_disposal();


--
-- Name: forecast_snapshots forecast_snapshots_keep; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER forecast_snapshots_keep BEFORE DELETE OR UPDATE ON inventory.forecast_snapshots FOR EACH ROW EXECUTE FUNCTION inventory.keep_forecast();


--
-- Name: loading_photos loading_photos_keep; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER loading_photos_keep BEFORE DELETE OR UPDATE ON inventory.loading_photos FOR EACH ROW EXECUTE FUNCTION inventory.keep_loading_photo();


--
-- Name: movements movements_apply; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER movements_apply BEFORE INSERT ON inventory.movements FOR EACH ROW EXECUTE FUNCTION inventory.apply_movement();


--
-- Name: movements movements_keep; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER movements_keep BEFORE DELETE OR UPDATE ON inventory.movements FOR EACH ROW EXECUTE FUNCTION inventory.refuse_change();


--
-- Name: movements movements_no_truncate; Type: TRIGGER; Schema: inventory; Owner: -
--

CREATE TRIGGER movements_no_truncate BEFORE TRUNCATE ON inventory.movements FOR EACH STATEMENT EXECUTE FUNCTION inventory.refuse_change();


--
-- Name: journal_entries trg_entries_immutable; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_entries_immutable BEFORE DELETE OR UPDATE ON ledger.journal_entries FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: journal_entries trg_entries_no_truncate; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_entries_no_truncate BEFORE TRUNCATE ON ledger.journal_entries FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();


--
-- Name: journal_entries trg_entries_period_open; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_entries_period_open BEFORE INSERT ON ledger.journal_entries FOR EACH ROW EXECUTE FUNCTION ledger.check_period_open();


--
-- Name: journal_entries trg_entry_balanced; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE CONSTRAINT TRIGGER trg_entry_balanced AFTER INSERT ON ledger.journal_entries DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger.check_entry_balanced();


--
-- Name: journal_lines trg_lines_balanced; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE CONSTRAINT TRIGGER trg_lines_balanced AFTER INSERT ON ledger.journal_lines DEFERRABLE INITIALLY DEFERRED FOR EACH ROW EXECUTE FUNCTION ledger.check_entry_balanced();


--
-- Name: journal_lines trg_lines_date; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_lines_date BEFORE INSERT ON ledger.journal_lines FOR EACH ROW EXECUTE FUNCTION ledger.check_line_date();


--
-- Name: journal_lines trg_lines_immutable; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_lines_immutable BEFORE DELETE OR UPDATE ON ledger.journal_lines FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: journal_lines trg_lines_no_truncate; Type: TRIGGER; Schema: ledger; Owner: -
--

CREATE TRIGGER trg_lines_no_truncate BEFORE TRUNCATE ON ledger.journal_lines FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();


--
-- Name: bills trg_bills_locked; Type: TRIGGER; Schema: payables; Owner: -
--

CREATE TRIGGER trg_bills_locked BEFORE UPDATE ON payables.bills FOR EACH ROW EXECUTE FUNCTION payables.lock_posted_bill();


--
-- Name: bills trg_bills_no_delete; Type: TRIGGER; Schema: payables; Owner: -
--

CREATE TRIGGER trg_bills_no_delete BEFORE DELETE ON payables.bills FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: audit_log trg_audit_chain; Type: TRIGGER; Schema: platform; Owner: -
--

CREATE TRIGGER trg_audit_chain BEFORE INSERT ON platform.audit_log FOR EACH ROW EXECUTE FUNCTION platform.audit_chain();


--
-- Name: audit_log trg_audit_no_truncate; Type: TRIGGER; Schema: platform; Owner: -
--

CREATE TRIGGER trg_audit_no_truncate BEFORE TRUNCATE ON platform.audit_log FOR EACH STATEMENT EXECUTE FUNCTION platform.refuse_change();


--
-- Name: audit_log trg_audit_no_update; Type: TRIGGER; Schema: platform; Owner: -
--

CREATE TRIGGER trg_audit_no_update BEFORE DELETE OR UPDATE ON platform.audit_log FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: request_log trg_request_log_keep; Type: TRIGGER; Schema: platform; Owner: -
--

CREATE TRIGGER trg_request_log_keep BEFORE DELETE OR UPDATE ON platform.request_log FOR EACH ROW EXECUTE FUNCTION platform.request_log_keep();


--
-- Name: budgets budgets_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER budgets_keep BEFORE DELETE ON procurement.budgets FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: category_accounts category_accounts_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER category_accounts_keep BEFORE DELETE ON procurement.category_accounts FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: delivery_appointments delivery_appointments_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER delivery_appointments_keep BEFORE DELETE ON procurement.delivery_appointments FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: files files_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER files_keep BEFORE DELETE ON procurement.files FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: invoice_lines invoice_lines_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER invoice_lines_keep BEFORE DELETE ON procurement.invoice_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: invoices invoices_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER invoices_keep BEFORE DELETE ON procurement.invoices FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: order_lines order_lines_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER order_lines_keep BEFORE DELETE ON procurement.order_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: orders orders_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER orders_keep BEFORE DELETE ON procurement.orders FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: quote_lines quote_lines_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER quote_lines_keep BEFORE DELETE ON procurement.quote_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: quote_requests quote_requests_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER quote_requests_keep BEFORE DELETE ON procurement.quote_requests FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: quotes quotes_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER quotes_keep BEFORE DELETE ON procurement.quotes FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: receipt_lines receipt_lines_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER receipt_lines_keep BEFORE DELETE ON procurement.receipt_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: receipts receipts_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER receipts_keep BEFORE DELETE ON procurement.receipts FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: requisition_lines requisition_lines_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER requisition_lines_keep BEFORE DELETE ON procurement.requisition_lines FOR EACH ROW EXECUTE FUNCTION procurement.refuse_line_delete();


--
-- Name: requisitions requisitions_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER requisitions_keep BEFORE DELETE ON procurement.requisitions FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: settings settings_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER settings_keep BEFORE DELETE ON procurement.settings FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: supplier_profiles supplier_profiles_keep; Type: TRIGGER; Schema: procurement; Owner: -
--

CREATE TRIGGER supplier_profiles_keep BEFORE DELETE ON procurement.supplier_profiles FOR EACH ROW EXECUTE FUNCTION procurement.refuse_delete();


--
-- Name: boq_lines boq_lines_lock; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER boq_lines_lock BEFORE INSERT OR DELETE OR UPDATE ON production.boq_lines FOR EACH ROW EXECUTE FUNCTION production.lock_boq_lines();


--
-- Name: boqs boqs_guard; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER boqs_guard BEFORE DELETE OR UPDATE ON production.boqs FOR EACH ROW EXECUTE FUNCTION production.guard_boq();


--
-- Name: order_demands demands_keep; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER demands_keep BEFORE DELETE OR UPDATE ON production.order_demands FOR EACH ROW EXECUTE FUNCTION production.refuse_change();


--
-- Name: order_materials materials_keep; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER materials_keep BEFORE DELETE ON production.order_materials FOR EACH ROW EXECUTE FUNCTION production.refuse_change();


--
-- Name: mill_logs mill_logs_keep; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER mill_logs_keep BEFORE DELETE ON production.mill_logs FOR EACH ROW EXECUTE FUNCTION production.mill_log_keep();


--
-- Name: orders orders_keep; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER orders_keep BEFORE DELETE ON production.orders FOR EACH ROW EXECUTE FUNCTION production.refuse_change();


--
-- Name: transactions transactions_keep; Type: TRIGGER; Schema: production; Owner: -
--

CREATE TRIGGER transactions_keep BEFORE DELETE OR UPDATE ON production.transactions FOR EACH ROW EXECUTE FUNCTION production.refuse_change();


--
-- Name: bag_checks bag_checks_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER bag_checks_keep BEFORE DELETE ON quality.bag_checks FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: feedback feedback_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER feedback_keep BEFORE DELETE ON quality.feedback FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: releases releases_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER releases_keep BEFORE DELETE ON quality.releases FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: results results_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER results_keep BEFORE DELETE ON quality.results FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: samples samples_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER samples_keep BEFORE DELETE ON quality.samples FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: specs specs_keep; Type: TRIGGER; Schema: quality; Owner: -
--

CREATE TRIGGER specs_keep BEFORE DELETE ON quality.specs FOR EACH ROW EXECUTE FUNCTION quality.refuse_delete();


--
-- Name: allocations trg_alloc_no_delete; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_alloc_no_delete BEFORE DELETE ON receivables.allocations FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: credit_notes trg_cn_locked; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_cn_locked BEFORE UPDATE ON receivables.credit_notes FOR EACH ROW EXECUTE FUNCTION receivables.lock_decided_correction();


--
-- Name: credit_notes trg_cn_no_delete; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_cn_no_delete BEFORE DELETE ON receivables.credit_notes FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: receipts trg_receipts_locked; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_receipts_locked BEFORE UPDATE ON receivables.receipts FOR EACH ROW EXECUTE FUNCTION receivables.lock_receipt();


--
-- Name: receipts trg_receipts_no_delete; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_receipts_no_delete BEFORE DELETE ON receivables.receipts FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: refunds trg_refunds_no_delete; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_refunds_no_delete BEFORE DELETE ON receivables.refunds FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: write_offs trg_wo_locked; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_wo_locked BEFORE UPDATE ON receivables.write_offs FOR EACH ROW EXECUTE FUNCTION receivables.lock_decided_correction();


--
-- Name: write_offs trg_wo_no_delete; Type: TRIGGER; Schema: receivables; Owner: -
--

CREATE TRIGGER trg_wo_no_delete BEFORE DELETE ON receivables.write_offs FOR EACH ROW EXECUTE FUNCTION platform.refuse_change();


--
-- Name: discharges discharges_keep; Type: TRIGGER; Schema: supply; Owner: -
--

CREATE TRIGGER discharges_keep BEFORE DELETE ON supply.discharges FOR EACH ROW EXECUTE FUNCTION supply.refuse_delete();


--
-- Name: gate_passes gate_passes_guard; Type: TRIGGER; Schema: weighbridge; Owner: -
--

CREATE TRIGGER gate_passes_guard BEFORE DELETE OR UPDATE ON weighbridge.gate_passes FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_pass();


--
-- Name: scale_submissions scale_submissions_guard; Type: TRIGGER; Schema: weighbridge; Owner: -
--

CREATE TRIGGER scale_submissions_guard BEFORE DELETE OR UPDATE ON weighbridge.scale_submissions FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_scale_submission();


--
-- Name: ticket_logs ticket_logs_guard; Type: TRIGGER; Schema: weighbridge; Owner: -
--

CREATE TRIGGER ticket_logs_guard BEFORE DELETE OR UPDATE ON weighbridge.ticket_logs FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_log();


--
-- Name: tickets tickets_guard; Type: TRIGGER; Schema: weighbridge; Owner: -
--

CREATE TRIGGER tickets_guard BEFORE DELETE OR UPDATE ON weighbridge.tickets FOR EACH ROW EXECUTE FUNCTION weighbridge.guard_ticket();


--
-- Name: signatures signatures_request_id_fkey; Type: FK CONSTRAINT; Schema: approvals; Owner: -
--

ALTER TABLE ONLY approvals.signatures
    ADD CONSTRAINT signatures_request_id_fkey FOREIGN KEY (request_id) REFERENCES approvals.requests(id);


--
-- Name: bank_accounts bank_accounts_ledger_account_fkey; Type: FK CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.bank_accounts
    ADD CONSTRAINT bank_accounts_ledger_account_fkey FOREIGN KEY (ledger_account) REFERENCES ledger.accounts(code);


--
-- Name: payment_matches payment_matches_line_id_fkey; Type: FK CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.payment_matches
    ADD CONSTRAINT payment_matches_line_id_fkey FOREIGN KEY (line_id) REFERENCES banking.statement_lines(id);


--
-- Name: statement_imports statement_imports_bank_account_id_fkey; Type: FK CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.statement_imports
    ADD CONSTRAINT statement_imports_bank_account_id_fkey FOREIGN KEY (bank_account_id) REFERENCES banking.bank_accounts(id);


--
-- Name: statement_lines statement_lines_import_id_fkey; Type: FK CONSTRAINT; Schema: banking; Owner: -
--

ALTER TABLE ONLY banking.statement_lines
    ADD CONSTRAINT statement_lines_import_id_fkey FOREIGN KEY (import_id) REFERENCES banking.statement_imports(id);


--
-- Name: billable_items billable_items_customer_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billable_items
    ADD CONSTRAINT billable_items_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: billable_items billable_items_sku_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.billable_items
    ADD CONSTRAINT billable_items_sku_fkey FOREIGN KEY (sku) REFERENCES pricing.products(sku);


--
-- Name: invoice_lines invoice_lines_billable_item_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_lines
    ADD CONSTRAINT invoice_lines_billable_item_id_fkey FOREIGN KEY (billable_item_id) REFERENCES billing.billable_items(id);


--
-- Name: invoice_lines invoice_lines_invoice_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_lines
    ADD CONSTRAINT invoice_lines_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: invoice_taxes invoice_taxes_invoice_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoice_taxes
    ADD CONSTRAINT invoice_taxes_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: invoices invoices_billing_run_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_billing_run_id_fkey FOREIGN KEY (billing_run_id) REFERENCES billing.billing_runs(id);


--
-- Name: invoices invoices_customer_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: invoices invoices_related_invoice_id_fkey; Type: FK CONSTRAINT; Schema: billing; Owner: -
--

ALTER TABLE ONLY billing.invoices
    ADD CONSTRAINT invoices_related_invoice_id_fkey FOREIGN KEY (related_invoice_id) REFERENCES billing.invoices(id);


--
-- Name: lines lines_account_code_fkey; Type: FK CONSTRAINT; Schema: budgets; Owner: -
--

ALTER TABLE ONLY budgets.lines
    ADD CONSTRAINT lines_account_code_fkey FOREIGN KEY (account_code) REFERENCES ledger.accounts(code);


--
-- Name: lines lines_budget_id_fkey; Type: FK CONSTRAINT; Schema: budgets; Owner: -
--

ALTER TABLE ONLY budgets.lines
    ADD CONSTRAINT lines_budget_id_fkey FOREIGN KEY (budget_id) REFERENCES budgets.budgets(id);


--
-- Name: attachments attachments_conversation_id_fkey; Type: FK CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.attachments
    ADD CONSTRAINT attachments_conversation_id_fkey FOREIGN KEY (conversation_id) REFERENCES chat.conversations(id) ON DELETE CASCADE;


--
-- Name: messages messages_attachment_id_fkey; Type: FK CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.messages
    ADD CONSTRAINT messages_attachment_id_fkey FOREIGN KEY (attachment_id) REFERENCES chat.attachments(id);


--
-- Name: messages messages_conversation_id_fkey; Type: FK CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.messages
    ADD CONSTRAINT messages_conversation_id_fkey FOREIGN KEY (conversation_id) REFERENCES chat.conversations(id) ON DELETE CASCADE;


--
-- Name: parties parties_conversation_id_fkey; Type: FK CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.parties
    ADD CONSTRAINT parties_conversation_id_fkey FOREIGN KEY (conversation_id) REFERENCES chat.conversations(id) ON DELETE CASCADE;


--
-- Name: reads reads_conversation_id_fkey; Type: FK CONSTRAINT; Schema: chat; Owner: -
--

ALTER TABLE ONLY chat.reads
    ADD CONSTRAINT reads_conversation_id_fkey FOREIGN KEY (conversation_id) REFERENCES chat.conversations(id) ON DELETE CASCADE;


--
-- Name: assignments assignments_customer_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.assignments
    ADD CONSTRAINT assignments_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: notes notes_customer_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.notes
    ADD CONSTRAINT notes_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: promises promises_customer_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.promises
    ADD CONSTRAINT promises_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: promises promises_invoice_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.promises
    ADD CONSTRAINT promises_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: reminders reminders_invoice_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.reminders
    ADD CONSTRAINT reminders_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: reminders reminders_policy_id_fkey; Type: FK CONSTRAINT; Schema: collections; Owner: -
--

ALTER TABLE ONLY collections.reminders
    ADD CONSTRAINT reminders_policy_id_fkey FOREIGN KEY (policy_id) REFERENCES collections.reminder_policies(id);


--
-- Name: events events_request_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.events
    ADD CONSTRAINT events_request_id_fkey FOREIGN KEY (request_id) REFERENCES compliance.requests(id);


--
-- Name: evidence evidence_request_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.evidence
    ADD CONSTRAINT evidence_request_id_fkey FOREIGN KEY (request_id) REFERENCES compliance.requests(id);


--
-- Name: licence_files licence_files_licence_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_files
    ADD CONSTRAINT licence_files_licence_id_fkey FOREIGN KEY (licence_id) REFERENCES compliance.licences(id);


--
-- Name: licence_terms licence_terms_licence_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licence_terms
    ADD CONSTRAINT licence_terms_licence_id_fkey FOREIGN KEY (licence_id) REFERENCES compliance.licences(id);


--
-- Name: licences licences_type_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.licences
    ADD CONSTRAINT licences_type_id_fkey FOREIGN KEY (type_id) REFERENCES compliance.licence_types(id);


--
-- Name: requests requests_licence_id_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.requests
    ADD CONSTRAINT requests_licence_id_fkey FOREIGN KEY (licence_id) REFERENCES compliance.licences(id);


--
-- Name: requests requests_pillar_fkey; Type: FK CONSTRAINT; Schema: compliance; Owner: -
--

ALTER TABLE ONLY compliance.requests
    ADD CONSTRAINT requests_pillar_fkey FOREIGN KEY (pillar) REFERENCES compliance.pillars(pillar);


--
-- Name: production_inputs production_inputs_sku_fkey; Type: FK CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.production_inputs
    ADD CONSTRAINT production_inputs_sku_fkey FOREIGN KEY (sku) REFERENCES pricing.products(sku);


--
-- Name: production_output production_output_sku_fkey; Type: FK CONSTRAINT; Schema: costing; Owner: -
--

ALTER TABLE ONLY costing.production_output
    ADD CONSTRAINT production_output_sku_fkey FOREIGN KEY (sku) REFERENCES pricing.products(sku);


--
-- Name: checks checks_customer_id_fkey; Type: FK CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.checks
    ADD CONSTRAINT checks_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: hold_releases hold_releases_hold_id_fkey; Type: FK CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.hold_releases
    ADD CONSTRAINT hold_releases_hold_id_fkey FOREIGN KEY (hold_id) REFERENCES creditcontrol.holds(id);


--
-- Name: holds holds_customer_id_fkey; Type: FK CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.holds
    ADD CONSTRAINT holds_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: overrides overrides_customer_id_fkey; Type: FK CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.overrides
    ADD CONSTRAINT overrides_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: reservations reservations_customer_id_fkey; Type: FK CONSTRAINT; Schema: creditcontrol; Owner: -
--

ALTER TABLE ONLY creditcontrol.reservations
    ADD CONSTRAINT reservations_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: contacts contacts_customer_id_fkey; Type: FK CONSTRAINT; Schema: customers; Owner: -
--

ALTER TABLE ONLY customers.contacts
    ADD CONSTRAINT contacts_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: appointment_trips appointment_trips_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointment_trips
    ADD CONSTRAINT appointment_trips_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: appointments appointments_bulk_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_bulk_id_fkey FOREIGN KEY (bulk_id) REFERENCES fleet.bulk_bookings(id);


--
-- Name: appointments appointments_discharge_fk; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_discharge_fk FOREIGN KEY (discharge_id) REFERENCES supply.discharges(id);


--
-- Name: appointments appointments_driver_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_driver_id_fkey FOREIGN KEY (driver_id) REFERENCES fleet.drivers(id);


--
-- Name: appointments appointments_place_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_place_id_fkey FOREIGN KEY (place_id) REFERENCES fleet.places(id);


--
-- Name: appointments appointments_replaces_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_replaces_id_fkey FOREIGN KEY (replaces_id) REFERENCES fleet.appointments(id);


--
-- Name: appointments appointments_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.appointments
    ADD CONSTRAINT appointments_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: breakdowns breakdowns_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.breakdowns
    ADD CONSTRAINT breakdowns_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: breakdowns breakdowns_relief_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.breakdowns
    ADD CONSTRAINT breakdowns_relief_appointment_id_fkey FOREIGN KEY (relief_appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: breakdowns breakdowns_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.breakdowns
    ADD CONSTRAINT breakdowns_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: bulk_bookings bulk_bookings_discharge_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.bulk_bookings
    ADD CONSTRAINT bulk_bookings_discharge_id_fkey FOREIGN KEY (discharge_id) REFERENCES supply.discharges(id);


--
-- Name: delivery_photos delivery_photos_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.delivery_photos
    ADD CONSTRAINT delivery_photos_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: driver_events driver_events_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.driver_events
    ADD CONSTRAINT driver_events_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: driver_events driver_events_driver_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.driver_events
    ADD CONSTRAINT driver_events_driver_id_fkey FOREIGN KEY (driver_id) REFERENCES fleet.drivers(id);


--
-- Name: drivers drivers_default_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.drivers
    ADD CONSTRAINT drivers_default_vehicle_id_fkey FOREIGN KEY (default_vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: fuel_photos fuel_photos_request_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_photos
    ADD CONSTRAINT fuel_photos_request_id_fkey FOREIGN KEY (request_id) REFERENCES fleet.fuel_requests(id);


--
-- Name: fuel_requests fuel_requests_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_requests
    ADD CONSTRAINT fuel_requests_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: fuel_requests fuel_requests_driver_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_requests
    ADD CONSTRAINT fuel_requests_driver_id_fkey FOREIGN KEY (driver_id) REFERENCES fleet.drivers(id);


--
-- Name: fuel_requests fuel_requests_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.fuel_requests
    ADD CONSTRAINT fuel_requests_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: incident_photos incident_photos_breakdown_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.incident_photos
    ADD CONSTRAINT incident_photos_breakdown_id_fkey FOREIGN KEY (breakdown_id) REFERENCES fleet.breakdowns(id);


--
-- Name: positions positions_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.positions
    ADD CONSTRAINT positions_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: positions positions_driver_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.positions
    ADD CONSTRAINT positions_driver_id_fkey FOREIGN KEY (driver_id) REFERENCES fleet.drivers(id);


--
-- Name: positions positions_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.positions
    ADD CONSTRAINT positions_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: routes routes_destination_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.routes
    ADD CONSTRAINT routes_destination_id_fkey FOREIGN KEY (destination_id) REFERENCES fleet.places(id);


--
-- Name: routes routes_origin_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.routes
    ADD CONSTRAINT routes_origin_id_fkey FOREIGN KEY (origin_id) REFERENCES fleet.places(id);


--
-- Name: service_records service_records_breakdown_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.service_records
    ADD CONSTRAINT service_records_breakdown_id_fkey FOREIGN KEY (breakdown_id) REFERENCES fleet.breakdowns(id);


--
-- Name: service_records service_records_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.service_records
    ADD CONSTRAINT service_records_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: trip_events trip_events_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_events
    ADD CONSTRAINT trip_events_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: trip_routes trip_routes_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_routes
    ADD CONSTRAINT trip_routes_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: trip_routes trip_routes_route_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_routes
    ADD CONSTRAINT trip_routes_route_id_fkey FOREIGN KEY (route_id) REFERENCES fleet.routes(id);


--
-- Name: trip_tracking trip_tracking_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.trip_tracking
    ADD CONSTRAINT trip_tracking_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: truck_changes truck_changes_appointment_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.truck_changes
    ADD CONSTRAINT truck_changes_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: truck_changes truck_changes_from_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.truck_changes
    ADD CONSTRAINT truck_changes_from_vehicle_id_fkey FOREIGN KEY (from_vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: truck_changes truck_changes_to_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: fleet; Owner: -
--

ALTER TABLE ONLY fleet.truck_changes
    ADD CONSTRAINT truck_changes_to_vehicle_id_fkey FOREIGN KEY (to_vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: action_items action_items_assigned_to_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.action_items
    ADD CONSTRAINT action_items_assigned_to_foreign FOREIGN KEY (assigned_to) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: action_items action_items_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.action_items
    ADD CONSTRAINT action_items_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: action_items action_items_meeting_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.action_items
    ADD CONSTRAINT action_items_meeting_id_foreign FOREIGN KEY (meeting_id) REFERENCES hr.meetings(id) ON DELETE CASCADE;


--
-- Name: announcement_branch announcement_branch_announcement_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_branch
    ADD CONSTRAINT announcement_branch_announcement_id_foreign FOREIGN KEY (announcement_id) REFERENCES hr.announcements(id) ON DELETE CASCADE;


--
-- Name: announcement_branch announcement_branch_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_branch
    ADD CONSTRAINT announcement_branch_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE CASCADE;


--
-- Name: announcement_department announcement_department_announcement_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_department
    ADD CONSTRAINT announcement_department_announcement_id_foreign FOREIGN KEY (announcement_id) REFERENCES hr.announcements(id) ON DELETE CASCADE;


--
-- Name: announcement_department announcement_department_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_department
    ADD CONSTRAINT announcement_department_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE CASCADE;


--
-- Name: announcement_views announcement_views_announcement_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_views
    ADD CONSTRAINT announcement_views_announcement_id_foreign FOREIGN KEY (announcement_id) REFERENCES hr.announcements(id) ON DELETE CASCADE;


--
-- Name: announcement_views announcement_views_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcement_views
    ADD CONSTRAINT announcement_views_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: announcements announcements_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.announcements
    ADD CONSTRAINT announcements_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: approval_steps approval_steps_approver_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.approval_steps
    ADD CONSTRAINT approval_steps_approver_id_foreign FOREIGN KEY (approver_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: approval_steps approval_steps_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.approval_steps
    ADD CONSTRAINT approval_steps_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: approval_steps approval_steps_requested_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.approval_steps
    ADD CONSTRAINT approval_steps_requested_by_foreign FOREIGN KEY (requested_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: asset_assignments asset_assignments_asset_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments
    ADD CONSTRAINT asset_assignments_asset_id_foreign FOREIGN KEY (asset_id) REFERENCES hr.assets(id) ON DELETE CASCADE;


--
-- Name: asset_assignments asset_assignments_assigned_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments
    ADD CONSTRAINT asset_assignments_assigned_by_foreign FOREIGN KEY (assigned_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: asset_assignments asset_assignments_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments
    ADD CONSTRAINT asset_assignments_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: asset_assignments asset_assignments_received_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_assignments
    ADD CONSTRAINT asset_assignments_received_by_foreign FOREIGN KEY (received_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: asset_depreciations asset_depreciations_asset_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_depreciations
    ADD CONSTRAINT asset_depreciations_asset_id_foreign FOREIGN KEY (asset_id) REFERENCES hr.assets(id) ON DELETE CASCADE;


--
-- Name: asset_depreciations asset_depreciations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_depreciations
    ADD CONSTRAINT asset_depreciations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: asset_maintenances asset_maintenances_asset_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_maintenances
    ADD CONSTRAINT asset_maintenances_asset_id_foreign FOREIGN KEY (asset_id) REFERENCES hr.assets(id) ON DELETE CASCADE;


--
-- Name: asset_maintenances asset_maintenances_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_maintenances
    ADD CONSTRAINT asset_maintenances_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: asset_types asset_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.asset_types
    ADD CONSTRAINT asset_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: assets assets_asset_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.assets
    ADD CONSTRAINT assets_asset_type_id_foreign FOREIGN KEY (asset_type_id) REFERENCES hr.asset_types(id) ON DELETE SET NULL;


--
-- Name: assets assets_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.assets
    ADD CONSTRAINT assets_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_breaks attendance_breaks_attendance_record_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_breaks
    ADD CONSTRAINT attendance_breaks_attendance_record_id_foreign FOREIGN KEY (attendance_record_id) REFERENCES hr.attendance_records(id) ON DELETE CASCADE;


--
-- Name: attendance_face_verifications attendance_face_verifications_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_face_verifications
    ADD CONSTRAINT attendance_face_verifications_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_policies attendance_policies_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_policies
    ADD CONSTRAINT attendance_policies_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_records attendance_records_attendance_policy_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_attendance_policy_id_foreign FOREIGN KEY (attendance_policy_id) REFERENCES hr.attendance_policies(id) ON DELETE SET NULL;


--
-- Name: attendance_records attendance_records_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_records attendance_records_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_records attendance_records_shift_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_records
    ADD CONSTRAINT attendance_records_shift_id_foreign FOREIGN KEY (shift_id) REFERENCES hr.shifts(id) ON DELETE SET NULL;


--
-- Name: attendance_regularizations attendance_regularizations_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations
    ADD CONSTRAINT attendance_regularizations_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: attendance_regularizations attendance_regularizations_attendance_record_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations
    ADD CONSTRAINT attendance_regularizations_attendance_record_id_foreign FOREIGN KEY (attendance_record_id) REFERENCES hr.attendance_records(id) ON DELETE CASCADE;


--
-- Name: attendance_regularizations attendance_regularizations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations
    ADD CONSTRAINT attendance_regularizations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: attendance_regularizations attendance_regularizations_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.attendance_regularizations
    ADD CONSTRAINT attendance_regularizations_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: award_types award_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.award_types
    ADD CONSTRAINT award_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: awards awards_award_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.awards
    ADD CONSTRAINT awards_award_type_id_foreign FOREIGN KEY (award_type_id) REFERENCES hr.award_types(id) ON DELETE CASCADE;


--
-- Name: awards awards_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.awards
    ADD CONSTRAINT awards_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: awards awards_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.awards
    ADD CONSTRAINT awards_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: branches branches_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.branches
    ADD CONSTRAINT branches_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidate_assessments candidate_assessments_assessment_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments
    ADD CONSTRAINT candidate_assessments_assessment_type_id_foreign FOREIGN KEY (assessment_type_id) REFERENCES hr.hr_types(id) ON DELETE SET NULL;


--
-- Name: candidate_assessments candidate_assessments_candidate_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments
    ADD CONSTRAINT candidate_assessments_candidate_id_foreign FOREIGN KEY (candidate_id) REFERENCES hr.candidates(id) ON DELETE CASCADE;


--
-- Name: candidate_assessments candidate_assessments_conducted_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments
    ADD CONSTRAINT candidate_assessments_conducted_by_foreign FOREIGN KEY (conducted_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidate_assessments candidate_assessments_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_assessments
    ADD CONSTRAINT candidate_assessments_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidate_onboarding candidate_onboarding_buddy_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding
    ADD CONSTRAINT candidate_onboarding_buddy_employee_id_foreign FOREIGN KEY (buddy_employee_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: candidate_onboarding candidate_onboarding_checklist_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding
    ADD CONSTRAINT candidate_onboarding_checklist_id_foreign FOREIGN KEY (checklist_id) REFERENCES hr.onboarding_checklists(id) ON DELETE CASCADE;


--
-- Name: candidate_onboarding candidate_onboarding_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding
    ADD CONSTRAINT candidate_onboarding_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidate_onboarding candidate_onboarding_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_onboarding
    ADD CONSTRAINT candidate_onboarding_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidate_sources candidate_sources_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidate_sources
    ADD CONSTRAINT candidate_sources_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidates candidates_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE CASCADE;


--
-- Name: candidates candidates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: candidates candidates_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE CASCADE;


--
-- Name: candidates candidates_job_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_job_id_foreign FOREIGN KEY (job_id) REFERENCES hr.job_postings(id) ON DELETE CASCADE;


--
-- Name: candidates candidates_referral_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_referral_employee_id_foreign FOREIGN KEY (referral_employee_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: candidates candidates_source_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.candidates
    ADD CONSTRAINT candidates_source_id_foreign FOREIGN KEY (source_id) REFERENCES hr.candidate_sources(id) ON DELETE CASCADE;


--
-- Name: checklist_items checklist_items_checklist_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.checklist_items
    ADD CONSTRAINT checklist_items_checklist_id_foreign FOREIGN KEY (checklist_id) REFERENCES hr.onboarding_checklists(id) ON DELETE CASCADE;


--
-- Name: checklist_items checklist_items_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.checklist_items
    ADD CONSTRAINT checklist_items_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: complaints complaints_against_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_against_employee_id_foreign FOREIGN KEY (against_employee_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: complaints complaints_assigned_to_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_assigned_to_foreign FOREIGN KEY (assigned_to) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: complaints complaints_complaint_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_complaint_type_id_foreign FOREIGN KEY (complaint_type_id) REFERENCES hr.hr_types(id) ON DELETE SET NULL;


--
-- Name: complaints complaints_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: complaints complaints_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.complaints
    ADD CONSTRAINT complaints_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: contacts contacts_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contacts
    ADD CONSTRAINT contacts_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: contract_renewals contract_renewals_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals
    ADD CONSTRAINT contract_renewals_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: contract_renewals contract_renewals_contract_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals
    ADD CONSTRAINT contract_renewals_contract_id_foreign FOREIGN KEY (contract_id) REFERENCES hr.employee_contracts(id) ON DELETE CASCADE;


--
-- Name: contract_renewals contract_renewals_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals
    ADD CONSTRAINT contract_renewals_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: contract_renewals contract_renewals_requested_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_renewals
    ADD CONSTRAINT contract_renewals_requested_by_foreign FOREIGN KEY (requested_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: contract_templates contract_templates_contract_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_templates
    ADD CONSTRAINT contract_templates_contract_type_id_foreign FOREIGN KEY (contract_type_id) REFERENCES hr.contract_types(id) ON DELETE CASCADE;


--
-- Name: contract_templates contract_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_templates
    ADD CONSTRAINT contract_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: contract_types contract_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.contract_types
    ADD CONSTRAINT contract_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: custom_questions custom_questions_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.custom_questions
    ADD CONSTRAINT custom_questions_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: departments departments_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments
    ADD CONSTRAINT departments_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE CASCADE;


--
-- Name: departments departments_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments
    ADD CONSTRAINT departments_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: departments departments_leave_approver_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.departments
    ADD CONSTRAINT departments_leave_approver_id_foreign FOREIGN KEY (leave_approver_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: designations designations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.designations
    ADD CONSTRAINT designations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: designations designations_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.designations
    ADD CONSTRAINT designations_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE CASCADE;


--
-- Name: document_acknowledgments document_acknowledgments_assigned_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_assigned_by_foreign FOREIGN KEY (assigned_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_acknowledgments document_acknowledgments_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_acknowledgments document_acknowledgments_document_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_document_id_foreign FOREIGN KEY (document_id) REFERENCES hr.hr_documents(id) ON DELETE CASCADE;


--
-- Name: document_acknowledgments document_acknowledgments_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_acknowledgments
    ADD CONSTRAINT document_acknowledgments_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_categories document_categories_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_categories
    ADD CONSTRAINT document_categories_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_templates document_templates_category_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_templates
    ADD CONSTRAINT document_templates_category_id_foreign FOREIGN KEY (category_id) REFERENCES hr.document_categories(id) ON DELETE CASCADE;


--
-- Name: document_templates document_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_templates
    ADD CONSTRAINT document_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_types document_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.document_types
    ADD CONSTRAINT document_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: email_template_langs email_template_langs_parent_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.email_template_langs
    ADD CONSTRAINT email_template_langs_parent_id_foreign FOREIGN KEY (parent_id) REFERENCES hr.email_templates(id) ON DELETE CASCADE;


--
-- Name: employee_assessment_results employee_assessment_results_assessed_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_assessment_results
    ADD CONSTRAINT employee_assessment_results_assessed_by_foreign FOREIGN KEY (assessed_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_assessment_results employee_assessment_results_employee_training_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_assessment_results
    ADD CONSTRAINT employee_assessment_results_employee_training_id_foreign FOREIGN KEY (employee_training_id) REFERENCES hr.employee_trainings(id) ON DELETE CASCADE;


--
-- Name: employee_assessment_results employee_assessment_results_training_assessment_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_assessment_results
    ADD CONSTRAINT employee_assessment_results_training_assessment_id_foreign FOREIGN KEY (training_assessment_id) REFERENCES hr.training_assessments(id) ON DELETE CASCADE;


--
-- Name: employee_contracts employee_contracts_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: employee_contracts employee_contracts_contract_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_contract_type_id_foreign FOREIGN KEY (contract_type_id) REFERENCES hr.contract_types(id) ON DELETE CASCADE;


--
-- Name: employee_contracts employee_contracts_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_contracts employee_contracts_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_contracts
    ADD CONSTRAINT employee_contracts_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_documents employee_documents_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_documents
    ADD CONSTRAINT employee_documents_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_documents employee_documents_document_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_documents
    ADD CONSTRAINT employee_documents_document_type_id_foreign FOREIGN KEY (document_type_id) REFERENCES hr.document_types(id) ON DELETE CASCADE;


--
-- Name: employee_documents employee_documents_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_documents
    ADD CONSTRAINT employee_documents_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_face_descriptors employee_face_descriptors_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_face_descriptors
    ADD CONSTRAINT employee_face_descriptors_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_goals employee_goals_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_goals
    ADD CONSTRAINT employee_goals_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_goals employee_goals_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_goals
    ADD CONSTRAINT employee_goals_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_goals employee_goals_goal_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_goals
    ADD CONSTRAINT employee_goals_goal_type_id_foreign FOREIGN KEY (goal_type_id) REFERENCES hr.goal_types(id) ON DELETE CASCADE;


--
-- Name: employee_resources employee_resources_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_resources
    ADD CONSTRAINT employee_resources_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_review_ratings employee_review_ratings_employee_review_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_review_ratings
    ADD CONSTRAINT employee_review_ratings_employee_review_id_foreign FOREIGN KEY (employee_review_id) REFERENCES hr.employee_reviews(id) ON DELETE CASCADE;


--
-- Name: employee_review_ratings employee_review_ratings_performance_indicator_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_review_ratings
    ADD CONSTRAINT employee_review_ratings_performance_indicator_id_foreign FOREIGN KEY (performance_indicator_id) REFERENCES hr.performance_indicators(id) ON DELETE CASCADE;


--
-- Name: employee_reviews employee_reviews_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews
    ADD CONSTRAINT employee_reviews_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_reviews employee_reviews_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews
    ADD CONSTRAINT employee_reviews_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_reviews employee_reviews_review_cycle_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews
    ADD CONSTRAINT employee_reviews_review_cycle_id_foreign FOREIGN KEY (review_cycle_id) REFERENCES hr.review_cycles(id) ON DELETE CASCADE;


--
-- Name: employee_reviews employee_reviews_reviewer_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_reviews
    ADD CONSTRAINT employee_reviews_reviewer_id_foreign FOREIGN KEY (reviewer_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_salaries employee_salaries_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_salaries
    ADD CONSTRAINT employee_salaries_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_salaries employee_salaries_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_salaries
    ADD CONSTRAINT employee_salaries_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_trainings employee_trainings_assigned_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings
    ADD CONSTRAINT employee_trainings_assigned_by_foreign FOREIGN KEY (assigned_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_trainings employee_trainings_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings
    ADD CONSTRAINT employee_trainings_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_trainings employee_trainings_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings
    ADD CONSTRAINT employee_trainings_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_trainings employee_trainings_training_program_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_trainings
    ADD CONSTRAINT employee_trainings_training_program_id_foreign FOREIGN KEY (training_program_id) REFERENCES hr.training_programs(id) ON DELETE CASCADE;


--
-- Name: employee_transfers employee_transfers_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_transfers employee_transfers_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employee_transfers employee_transfers_from_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_from_branch_id_foreign FOREIGN KEY (from_branch_id) REFERENCES hr.branches(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_from_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_from_department_id_foreign FOREIGN KEY (from_department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_from_designation_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_from_designation_id_foreign FOREIGN KEY (from_designation_id) REFERENCES hr.designations(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_to_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_to_branch_id_foreign FOREIGN KEY (to_branch_id) REFERENCES hr.branches(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_to_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_to_department_id_foreign FOREIGN KEY (to_department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: employee_transfers employee_transfers_to_designation_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employee_transfers
    ADD CONSTRAINT employee_transfers_to_designation_id_foreign FOREIGN KEY (to_designation_id) REFERENCES hr.designations(id) ON DELETE SET NULL;


--
-- Name: employees employees_attendance_policy_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_attendance_policy_id_foreign FOREIGN KEY (attendance_policy_id) REFERENCES hr.attendance_policies(id) ON DELETE SET NULL;


--
-- Name: employees employees_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE SET NULL;


--
-- Name: employees employees_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: employees employees_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: employees employees_designation_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_designation_id_foreign FOREIGN KEY (designation_id) REFERENCES hr.designations(id) ON DELETE SET NULL;


--
-- Name: employees employees_shift_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_shift_id_foreign FOREIGN KEY (shift_id) REFERENCES hr.shifts(id) ON DELETE SET NULL;


--
-- Name: employees employees_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.employees
    ADD CONSTRAINT employees_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: experience_certificate_templates experience_certificate_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.experience_certificate_templates
    ADD CONSTRAINT experience_certificate_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: goal_types goal_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.goal_types
    ADD CONSTRAINT goal_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: holiday_branch holiday_branch_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holiday_branch
    ADD CONSTRAINT holiday_branch_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE CASCADE;


--
-- Name: holiday_branch holiday_branch_holiday_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holiday_branch
    ADD CONSTRAINT holiday_branch_holiday_id_foreign FOREIGN KEY (holiday_id) REFERENCES hr.holidays(id) ON DELETE CASCADE;


--
-- Name: holidays holidays_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.holidays
    ADD CONSTRAINT holidays_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: hr_documents hr_documents_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents
    ADD CONSTRAINT hr_documents_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: hr_documents hr_documents_category_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents
    ADD CONSTRAINT hr_documents_category_id_foreign FOREIGN KEY (category_id) REFERENCES hr.document_categories(id) ON DELETE CASCADE;


--
-- Name: hr_documents hr_documents_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents
    ADD CONSTRAINT hr_documents_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: hr_documents hr_documents_uploaded_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_documents
    ADD CONSTRAINT hr_documents_uploaded_by_foreign FOREIGN KEY (uploaded_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: hr_types hr_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.hr_types
    ADD CONSTRAINT hr_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: interview_feedback interview_feedback_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_feedback
    ADD CONSTRAINT interview_feedback_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: interview_feedback interview_feedback_interview_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_feedback
    ADD CONSTRAINT interview_feedback_interview_id_foreign FOREIGN KEY (interview_id) REFERENCES hr.interviews(id) ON DELETE CASCADE;


--
-- Name: interview_rounds interview_rounds_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_rounds
    ADD CONSTRAINT interview_rounds_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: interview_rounds interview_rounds_job_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_rounds
    ADD CONSTRAINT interview_rounds_job_id_foreign FOREIGN KEY (job_id) REFERENCES hr.job_postings(id) ON DELETE CASCADE;


--
-- Name: interview_types interview_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interview_types
    ADD CONSTRAINT interview_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: interviews interviews_candidate_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_candidate_id_foreign FOREIGN KEY (candidate_id) REFERENCES hr.candidates(id) ON DELETE CASCADE;


--
-- Name: interviews interviews_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: interviews interviews_interview_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_interview_type_id_foreign FOREIGN KEY (interview_type_id) REFERENCES hr.interview_types(id) ON DELETE CASCADE;


--
-- Name: interviews interviews_job_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_job_id_foreign FOREIGN KEY (job_id) REFERENCES hr.job_postings(id) ON DELETE CASCADE;


--
-- Name: interviews interviews_round_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.interviews
    ADD CONSTRAINT interviews_round_id_foreign FOREIGN KEY (round_id) REFERENCES hr.interview_rounds(id) ON DELETE CASCADE;


--
-- Name: ip_restrictions ip_restrictions_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.ip_restrictions
    ADD CONSTRAINT ip_restrictions_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: job_categories job_categories_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_categories
    ADD CONSTRAINT job_categories_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: job_locations job_locations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_locations
    ADD CONSTRAINT job_locations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: job_postings job_postings_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE SET NULL;


--
-- Name: job_postings job_postings_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: job_postings job_postings_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: job_postings job_postings_job_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_job_type_id_foreign FOREIGN KEY (job_type_id) REFERENCES hr.job_types(id) ON DELETE CASCADE;


--
-- Name: job_postings job_postings_location_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_postings
    ADD CONSTRAINT job_postings_location_id_foreign FOREIGN KEY (location_id) REFERENCES hr.job_locations(id) ON DELETE CASCADE;


--
-- Name: job_requisitions job_requisitions_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: job_requisitions job_requisitions_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: job_requisitions job_requisitions_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: job_requisitions job_requisitions_job_category_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_requisitions
    ADD CONSTRAINT job_requisitions_job_category_id_foreign FOREIGN KEY (job_category_id) REFERENCES hr.job_categories(id) ON DELETE CASCADE;


--
-- Name: job_types job_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.job_types
    ADD CONSTRAINT job_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: joining_letter_templates joining_letter_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.joining_letter_templates
    ADD CONSTRAINT joining_letter_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_application_approvals leave_application_approvals_approver_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_application_approvals
    ADD CONSTRAINT leave_application_approvals_approver_id_foreign FOREIGN KEY (approver_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: leave_application_approvals leave_application_approvals_leave_application_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_application_approvals
    ADD CONSTRAINT leave_application_approvals_leave_application_id_foreign FOREIGN KEY (leave_application_id) REFERENCES hr.leave_applications(id) ON DELETE CASCADE;


--
-- Name: leave_applications leave_applications_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: leave_applications leave_applications_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_applications leave_applications_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_applications leave_applications_leave_policy_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_leave_policy_id_foreign FOREIGN KEY (leave_policy_id) REFERENCES hr.leave_policies(id) ON DELETE CASCADE;


--
-- Name: leave_applications leave_applications_leave_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_leave_type_id_foreign FOREIGN KEY (leave_type_id) REFERENCES hr.leave_types(id) ON DELETE CASCADE;


--
-- Name: leave_applications leave_applications_reliever_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_reliever_id_foreign FOREIGN KEY (reliever_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: leave_applications leave_applications_service_eligibility_overridden_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_applications
    ADD CONSTRAINT leave_applications_service_eligibility_overridden_by_foreign FOREIGN KEY (service_eligibility_overridden_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: leave_balance_syncs leave_balance_syncs_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balance_syncs
    ADD CONSTRAINT leave_balance_syncs_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_balance_syncs leave_balance_syncs_synced_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balance_syncs
    ADD CONSTRAINT leave_balance_syncs_synced_by_foreign FOREIGN KEY (synced_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: leave_balances leave_balances_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_balances leave_balances_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_balances leave_balances_leave_policy_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_leave_policy_id_foreign FOREIGN KEY (leave_policy_id) REFERENCES hr.leave_policies(id) ON DELETE CASCADE;


--
-- Name: leave_balances leave_balances_leave_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_balances
    ADD CONSTRAINT leave_balances_leave_type_id_foreign FOREIGN KEY (leave_type_id) REFERENCES hr.leave_types(id) ON DELETE CASCADE;


--
-- Name: leave_policies leave_policies_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_policies
    ADD CONSTRAINT leave_policies_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_policies leave_policies_leave_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_policies
    ADD CONSTRAINT leave_policies_leave_type_id_foreign FOREIGN KEY (leave_type_id) REFERENCES hr.leave_types(id) ON DELETE CASCADE;


--
-- Name: leave_types leave_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_types
    ADD CONSTRAINT leave_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: leave_workflow_settings leave_workflow_settings_company_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.leave_workflow_settings
    ADD CONSTRAINT leave_workflow_settings_company_id_foreign FOREIGN KEY (company_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: login_histories login_histories_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.login_histories
    ADD CONSTRAINT login_histories_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: login_histories login_histories_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.login_histories
    ADD CONSTRAINT login_histories_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meal_menu_schedules meal_menu_schedules_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules
    ADD CONSTRAINT meal_menu_schedules_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meal_menu_schedules meal_menu_schedules_created_by_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules
    ADD CONSTRAINT meal_menu_schedules_created_by_user_id_foreign FOREIGN KEY (created_by_user_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: meal_menu_schedules meal_menu_schedules_meal_menu_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menu_schedules
    ADD CONSTRAINT meal_menu_schedules_meal_menu_id_foreign FOREIGN KEY (meal_menu_id) REFERENCES hr.meal_menus(id) ON DELETE CASCADE;


--
-- Name: meal_menus meal_menus_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menus
    ADD CONSTRAINT meal_menus_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meal_menus meal_menus_created_by_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_menus
    ADD CONSTRAINT meal_menus_created_by_user_id_foreign FOREIGN KEY (created_by_user_id) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: meal_selections meal_selections_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections
    ADD CONSTRAINT meal_selections_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meal_selections meal_selections_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections
    ADD CONSTRAINT meal_selections_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meal_selections meal_selections_meal_menu_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meal_selections
    ADD CONSTRAINT meal_selections_meal_menu_id_foreign FOREIGN KEY (meal_menu_id) REFERENCES hr.meal_menus(id) ON DELETE SET NULL;


--
-- Name: media media_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media
    ADD CONSTRAINT media_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: media_directories media_directories_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_directories
    ADD CONSTRAINT media_directories_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: media_directories media_directories_parent_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media_directories
    ADD CONSTRAINT media_directories_parent_id_foreign FOREIGN KEY (parent_id) REFERENCES hr.media_directories(id) ON DELETE CASCADE;


--
-- Name: media media_directory_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.media
    ADD CONSTRAINT media_directory_id_foreign FOREIGN KEY (directory_id) REFERENCES hr.media_directories(id) ON DELETE SET NULL;


--
-- Name: meeting_attendees meeting_attendees_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees
    ADD CONSTRAINT meeting_attendees_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meeting_attendees meeting_attendees_meeting_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees
    ADD CONSTRAINT meeting_attendees_meeting_id_foreign FOREIGN KEY (meeting_id) REFERENCES hr.meetings(id) ON DELETE CASCADE;


--
-- Name: meeting_attendees meeting_attendees_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_attendees
    ADD CONSTRAINT meeting_attendees_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meeting_minutes meeting_minutes_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_minutes
    ADD CONSTRAINT meeting_minutes_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meeting_minutes meeting_minutes_meeting_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_minutes
    ADD CONSTRAINT meeting_minutes_meeting_id_foreign FOREIGN KEY (meeting_id) REFERENCES hr.meetings(id) ON DELETE CASCADE;


--
-- Name: meeting_minutes meeting_minutes_recorded_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_minutes
    ADD CONSTRAINT meeting_minutes_recorded_by_foreign FOREIGN KEY (recorded_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meeting_rooms meeting_rooms_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_rooms
    ADD CONSTRAINT meeting_rooms_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meeting_types meeting_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meeting_types
    ADD CONSTRAINT meeting_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meetings meetings_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings
    ADD CONSTRAINT meetings_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meetings meetings_organizer_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings
    ADD CONSTRAINT meetings_organizer_id_foreign FOREIGN KEY (organizer_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: meetings meetings_room_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings
    ADD CONSTRAINT meetings_room_id_foreign FOREIGN KEY (room_id) REFERENCES hr.meeting_rooms(id) ON DELETE SET NULL;


--
-- Name: meetings meetings_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.meetings
    ADD CONSTRAINT meetings_type_id_foreign FOREIGN KEY (type_id) REFERENCES hr.meeting_types(id) ON DELETE CASCADE;


--
-- Name: model_has_permissions model_has_permissions_permission_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.model_has_permissions
    ADD CONSTRAINT model_has_permissions_permission_id_foreign FOREIGN KEY (permission_id) REFERENCES hr.permissions(id) ON DELETE CASCADE;


--
-- Name: model_has_roles model_has_roles_role_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.model_has_roles
    ADD CONSTRAINT model_has_roles_role_id_foreign FOREIGN KEY (role_id) REFERENCES hr.roles(id) ON DELETE CASCADE;


--
-- Name: noc_templates noc_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.noc_templates
    ADD CONSTRAINT noc_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: offer_templates offer_templates_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offer_templates
    ADD CONSTRAINT offer_templates_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: offers offers_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: offers offers_candidate_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_candidate_id_foreign FOREIGN KEY (candidate_id) REFERENCES hr.candidates(id) ON DELETE CASCADE;


--
-- Name: offers offers_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: offers offers_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE SET NULL;


--
-- Name: offers offers_job_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.offers
    ADD CONSTRAINT offers_job_id_foreign FOREIGN KEY (job_id) REFERENCES hr.job_postings(id) ON DELETE CASCADE;


--
-- Name: onboarding_checklists onboarding_checklists_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.onboarding_checklists
    ADD CONSTRAINT onboarding_checklists_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payment_settings payment_settings_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payment_settings
    ADD CONSTRAINT payment_settings_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payroll_entries payroll_entries_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries
    ADD CONSTRAINT payroll_entries_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payroll_entries payroll_entries_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries
    ADD CONSTRAINT payroll_entries_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payroll_entries payroll_entries_payroll_run_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_entries
    ADD CONSTRAINT payroll_entries_payroll_run_id_foreign FOREIGN KEY (payroll_run_id) REFERENCES hr.payroll_runs(id) ON DELETE CASCADE;


--
-- Name: payroll_runs payroll_runs_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_runs
    ADD CONSTRAINT payroll_runs_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payroll_runs payroll_runs_reversed_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payroll_runs
    ADD CONSTRAINT payroll_runs_reversed_by_foreign FOREIGN KEY (reversed_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: payslips payslips_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips
    ADD CONSTRAINT payslips_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payslips payslips_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips
    ADD CONSTRAINT payslips_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: payslips payslips_payroll_entry_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.payslips
    ADD CONSTRAINT payslips_payroll_entry_id_foreign FOREIGN KEY (payroll_entry_id) REFERENCES hr.payroll_entries(id) ON DELETE CASCADE;


--
-- Name: performance_indicator_categories performance_indicator_categories_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicator_categories
    ADD CONSTRAINT performance_indicator_categories_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: performance_indicators performance_indicators_category_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicators
    ADD CONSTRAINT performance_indicators_category_id_foreign FOREIGN KEY (category_id) REFERENCES hr.performance_indicator_categories(id) ON DELETE CASCADE;


--
-- Name: performance_indicators performance_indicators_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.performance_indicators
    ADD CONSTRAINT performance_indicators_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: promotions promotions_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.promotions
    ADD CONSTRAINT promotions_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: promotions promotions_designation_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.promotions
    ADD CONSTRAINT promotions_designation_id_foreign FOREIGN KEY (designation_id) REFERENCES hr.designations(id) ON DELETE CASCADE;


--
-- Name: promotions promotions_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.promotions
    ADD CONSTRAINT promotions_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: resignations resignations_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.resignations
    ADD CONSTRAINT resignations_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: resignations resignations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.resignations
    ADD CONSTRAINT resignations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: resignations resignations_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.resignations
    ADD CONSTRAINT resignations_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: review_cycles review_cycles_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.review_cycles
    ADD CONSTRAINT review_cycles_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: role_has_permissions role_has_permissions_permission_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.role_has_permissions
    ADD CONSTRAINT role_has_permissions_permission_id_foreign FOREIGN KEY (permission_id) REFERENCES hr.permissions(id) ON DELETE CASCADE;


--
-- Name: role_has_permissions role_has_permissions_role_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.role_has_permissions
    ADD CONSTRAINT role_has_permissions_role_id_foreign FOREIGN KEY (role_id) REFERENCES hr.roles(id) ON DELETE CASCADE;


--
-- Name: roles roles_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.roles
    ADD CONSTRAINT roles_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: salary_components salary_components_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.salary_components
    ADD CONSTRAINT salary_components_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: settings settings_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.settings
    ADD CONSTRAINT settings_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: shifts shifts_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.shifts
    ADD CONSTRAINT shifts_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: terminations terminations_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations
    ADD CONSTRAINT terminations_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: terminations terminations_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations
    ADD CONSTRAINT terminations_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: terminations terminations_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations
    ADD CONSTRAINT terminations_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: terminations terminations_termination_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.terminations
    ADD CONSTRAINT terminations_termination_type_id_foreign FOREIGN KEY (termination_type_id) REFERENCES hr.hr_types(id) ON DELETE SET NULL;


--
-- Name: time_entries time_entries_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.time_entries
    ADD CONSTRAINT time_entries_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: time_entries time_entries_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.time_entries
    ADD CONSTRAINT time_entries_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: time_entries time_entries_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.time_entries
    ADD CONSTRAINT time_entries_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_assessments training_assessments_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_assessments
    ADD CONSTRAINT training_assessments_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_assessments training_assessments_training_program_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_assessments
    ADD CONSTRAINT training_assessments_training_program_id_foreign FOREIGN KEY (training_program_id) REFERENCES hr.training_programs(id) ON DELETE CASCADE;


--
-- Name: training_programs training_programs_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_programs
    ADD CONSTRAINT training_programs_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_programs training_programs_training_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_programs
    ADD CONSTRAINT training_programs_training_type_id_foreign FOREIGN KEY (training_type_id) REFERENCES hr.training_types(id) ON DELETE SET NULL;


--
-- Name: training_session_attendance training_session_attendance_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_attendance
    ADD CONSTRAINT training_session_attendance_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_session_attendance training_session_attendance_training_session_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_attendance
    ADD CONSTRAINT training_session_attendance_training_session_id_foreign FOREIGN KEY (training_session_id) REFERENCES hr.training_sessions(id) ON DELETE CASCADE;


--
-- Name: training_session_trainer training_session_trainer_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_trainer
    ADD CONSTRAINT training_session_trainer_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_session_trainer training_session_trainer_training_session_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_session_trainer
    ADD CONSTRAINT training_session_trainer_training_session_id_foreign FOREIGN KEY (training_session_id) REFERENCES hr.training_sessions(id) ON DELETE CASCADE;


--
-- Name: training_sessions training_sessions_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_sessions
    ADD CONSTRAINT training_sessions_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: training_sessions training_sessions_training_program_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_sessions
    ADD CONSTRAINT training_sessions_training_program_id_foreign FOREIGN KEY (training_program_id) REFERENCES hr.training_programs(id) ON DELETE CASCADE;


--
-- Name: training_type_department training_type_department_department_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_type_department
    ADD CONSTRAINT training_type_department_department_id_foreign FOREIGN KEY (department_id) REFERENCES hr.departments(id) ON DELETE CASCADE;


--
-- Name: training_type_department training_type_department_training_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_type_department
    ADD CONSTRAINT training_type_department_training_type_id_foreign FOREIGN KEY (training_type_id) REFERENCES hr.training_types(id) ON DELETE CASCADE;


--
-- Name: training_types training_types_branch_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_types
    ADD CONSTRAINT training_types_branch_id_foreign FOREIGN KEY (branch_id) REFERENCES hr.branches(id) ON DELETE CASCADE;


--
-- Name: training_types training_types_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.training_types
    ADD CONSTRAINT training_types_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: trip_expenses trip_expenses_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trip_expenses
    ADD CONSTRAINT trip_expenses_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: trip_expenses trip_expenses_trip_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trip_expenses
    ADD CONSTRAINT trip_expenses_trip_id_foreign FOREIGN KEY (trip_id) REFERENCES hr.trips(id) ON DELETE CASCADE;


--
-- Name: trips trips_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trips
    ADD CONSTRAINT trips_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: trips trips_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trips
    ADD CONSTRAINT trips_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: trips trips_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.trips
    ADD CONSTRAINT trips_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: user_email_templates user_email_templates_template_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.user_email_templates
    ADD CONSTRAINT user_email_templates_template_id_foreign FOREIGN KEY (template_id) REFERENCES hr.email_templates(id) ON DELETE CASCADE;


--
-- Name: visitor_logs visitor_logs_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.visitor_logs
    ADD CONSTRAINT visitor_logs_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: visitor_logs visitor_logs_host_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.visitor_logs
    ADD CONSTRAINT visitor_logs_host_user_id_foreign FOREIGN KEY (host_user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: visitor_logs visitor_logs_logged_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.visitor_logs
    ADD CONSTRAINT visitor_logs_logged_by_foreign FOREIGN KEY (logged_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: warnings warnings_approved_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_approved_by_foreign FOREIGN KEY (approved_by) REFERENCES hr.users(id) ON DELETE SET NULL;


--
-- Name: warnings warnings_created_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_created_by_foreign FOREIGN KEY (created_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: warnings warnings_employee_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_employee_id_foreign FOREIGN KEY (employee_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: warnings warnings_warning_by_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_warning_by_foreign FOREIGN KEY (warning_by) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: warnings warnings_warning_type_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.warnings
    ADD CONSTRAINT warnings_warning_type_id_foreign FOREIGN KEY (warning_type_id) REFERENCES hr.hr_types(id) ON DELETE SET NULL;


--
-- Name: web_authn_credentials web_authn_credentials_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.web_authn_credentials
    ADD CONSTRAINT web_authn_credentials_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: webhooks webhooks_user_id_foreign; Type: FK CONSTRAINT; Schema: hr; Owner: -
--

ALTER TABLE ONLY hr.webhooks
    ADD CONSTRAINT webhooks_user_id_foreign FOREIGN KEY (user_id) REFERENCES hr.users(id) ON DELETE CASCADE;


--
-- Name: document_reviews document_reviews_document_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.document_reviews
    ADD CONSTRAINT document_reviews_document_id_fkey FOREIGN KEY (document_id) REFERENCES hse.documents(id);


--
-- Name: env_readings env_readings_parameter_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.env_readings
    ADD CONSTRAINT env_readings_parameter_fkey FOREIGN KEY (parameter) REFERENCES hse.env_limits(parameter);


--
-- Name: incident_comments incident_comments_incident_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incident_comments
    ADD CONSTRAINT incident_comments_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES hse.incidents(id);


--
-- Name: incident_notices incident_notices_incident_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.incident_notices
    ADD CONSTRAINT incident_notices_incident_id_fkey FOREIGN KEY (incident_id) REFERENCES hse.incidents(id);


--
-- Name: toolbox_tasks toolbox_tasks_training_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.toolbox_tasks
    ADD CONSTRAINT toolbox_tasks_training_id_fkey FOREIGN KEY (training_id) REFERENCES hse.trainings(id);


--
-- Name: training_attendees training_attendees_training_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.training_attendees
    ADD CONSTRAINT training_attendees_training_id_fkey FOREIGN KEY (training_id) REFERENCES hse.trainings(id);


--
-- Name: waste_loads waste_loads_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: hse; Owner: -
--

ALTER TABLE ONLY hse.waste_loads
    ADD CONSTRAINT waste_loads_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- Name: adjustments adjustments_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.adjustments
    ADD CONSTRAINT adjustments_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: balances balances_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.balances
    ADD CONSTRAINT balances_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: count_lines count_lines_count_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.count_lines
    ADD CONSTRAINT count_lines_count_id_fkey FOREIGN KEY (count_id) REFERENCES inventory.counts(id);


--
-- Name: count_lines count_lines_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.count_lines
    ADD CONSTRAINT count_lines_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: disposals disposals_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.disposals
    ADD CONSTRAINT disposals_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: forecast_snapshots forecast_snapshots_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.forecast_snapshots
    ADD CONSTRAINT forecast_snapshots_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: loading_photos loading_photos_slip_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.loading_photos
    ADD CONSTRAINT loading_photos_slip_id_fkey FOREIGN KEY (slip_id) REFERENCES sales.loading_slips(id);


--
-- Name: movements movements_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.movements
    ADD CONSTRAINT movements_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: planning_items planning_items_item_id_fkey; Type: FK CONSTRAINT; Schema: inventory; Owner: -
--

ALTER TABLE ONLY inventory.planning_items
    ADD CONSTRAINT planning_items_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: accounts accounts_parent_code_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.accounts
    ADD CONSTRAINT accounts_parent_code_fkey FOREIGN KEY (parent_code) REFERENCES ledger.accounts(code);


--
-- Name: journal_entries journal_entries_period_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_entries
    ADD CONSTRAINT journal_entries_period_fkey FOREIGN KEY (period) REFERENCES ledger.fiscal_periods(period);


--
-- Name: journal_entries journal_entries_reversal_of_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_entries
    ADD CONSTRAINT journal_entries_reversal_of_fkey FOREIGN KEY (reversal_of) REFERENCES ledger.journal_entries(id);


--
-- Name: journal_lines journal_lines_account_code_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_lines
    ADD CONSTRAINT journal_lines_account_code_fkey FOREIGN KEY (account_code) REFERENCES ledger.accounts(code);


--
-- Name: journal_lines journal_lines_entry_id_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.journal_lines
    ADD CONSTRAINT journal_lines_entry_id_fkey FOREIGN KEY (entry_id) REFERENCES ledger.journal_entries(id);


--
-- Name: manual_journals manual_journals_posted_entry_id_fkey; Type: FK CONSTRAINT; Schema: ledger; Owner: -
--

ALTER TABLE ONLY ledger.manual_journals
    ADD CONSTRAINT manual_journals_posted_entry_id_fkey FOREIGN KEY (posted_entry_id) REFERENCES ledger.journal_entries(id);


--
-- Name: advance_applications advance_applications_advance_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advance_applications
    ADD CONSTRAINT advance_applications_advance_id_fkey FOREIGN KEY (advance_id) REFERENCES payables.advances(id);


--
-- Name: advance_applications advance_applications_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advance_applications
    ADD CONSTRAINT advance_applications_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: advances advances_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.advances
    ADD CONSTRAINT advances_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: bill_files bill_files_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_files
    ADD CONSTRAINT bill_files_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: bill_lines bill_lines_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_lines
    ADD CONSTRAINT bill_lines_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: bill_taxes bill_taxes_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bill_taxes
    ADD CONSTRAINT bill_taxes_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: bills bills_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.bills
    ADD CONSTRAINT bills_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: debit_notes debit_notes_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.debit_notes
    ADD CONSTRAINT debit_notes_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: debit_notes debit_notes_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.debit_notes
    ADD CONSTRAINT debit_notes_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: goods_received goods_received_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.goods_received
    ADD CONSTRAINT goods_received_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: grn_returns grn_returns_grn_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.grn_returns
    ADD CONSTRAINT grn_returns_grn_id_fkey FOREIGN KEY (grn_id) REFERENCES payables.goods_received(id);


--
-- Name: landed_cost_allocations landed_cost_allocations_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.landed_cost_allocations
    ADD CONSTRAINT landed_cost_allocations_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: payment_run_items payment_run_items_bill_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_run_items
    ADD CONSTRAINT payment_run_items_bill_id_fkey FOREIGN KEY (bill_id) REFERENCES payables.bills(id);


--
-- Name: payment_run_items payment_run_items_run_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_run_items
    ADD CONSTRAINT payment_run_items_run_id_fkey FOREIGN KEY (run_id) REFERENCES payables.payment_runs(id);


--
-- Name: payment_run_items payment_run_items_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.payment_run_items
    ADD CONSTRAINT payment_run_items_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: supplier_files supplier_files_supplier_id_fkey; Type: FK CONSTRAINT; Schema: payables; Owner: -
--

ALTER TABLE ONLY payables.supplier_files
    ADD CONSTRAINT supplier_files_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: access_links access_links_customer_id_fkey; Type: FK CONSTRAINT; Schema: portal; Owner: -
--

ALTER TABLE ONLY portal.access_links
    ADD CONSTRAINT access_links_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: price_changes price_changes_price_list_id_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_changes
    ADD CONSTRAINT price_changes_price_list_id_fkey FOREIGN KEY (price_list_id) REFERENCES pricing.price_lists(id);


--
-- Name: price_list_items price_list_items_price_list_id_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_list_items
    ADD CONSTRAINT price_list_items_price_list_id_fkey FOREIGN KEY (price_list_id) REFERENCES pricing.price_lists(id);


--
-- Name: price_list_items price_list_items_sku_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_list_items
    ADD CONSTRAINT price_list_items_sku_fkey FOREIGN KEY (sku) REFERENCES pricing.products(sku);


--
-- Name: price_list_items price_list_items_tax_code_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_list_items
    ADD CONSTRAINT price_list_items_tax_code_fkey FOREIGN KEY (tax_code) REFERENCES pricing.tax_codes(code);


--
-- Name: price_lists price_lists_customer_id_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.price_lists
    ADD CONSTRAINT price_lists_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: tax_components tax_components_tax_code_fkey; Type: FK CONSTRAINT; Schema: pricing; Owner: -
--

ALTER TABLE ONLY pricing.tax_components
    ADD CONSTRAINT tax_components_tax_code_fkey FOREIGN KEY (tax_code) REFERENCES pricing.tax_codes(code);


--
-- Name: delivery_appointments delivery_appointments_order_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_order_id_fkey FOREIGN KEY (order_id) REFERENCES procurement.orders(id);


--
-- Name: delivery_appointments delivery_appointments_order_line_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.delivery_appointments
    ADD CONSTRAINT delivery_appointments_order_line_id_fkey FOREIGN KEY (order_line_id) REFERENCES procurement.order_lines(id);


--
-- Name: invoice_lines invoice_lines_invoice_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoice_lines
    ADD CONSTRAINT invoice_lines_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES procurement.invoices(id);


--
-- Name: invoice_lines invoice_lines_order_line_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoice_lines
    ADD CONSTRAINT invoice_lines_order_line_id_fkey FOREIGN KEY (order_line_id) REFERENCES procurement.order_lines(id);


--
-- Name: invoices invoices_order_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoices
    ADD CONSTRAINT invoices_order_id_fkey FOREIGN KEY (order_id) REFERENCES procurement.orders(id);


--
-- Name: invoices invoices_supplier_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.invoices
    ADD CONSTRAINT invoices_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: order_lines order_lines_item_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.order_lines
    ADD CONSTRAINT order_lines_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: order_lines order_lines_order_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.order_lines
    ADD CONSTRAINT order_lines_order_id_fkey FOREIGN KEY (order_id) REFERENCES procurement.orders(id);


--
-- Name: order_lines order_lines_requisition_line_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.order_lines
    ADD CONSTRAINT order_lines_requisition_line_id_fkey FOREIGN KEY (requisition_line_id) REFERENCES procurement.requisition_lines(id);


--
-- Name: orders orders_quote_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.orders
    ADD CONSTRAINT orders_quote_id_fkey FOREIGN KEY (quote_id) REFERENCES procurement.quotes(id);


--
-- Name: orders orders_requisition_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.orders
    ADD CONSTRAINT orders_requisition_id_fkey FOREIGN KEY (requisition_id) REFERENCES procurement.requisitions(id);


--
-- Name: orders orders_supplier_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.orders
    ADD CONSTRAINT orders_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: quote_lines quote_lines_quote_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_lines
    ADD CONSTRAINT quote_lines_quote_id_fkey FOREIGN KEY (quote_id) REFERENCES procurement.quotes(id);


--
-- Name: quote_lines quote_lines_requisition_line_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_lines
    ADD CONSTRAINT quote_lines_requisition_line_id_fkey FOREIGN KEY (requisition_line_id) REFERENCES procurement.requisition_lines(id);


--
-- Name: quote_requests quote_requests_awarded_supplier_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_requests
    ADD CONSTRAINT quote_requests_awarded_supplier_fkey FOREIGN KEY (awarded_supplier) REFERENCES payables.suppliers(id);


--
-- Name: quote_requests quote_requests_requisition_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quote_requests
    ADD CONSTRAINT quote_requests_requisition_id_fkey FOREIGN KEY (requisition_id) REFERENCES procurement.requisitions(id);


--
-- Name: quotes quotes_quote_request_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quotes
    ADD CONSTRAINT quotes_quote_request_id_fkey FOREIGN KEY (quote_request_id) REFERENCES procurement.quote_requests(id);


--
-- Name: quotes quotes_supplier_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.quotes
    ADD CONSTRAINT quotes_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: receipt_lines receipt_lines_invoice_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipt_lines
    ADD CONSTRAINT receipt_lines_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES procurement.invoices(id);


--
-- Name: receipt_lines receipt_lines_order_line_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipt_lines
    ADD CONSTRAINT receipt_lines_order_line_id_fkey FOREIGN KEY (order_line_id) REFERENCES procurement.order_lines(id);


--
-- Name: receipt_lines receipt_lines_receipt_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipt_lines
    ADD CONSTRAINT receipt_lines_receipt_id_fkey FOREIGN KEY (receipt_id) REFERENCES procurement.receipts(id);


--
-- Name: receipts receipts_delivery_appointment_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipts
    ADD CONSTRAINT receipts_delivery_appointment_id_fkey FOREIGN KEY (delivery_appointment_id) REFERENCES procurement.delivery_appointments(id);


--
-- Name: receipts receipts_order_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.receipts
    ADD CONSTRAINT receipts_order_id_fkey FOREIGN KEY (order_id) REFERENCES procurement.orders(id);


--
-- Name: requisition_lines requisition_lines_item_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisition_lines
    ADD CONSTRAINT requisition_lines_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: requisition_lines requisition_lines_requisition_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.requisition_lines
    ADD CONSTRAINT requisition_lines_requisition_id_fkey FOREIGN KEY (requisition_id) REFERENCES procurement.requisitions(id);


--
-- Name: supplier_profiles supplier_profiles_supplier_id_fkey; Type: FK CONSTRAINT; Schema: procurement; Owner: -
--

ALTER TABLE ONLY procurement.supplier_profiles
    ADD CONSTRAINT supplier_profiles_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: boq_lines boq_lines_boq_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.boq_lines
    ADD CONSTRAINT boq_lines_boq_id_fkey FOREIGN KEY (boq_id) REFERENCES production.boqs(id);


--
-- Name: boq_lines boq_lines_item_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.boq_lines
    ADD CONSTRAINT boq_lines_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: mill_logs mill_logs_item_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.mill_logs
    ADD CONSTRAINT mill_logs_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: order_demands order_demands_order_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.order_demands
    ADD CONSTRAINT order_demands_order_id_fkey FOREIGN KEY (order_id) REFERENCES production.orders(id);


--
-- Name: order_materials order_materials_item_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.order_materials
    ADD CONSTRAINT order_materials_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: order_materials order_materials_order_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.order_materials
    ADD CONSTRAINT order_materials_order_id_fkey FOREIGN KEY (order_id) REFERENCES production.orders(id);


--
-- Name: orders orders_boq_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.orders
    ADD CONSTRAINT orders_boq_id_fkey FOREIGN KEY (boq_id) REFERENCES production.boqs(id);


--
-- Name: orders orders_item_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.orders
    ADD CONSTRAINT orders_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: transactions transactions_order_id_fkey; Type: FK CONSTRAINT; Schema: production; Owner: -
--

ALTER TABLE ONLY production.transactions
    ADD CONSTRAINT transactions_order_id_fkey FOREIGN KEY (order_id) REFERENCES production.orders(id);


--
-- Name: feedback feedback_result_id_fkey; Type: FK CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.feedback
    ADD CONSTRAINT feedback_result_id_fkey FOREIGN KEY (result_id) REFERENCES quality.results(id);


--
-- Name: feedback feedback_sample_id_fkey; Type: FK CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.feedback
    ADD CONSTRAINT feedback_sample_id_fkey FOREIGN KEY (sample_id) REFERENCES quality.samples(id);


--
-- Name: releases releases_sample_id_fkey; Type: FK CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.releases
    ADD CONSTRAINT releases_sample_id_fkey FOREIGN KEY (sample_id) REFERENCES quality.samples(id);


--
-- Name: results results_sample_id_fkey; Type: FK CONSTRAINT; Schema: quality; Owner: -
--

ALTER TABLE ONLY quality.results
    ADD CONSTRAINT results_sample_id_fkey FOREIGN KEY (sample_id) REFERENCES quality.samples(id);


--
-- Name: allocations allocations_batch_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocations
    ADD CONSTRAINT allocations_batch_id_fkey FOREIGN KEY (batch_id) REFERENCES receivables.allocation_batches(id);


--
-- Name: allocations allocations_invoice_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocations
    ADD CONSTRAINT allocations_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: allocations allocations_receipt_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocations
    ADD CONSTRAINT allocations_receipt_id_fkey FOREIGN KEY (receipt_id) REFERENCES receivables.receipts(id);


--
-- Name: allocations allocations_source_receipt_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.allocations
    ADD CONSTRAINT allocations_source_receipt_id_fkey FOREIGN KEY (source_receipt_id) REFERENCES receivables.receipts(id);


--
-- Name: credit_notes credit_notes_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.credit_notes
    ADD CONSTRAINT credit_notes_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: credit_notes credit_notes_invoice_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.credit_notes
    ADD CONSTRAINT credit_notes_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: rebate_agreements rebate_agreements_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebate_agreements
    ADD CONSTRAINT rebate_agreements_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: rebates rebates_agreement_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebates
    ADD CONSTRAINT rebates_agreement_id_fkey FOREIGN KEY (agreement_id) REFERENCES receivables.rebate_agreements(id);


--
-- Name: rebates rebates_credit_note_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebates
    ADD CONSTRAINT rebates_credit_note_id_fkey FOREIGN KEY (credit_note_id) REFERENCES receivables.credit_notes(id);


--
-- Name: rebates rebates_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.rebates
    ADD CONSTRAINT rebates_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: receipts receipts_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.receipts
    ADD CONSTRAINT receipts_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: refunds refunds_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.refunds
    ADD CONSTRAINT refunds_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: write_offs write_offs_customer_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.write_offs
    ADD CONSTRAINT write_offs_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: write_offs write_offs_invoice_id_fkey; Type: FK CONSTRAINT; Schema: receivables; Owner: -
--

ALTER TABLE ONLY receivables.write_offs
    ADD CONSTRAINT write_offs_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES billing.invoices(id);


--
-- Name: activities activities_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.activities
    ADD CONSTRAINT activities_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: activity_attachments activity_attachments_activity_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.activity_attachments
    ADD CONSTRAINT activity_attachments_activity_id_fkey FOREIGN KEY (activity_id) REFERENCES sales.activities(id);


--
-- Name: application_files application_files_application_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.application_files
    ADD CONSTRAINT application_files_application_id_fkey FOREIGN KEY (application_id) REFERENCES sales.applications(id) ON DELETE CASCADE;


--
-- Name: applications applications_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.applications
    ADD CONSTRAINT applications_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: assignments assignments_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.assignments
    ADD CONSTRAINT assignments_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: claim_photos claim_photos_claim_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claim_photos
    ADD CONSTRAINT claim_photos_claim_id_fkey FOREIGN KEY (claim_id) REFERENCES sales.claims(id) ON DELETE CASCADE;


--
-- Name: claims claims_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claims
    ADD CONSTRAINT claims_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id);


--
-- Name: claims claims_slip_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.claims
    ADD CONSTRAINT claims_slip_id_fkey FOREIGN KEY (slip_id) REFERENCES sales.loading_slips(id);


--
-- Name: delivery_sites delivery_sites_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.delivery_sites
    ADD CONSTRAINT delivery_sites_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: distributor_expenses distributor_expenses_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_expenses
    ADD CONSTRAINT distributor_expenses_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: distributor_settings distributor_settings_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_settings
    ADD CONSTRAINT distributor_settings_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: distributor_stock distributor_stock_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_stock
    ADD CONSTRAINT distributor_stock_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: distributor_users distributor_users_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.distributor_users
    ADD CONSTRAINT distributor_users_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: loading_slips loading_slips_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id);


--
-- Name: loading_slips loading_slips_site_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_site_id_fkey FOREIGN KEY (site_id) REFERENCES sales.delivery_sites(id);


--
-- Name: loading_slips loading_slips_truck_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.loading_slips
    ADD CONSTRAINT loading_slips_truck_id_fkey FOREIGN KEY (truck_id) REFERENCES sales.trucks(id);


--
-- Name: order_events order_events_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_events
    ADD CONSTRAINT order_events_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id) ON DELETE CASCADE;


--
-- Name: order_lines order_lines_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_lines
    ADD CONSTRAINT order_lines_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id) ON DELETE CASCADE;


--
-- Name: order_load_days order_load_days_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_load_days
    ADD CONSTRAINT order_load_days_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id) ON DELETE CASCADE;


--
-- Name: order_load_sites order_load_sites_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_load_sites
    ADD CONSTRAINT order_load_sites_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id) ON DELETE CASCADE;


--
-- Name: order_load_sites order_load_sites_site_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_load_sites
    ADD CONSTRAINT order_load_sites_site_id_fkey FOREIGN KEY (site_id) REFERENCES sales.delivery_sites(id);


--
-- Name: order_trucks order_trucks_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_trucks
    ADD CONSTRAINT order_trucks_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id);


--
-- Name: order_trucks order_trucks_sku_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_trucks
    ADD CONSTRAINT order_trucks_sku_fkey FOREIGN KEY (sku) REFERENCES pricing.products(sku);


--
-- Name: order_trucks order_trucks_truck_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.order_trucks
    ADD CONSTRAINT order_trucks_truck_id_fkey FOREIGN KEY (truck_id) REFERENCES sales.trucks(id);


--
-- Name: orders orders_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.orders
    ADD CONSTRAINT orders_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: orders orders_site_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.orders
    ADD CONSTRAINT orders_site_id_fkey FOREIGN KEY (site_id) REFERENCES sales.delivery_sites(id);


--
-- Name: orders orders_special_price_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.orders
    ADD CONSTRAINT orders_special_price_id_fkey FOREIGN KEY (special_price_id) REFERENCES sales.price_requests(id);


--
-- Name: payment_notice_files payment_notice_files_notice_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notice_files
    ADD CONSTRAINT payment_notice_files_notice_id_fkey FOREIGN KEY (notice_id) REFERENCES sales.payment_notices(id) ON DELETE CASCADE;


--
-- Name: payment_notices payment_notices_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notices
    ADD CONSTRAINT payment_notices_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id);


--
-- Name: payment_notices payment_notices_receipt_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.payment_notices
    ADD CONSTRAINT payment_notices_receipt_id_fkey FOREIGN KEY (receipt_id) REFERENCES receivables.receipts(id);


--
-- Name: portal_preferences portal_preferences_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.portal_preferences
    ADD CONSTRAINT portal_preferences_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: price_requests price_requests_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.price_requests
    ADD CONSTRAINT price_requests_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.orders(id);


--
-- Name: prospects prospects_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.prospects
    ADD CONSTRAINT prospects_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: registration_files registration_files_registration_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.registration_files
    ADD CONSTRAINT registration_files_registration_id_fkey FOREIGN KEY (registration_id) REFERENCES sales.registrations(id) ON DELETE CASCADE;


--
-- Name: registrations registrations_application_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.registrations
    ADD CONSTRAINT registrations_application_id_fkey FOREIGN KEY (application_id) REFERENCES sales.applications(id);


--
-- Name: retailer_accounts retailer_accounts_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_accounts
    ADD CONSTRAINT retailer_accounts_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_allocations retailer_allocations_invoice_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_allocations
    ADD CONSTRAINT retailer_allocations_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES sales.retailer_invoices(id);


--
-- Name: retailer_allocations retailer_allocations_payment_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_allocations
    ADD CONSTRAINT retailer_allocations_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES sales.retailer_payments(id);


--
-- Name: retailer_billing_requests retailer_billing_requests_account_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_account_id_fkey FOREIGN KEY (account_id) REFERENCES sales.retailer_accounts(id);


--
-- Name: retailer_billing_requests retailer_billing_requests_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_billing_requests retailer_billing_requests_invoice_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES sales.retailer_invoices(id);


--
-- Name: retailer_billing_requests retailer_billing_requests_payment_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_requests
    ADD CONSTRAINT retailer_billing_requests_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES sales.retailer_payments(id);


--
-- Name: retailer_billing_settings retailer_billing_settings_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_billing_settings
    ADD CONSTRAINT retailer_billing_settings_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_invoices retailer_invoices_account_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_account_id_fkey FOREIGN KEY (account_id) REFERENCES sales.retailer_accounts(id);


--
-- Name: retailer_invoices retailer_invoices_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_invoices retailer_invoices_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_invoices
    ADD CONSTRAINT retailer_invoices_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.retailer_orders(id);


--
-- Name: retailer_order_lines retailer_order_lines_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_order_lines
    ADD CONSTRAINT retailer_order_lines_order_id_fkey FOREIGN KEY (order_id) REFERENCES sales.retailer_orders(id) ON DELETE CASCADE;


--
-- Name: retailer_orders retailer_orders_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_orders
    ADD CONSTRAINT retailer_orders_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_payment_files retailer_payment_files_payment_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payment_files
    ADD CONSTRAINT retailer_payment_files_payment_id_fkey FOREIGN KEY (payment_id) REFERENCES sales.retailer_payments(id);


--
-- Name: retailer_payments retailer_payments_account_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_account_id_fkey FOREIGN KEY (account_id) REFERENCES sales.retailer_accounts(id);


--
-- Name: retailer_payments retailer_payments_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: retailer_payments retailer_payments_invoice_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.retailer_payments
    ADD CONSTRAINT retailer_payments_invoice_id_fkey FOREIGN KEY (invoice_id) REFERENCES sales.retailer_invoices(id);


--
-- Name: stock_moves stock_moves_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stock_moves
    ADD CONSTRAINT stock_moves_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: stock_moves stock_moves_retailer_order_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.stock_moves
    ADD CONSTRAINT stock_moves_retailer_order_id_fkey FOREIGN KEY (retailer_order_id) REFERENCES sales.retailer_orders(id);


--
-- Name: trucks trucks_customer_id_fkey; Type: FK CONSTRAINT; Schema: sales; Owner: -
--

ALTER TABLE ONLY sales.trucks
    ADD CONSTRAINT trucks_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: discharges discharges_item_id_fkey; Type: FK CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.discharges
    ADD CONSTRAINT discharges_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: discharges discharges_supplier_id_fkey; Type: FK CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.discharges
    ADD CONSTRAINT discharges_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: loads loads_discharge_id_fkey; Type: FK CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.loads
    ADD CONSTRAINT loads_discharge_id_fkey FOREIGN KEY (discharge_id) REFERENCES supply.discharges(id);


--
-- Name: loads loads_ticket_id_fkey; Type: FK CONSTRAINT; Schema: supply; Owner: -
--

ALTER TABLE ONLY supply.loads
    ADD CONSTRAINT loads_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES weighbridge.tickets(id);


--
-- Name: alerts alerts_customer_id_fkey; Type: FK CONSTRAINT; Schema: wallets; Owner: -
--

ALTER TABLE ONLY wallets.alerts
    ADD CONSTRAINT alerts_customer_id_fkey FOREIGN KEY (customer_id) REFERENCES customers.customers(id);


--
-- Name: gate_passes gate_passes_delivery_appointment_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gate_passes
    ADD CONSTRAINT gate_passes_delivery_appointment_id_fkey FOREIGN KEY (delivery_appointment_id) REFERENCES procurement.delivery_appointments(id);


--
-- Name: gate_passes gate_passes_slip_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.gate_passes
    ADD CONSTRAINT gate_passes_slip_id_fkey FOREIGN KEY (slip_id) REFERENCES sales.loading_slips(id);


--
-- Name: scale_submissions scale_submissions_scale_id_source_ticket_no_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_submissions
    ADD CONSTRAINT scale_submissions_scale_id_source_ticket_no_fkey FOREIGN KEY (scale_id, source_ticket_no) REFERENCES weighbridge.scale_tickets(scale_id, source_ticket_no);


--
-- Name: scale_submissions scale_submissions_ticket_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_submissions
    ADD CONSTRAINT scale_submissions_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES weighbridge.tickets(id);


--
-- Name: scale_tickets scale_tickets_scale_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_tickets
    ADD CONSTRAINT scale_tickets_scale_id_fkey FOREIGN KEY (scale_id) REFERENCES weighbridge.scales(scale_id);


--
-- Name: scale_tickets scale_tickets_ticket_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.scale_tickets
    ADD CONSTRAINT scale_tickets_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES weighbridge.tickets(id);


--
-- Name: ticket_logs ticket_logs_ticket_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.ticket_logs
    ADD CONSTRAINT ticket_logs_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES weighbridge.tickets(id);


--
-- Name: ticket_photos ticket_photos_ticket_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.ticket_photos
    ADD CONSTRAINT ticket_photos_ticket_id_fkey FOREIGN KEY (ticket_id) REFERENCES weighbridge.tickets(id);


--
-- Name: tickets tickets_appointment_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_appointment_id_fkey FOREIGN KEY (appointment_id) REFERENCES fleet.appointments(id);


--
-- Name: tickets tickets_delivery_appointment_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_delivery_appointment_id_fkey FOREIGN KEY (delivery_appointment_id) REFERENCES procurement.delivery_appointments(id);


--
-- Name: tickets tickets_gate_pass_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_gate_pass_id_fkey FOREIGN KEY (gate_pass_id) REFERENCES weighbridge.gate_passes(id);


--
-- Name: tickets tickets_item_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_item_id_fkey FOREIGN KEY (item_id) REFERENCES inventory.items(id);


--
-- Name: tickets tickets_slip_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_slip_id_fkey FOREIGN KEY (slip_id) REFERENCES sales.loading_slips(id);


--
-- Name: tickets tickets_supplier_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_supplier_id_fkey FOREIGN KEY (supplier_id) REFERENCES payables.suppliers(id);


--
-- Name: tickets tickets_vehicle_id_fkey; Type: FK CONSTRAINT; Schema: weighbridge; Owner: -
--

ALTER TABLE ONLY weighbridge.tickets
    ADD CONSTRAINT tickets_vehicle_id_fkey FOREIGN KEY (vehicle_id) REFERENCES fleet.vehicles(id);


--
-- PostgreSQL database dump complete
--

\unrestrict 4eAYFG84PpxxJs0qyAVbC0E9Zlfg8c7AXxJNj4HruESPbaNX3XoNPYmJ1Bm5GrF

