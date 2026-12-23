-- Phase 4, item 14: cost of sales at the weighted average cost of finished cement.
-- One row per product on each invoice (SALE) and per return taken back into the store (RETURN). With the production
-- reports, these rows give the cement on hand and its value, so the average cost of a tonne at any moment. The standard
-- cost in force is kept beside it for the variance report, and the rows feed profit per bag and per tonne (item 15).
CREATE TABLE costing.cogs_lines (
  id                      uuid          PRIMARY KEY,
  kind                    text          NOT NULL CHECK (kind IN ('SALE','RETURN')),
  on_date                 date          NOT NULL,
  invoice_id              uuid          NOT NULL,
  invoice_no              text,
  customer_id             uuid          NOT NULL,
  credit_note_id          uuid,
  sku                     text          NOT NULL,
  tonnes                  numeric(14,3) NOT NULL CHECK (tonnes > 0),
  quantity                numeric(14,3),
  uom                     text,
  cost_per_tonne          numeric(14,4) NOT NULL CHECK (cost_per_tonne >= 0),
  standard_cost_per_tonne numeric(14,2),
  amount                  numeric(16,2) NOT NULL CHECK (amount >= 0),
  method                  text          NOT NULL CHECK (method IN ('WEIGHTED_AVERAGE','STANDARD','INVOICE')),
  entry_id                uuid,
  reversed                boolean       NOT NULL DEFAULT false,
  created_at              timestamptz   NOT NULL DEFAULT now(),
  CHECK (kind <> 'RETURN' OR credit_note_id IS NOT NULL)
);
CREATE INDEX ix_cogs_lines_sku ON costing.cogs_lines (sku) WHERE NOT reversed;
CREATE INDEX ix_cogs_lines_invoice ON costing.cogs_lines (invoice_id);
CREATE INDEX ix_cogs_lines_date ON costing.cogs_lines (on_date);

-- Cost of sales already posted at the standard cost, one row per product per invoice.
INSERT INTO costing.cogs_lines (id, kind, on_date, invoice_id, invoice_no, customer_id, sku, tonnes, quantity, uom, cost_per_tonne,
                                standard_cost_per_tonne, amount, method, entry_id, reversed)
SELECT gen_random_uuid(), 'SALE', i.invoice_date, cp.invoice_id, cp.invoice_no, cp.customer_id, l.sku, sum(l.tonnes), sum(l.quantity),
       min(l.uom), sc.cost_per_tonne, sc.cost_per_tonne, round(sum(l.tonnes) * sc.cost_per_tonne, 2), 'STANDARD', cp.entry_id,
       cp.reversed_entry_id IS NOT NULL
FROM costing.cogs_postings cp
JOIN billing.invoices i ON i.id = cp.invoice_id
JOIN billing.invoice_lines l ON l.invoice_id = cp.invoice_id AND l.tonnes > 0
JOIN pricing.products p ON p.sku = l.sku AND p.category LIKE 'CEMENT%'
JOIN LATERAL (SELECT s.cost_per_tonne FROM costing.standard_costs s
              WHERE s.sku = l.sku AND s.period <= to_char(i.invoice_date, 'YYYY-MM') ORDER BY s.period DESC LIMIT 1) sc ON true
WHERE cp.entry_id IS NOT NULL
GROUP BY cp.invoice_id, cp.invoice_no, i.invoice_date, cp.customer_id, l.sku, sc.cost_per_tonne, cp.entry_id, cp.reversed_entry_id;
