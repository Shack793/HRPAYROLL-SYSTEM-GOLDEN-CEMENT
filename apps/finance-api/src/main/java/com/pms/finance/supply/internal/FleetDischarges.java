package com.pms.finance.supply.internal;

import com.pms.finance.fleet.BulkDischarges;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/** The discharges still taking loads, for booking company trucks to collect them; and a vessel's discharge opened by a bulk booking. */
@Component
@Transactional(readOnly = true)
class FleetDischarges implements BulkDischarges {

    private static final String SELECT = """
            SELECT d.id, d.discharge_no, d.supplier_id, d.supplier_name, i.code AS item_code, i.name AS item_name, d.source, d.expected_tonnes,
                   coalesce((SELECT round(sum(coalesce(t.received_kg, t.net_kg)) / 1000, 3) FROM supply.loads x
                             JOIN weighbridge.tickets t ON t.id = x.ticket_id WHERE x.discharge_id = d.id AND t.voided_at IS NULL), 0) AS received_tonnes,
                   d.status
            FROM supply.discharges d JOIN inventory.items i ON i.id = d.item_id
            WHERE d.status IN ('OPEN','ON_HOLD')
            """;

    private final JdbcClient jdbc;
    private final Discharges discharges;

    FleetDischarges(JdbcClient jdbc, Discharges discharges) {
        this.jdbc = jdbc;
        this.discharges = discharges;
    }

    @Override
    public List<Discharge> open() {
        return jdbc.sql(SELECT + " ORDER BY d.starts_on DESC, d.discharge_no DESC").query(Discharge.class).list();
    }

    @Override
    public Optional<Discharge> openDischarge(UUID id) {
        return jdbc.sql(SELECT + " AND d.id = :id").param("id", id).query(Discharge.class).optional();
    }

    @Override
    public Optional<String> status(UUID id) {
        return jdbc.sql("SELECT status FROM supply.discharges WHERE id = :id").param("id", id).query(String.class).optional();
    }

    @Override
    @Transactional
    public Discharge create(NewDischarge in) {
        NewDischarge n = in == null ? new NewDischarge(null, null, null, null, null, null, null, null, null) : in;
        Discharges.DischargeView d = discharges.open(new Discharges.DischargeInput(n.itemCode(), n.supplierId(), null, null, n.expectedTonnes(),
                null, n.arrivedOn(), null, n.note(), null, n.vesselName(), n.voyageNo(), n.billOfLading(), n.portBerth(), n.arrivedOn()));
        return openDischarge(d.id()).orElseThrow();
    }
}
