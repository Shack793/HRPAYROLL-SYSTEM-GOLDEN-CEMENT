-- A truck marked loaded by hand, before the weighbridge was in use, left at its slip's planned weight, and billing stored
-- that plan as if it had been weighed. Clear it so invoices say "Not weighed" for those trucks. Only display reads it:
-- invoice quantities and amounts are unchanged.
UPDATE billing.billable_items b
   SET net_kg = NULL
  FROM sales.loading_slips l
 WHERE b.source_module = 'sales' AND b.source_type = 'LOADING_SLIP' AND b.source_ref = l.slip_no
   AND l.gross_kg IS NULL AND b.net_kg IS NOT NULL;
