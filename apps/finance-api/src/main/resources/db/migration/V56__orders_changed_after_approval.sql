-- An approved order changed afterwards goes back to the sales manager, who sees what changed against what they approved.
-- The order as approved is kept from its first change until the manager approves or rejects it, or it is cancelled.
ALTER TABLE sales.orders
  ADD COLUMN approved_snapshot jsonb,
  ADD COLUMN amended_at timestamptz,
  ADD COLUMN amended_name text;
