-- Refresh stored order PDFs once to their current approval stage, retaining historic document versions.
ALTER TABLE sales.orders ADD COLUMN order_pdf_stage varchar(16);
