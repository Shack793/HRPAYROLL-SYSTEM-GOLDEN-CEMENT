-- Gate eligibility excludes a truck's earlier completed visits; daily history includes overnight exits.
CREATE INDEX ix_gate_vehicle_departed ON weighbridge.gate_passes(vehicle_key,exited_at DESC) WHERE exited_at IS NOT NULL;
CREATE INDEX ix_gate_exited ON weighbridge.gate_passes(exited_at) WHERE exited_at IS NOT NULL;
