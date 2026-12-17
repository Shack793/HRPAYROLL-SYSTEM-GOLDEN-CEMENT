-- The loading bay marks each truck loaded by hand. Who marked it is kept on the slip, so the bay and the order show it.
ALTER TABLE sales.loading_slips ADD COLUMN loaded_by_name text;
