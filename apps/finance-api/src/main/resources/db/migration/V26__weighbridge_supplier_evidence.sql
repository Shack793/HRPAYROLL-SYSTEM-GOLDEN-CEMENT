ALTER TABLE sales.weighbridge_trips
 ADD COLUMN supplier_waybill_ref text,
 ADD COLUMN supplier_net_kg numeric(14,3) CHECK(supplier_net_kg > 0);
