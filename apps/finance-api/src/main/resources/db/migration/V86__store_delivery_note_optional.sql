-- A store delivery no longer needs a delivery note ("Mark as delivered" makes it optional). V83 was edited to drop the
-- rule, but databases where V83 already ran still have it, so drop it here by what it says, whatever it was named.
DO $$
DECLARE c record;
BEGIN
  FOR c IN SELECT conname FROM pg_constraint
           WHERE conrelid = 'procurement.receipts'::regclass AND contype = 'c'
             AND pg_get_constraintdef(oid) ILIKE '%delivery_note IS NOT NULL%'
  LOOP
    EXECUTE format('ALTER TABLE procurement.receipts DROP CONSTRAINT %I', c.conname);
  END LOOP;
END $$;
