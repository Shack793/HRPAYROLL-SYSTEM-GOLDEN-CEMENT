-- A supplier's own withholding rate, set by the finance manager where the rate for its withholding type does not fit.
-- Blank: the type's rate from the tax settings applies. A valid GRA exemption still means nothing is withheld.
ALTER TABLE payables.suppliers
  ADD COLUMN wht_rate_override numeric(5,2) CHECK (wht_rate_override IS NULL OR wht_rate_override BETWEEN 0 AND 30);

-- Imported raw material under a GRA import relief licence (VAT Act 2025, Third Schedule): no VAT, NHIL or GETFund. A bill
-- line with this code carries no input tax, and the bill records the licence number it relies on.
INSERT INTO pricing.tax_codes (code, name, description) VALUES
  ('RELIEF', 'Import relief (0%)', 'Imports under a GRA import relief licence (VAT Act 2025, Third Schedule): no VAT, NHIL or GETFund. The bill records the licence number.')
ON CONFLICT (code) DO NOTHING;

ALTER TABLE payables.bills
  ADD COLUMN relief_licence_no text CHECK (relief_licence_no IS NULL OR length(relief_licence_no) BETWEEN 3 AND 60);
