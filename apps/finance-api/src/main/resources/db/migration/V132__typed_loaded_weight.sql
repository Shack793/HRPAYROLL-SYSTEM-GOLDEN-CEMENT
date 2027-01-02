-- Manual entry at the exit bridge: the loaded weight of a cement truck is typed, prefilled with what it should weigh
-- (its empty weight plus the load). The ticket keeps what was expected and how far the typed weight is from it; past the
-- tolerance (OPS_GROSS_TOLERANCE_KG, 100 kg by default) the operator gives a reason and the supervisor reviews it.
ALTER TABLE weighbridge.tickets
    ADD COLUMN expected_gross_kg   numeric(12,1),
    ADD COLUMN gross_difference_kg numeric(12,1),
    ADD COLUMN gross_reason        text,
    ADD COLUMN gross_note          text;

ALTER TABLE weighbridge.tickets
    ADD CONSTRAINT tickets_gross_reason_check
        CHECK (gross_reason IS NULL OR gross_reason IN ('BAGS_SHORT', 'EXTRA_BAGS', 'BAG_WEIGHT', 'SCALE', 'OTHER'));

CREATE INDEX tickets_gross_off_idx ON weighbridge.tickets (weighed_at) WHERE gross_reason IS NOT NULL;
