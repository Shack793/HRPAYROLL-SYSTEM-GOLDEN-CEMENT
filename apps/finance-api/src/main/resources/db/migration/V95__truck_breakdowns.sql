-- A distributor's truck that breaks down inside the plant before it is loaded: the gate marks its visit as broken down,
-- and the loading slip goes back to the distributor for another truck. The broken-down truck's gate pass stays as the
-- record and no longer holds the slip, so the replacement truck comes in on the same slip.
ALTER TABLE weighbridge.gate_passes
  ADD COLUMN broke_down_at    timestamptz,
  ADD COLUMN broke_down_by    text,
  ADD COLUMN broke_down_name  text,
  ADD COLUMN breakdown_reason text;

DROP INDEX weighbridge.ux_gate_slip;
CREATE UNIQUE INDEX ux_gate_slip ON weighbridge.gate_passes (slip_id) WHERE slip_id IS NOT NULL AND broke_down_at IS NULL;

-- The entry on a gate pass stays as written, and so does a breakdown once recorded. A truck still on site that the
-- weighbridge weighed on another of its own slips still takes its pass along to that slip (V62).
CREATE OR REPLACE FUNCTION weighbridge.guard_pass() RETURNS trigger LANGUAGE plpgsql AS $$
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

-- After the truck has left the plant with the cement (billed, the distributor's): the distributor reports a breakdown on
-- the road and the truck that took the load on. Nothing about money or stock changes.
ALTER TABLE sales.loading_slips
  ADD COLUMN road_breakdown_at   timestamptz,
  ADD COLUMN road_breakdown_note text,
  ADD COLUMN road_breakdown_reg  text,
  ADD COLUMN road_breakdown_by   text,
  ADD COLUMN road_breakdown_name text;
