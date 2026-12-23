-- Approved orders now keep a pro-forma (the only invoice is made as each truck leaves the plant).
-- Clear the stored stage so every order PDF reprints once as a pro-forma; earlier versions stay in documents.
UPDATE sales.orders SET order_pdf_stage = NULL WHERE order_pdf_stage IS NOT NULL;
