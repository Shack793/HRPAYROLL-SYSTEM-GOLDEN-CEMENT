package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.sales.LoadingApi;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The loading bay: the day's cement trucks by loading point (bags) and the bulk spouts, each with its
 * weighbridge ticket. Packing confirms the bags put on a truck that has been weighed in; the truck then
 * goes to the weigh-out.
 */
@Service
@Transactional
public class LoadingBay {

    private final JdbcClient jdbc;
    private final LoadingApi loading;
    private final SettingsService settings;
    private final AuditService audit;
    private final FinanceClock clock;
    private final OperationsAccess access;

    LoadingBay(JdbcClient jdbc, LoadingApi loading, SettingsService settings, AuditService audit, FinanceClock clock, OperationsAccess access) {
        this.jdbc = jdbc;
        this.loading = loading;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> board(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        List<LoadingApi.Slip> slips = loading.expected(d);
        Map<UUID, Map<String, Object>> tickets = new LinkedHashMap<>();
        if (!slips.isEmpty()) {
            jdbc.sql("""
                    SELECT DISTINCT ON (slip_id) slip_id, ticket_no, outcome AS status, source, tare_kg AS first_kg, gross_kg, weighed_at AS first_at,
                           outcome_note AS hold_reason FROM weighbridge.tickets
                    WHERE slip_id IN (:ids) AND voided_at IS NULL ORDER BY slip_id, weighed_at DESC
                    """).param("ids", slips.stream().map(LoadingApi.Slip::id).toList()).query().listOfRows()
                    .forEach(r -> tickets.put((UUID) r.get("slip_id"), r));
        }
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (int p = 1; p <= points; p++) {
            lanes.add(lane(p, "Loading point " + p, slips, tickets));
        }
        lanes.add(lane(null, "Bulk spouts", slips, tickets));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d);
        out.put("lanes", lanes);
        out.put("weighbridgeDispatch", settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH));
        return out;
    }

    private Map<String, Object> lane(Integer point, String label, List<LoadingApi.Slip> slips, Map<UUID, Map<String, Object>> tickets) {
        List<Map<String, Object>> trucks = new ArrayList<>();
        for (LoadingApi.Slip s : slips) {
            boolean here = point == null ? !s.bagged() || s.loadingPoint() == null : s.bagged() && point.equals(s.loadingPoint());
            if (!here) {
                continue;
            }
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("slip", s);
            t.put("ticket", tickets.get(s.id()));
            trucks.add(t);
        }
        Map<String, Object> lane = new LinkedHashMap<>();
        lane.put("point", point);
        lane.put("label", label);
        lane.put("trucks", trucks);
        return lane;
    }

    /** Packing confirms the bags on a truck that is weighed in; fewer than the slip if short, never more. */
    public LoadingApi.Slip confirm(UUID slipId, BigDecimal bags) {
        access.require(Permission.FINISHED_GOODS_MANAGE, "confirm what was loaded");
        LoadingApi.Slip s = loading.slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        if ("LOADED".equals(s.status())) {
            return s;
        }
        if (!"WEIGHED_IN".equals(s.status())) {
            throw new BusinessRuleException("NOT_ON_BAY", s.vehicleReg() + " (slip " + s.slipNo() + ") is " + Tickets.label(s.status())
                    + ": a truck is loaded after it is weighed in empty.");
        }
        BigDecimal count = null;
        if (s.bagged()) {
            count = bags != null ? bags : s.quantity();
            if (count.signum() <= 0 || count.stripTrailingZeros().scale() > 0 || count.compareTo(s.quantity()) > 0) {
                throw new BusinessRuleException("BAD_BAGS", "Enter the whole bags put on the truck, up to the " + Amounts.quantityText(s.quantity())
                        + " on the slip.");
            }
        }
        LoadingApi.Slip after = loading.loaded(s.slipNo(), count);
        audit.record("loading_bay.loaded", "loading_slip", slipId, Map.of("status", s.status()),
                Map.of("status", after.status(), "bags", String.valueOf(count), "at", OffsetDateTime.now().toString()));
        return after;
    }
}
