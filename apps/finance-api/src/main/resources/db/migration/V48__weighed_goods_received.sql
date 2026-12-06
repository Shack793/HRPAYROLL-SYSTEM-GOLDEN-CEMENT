-- Raw material weighed in at the weighbridge becomes a goods received note on its own (GRN-<ticket no>), with the
-- supplier and the tonnes, so the supplier's bill is matched against what was actually weighed. It is valued when the
-- bill arrives (no accrual until then). A voided ticket voids its note.
ALTER TABLE payables.goods_received
  ADD COLUMN ticket_no   text,
  ADD COLUMN voided_at   timestamptz,
  ADD COLUMN void_reason text;

CREATE UNIQUE INDEX ux_goods_received_ticket ON payables.goods_received (ticket_no) WHERE ticket_no IS NOT NULL;
