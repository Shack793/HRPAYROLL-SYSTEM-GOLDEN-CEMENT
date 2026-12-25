package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.Amounts;
import com.pms.finance.inventory.LoadingPhotosApi;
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
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The loading bay: the day's cement trucks by loading point (bags) and the bulk spouts, each with its weighbridge
 * ticket and gate pass. The bay marks each truck loaded by hand, with the bags put on it. With the weighbridge
 * dispatching, a truck is loaded after its empty weigh-in, its loaded weight follows from the bags and the exit bridge
 * logs it. Without it, a truck is loaded once the gate has let it in, and the gate bills it as it lets it out. Until
 * then the count can be corrected, or the loading undone.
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
    private final LoadingPhotosApi photos;

    LoadingBay(JdbcClient jdbc, LoadingApi loading, SettingsService settings, AuditService audit, FinanceClock clock, OperationsAccess access,
               LoadingPhotosApi photos) {
        this.jdbc = jdbc;
        this.loading = loading;
        this.settings = settings;
        this.audit = audit;
        this.clock = clock;
        this.access = access;
        this.photos = photos;
    }

    @Transactional(readOnly = true)
    public Map<String, Object> board(LocalDate day) {
        LocalDate d = day != null ? day : clock.today();
        List<LoadingApi.Slip> slips = loading.expected(d);
        Map<UUID, Map<String, Object>> tickets = new LinkedHashMap<>();
        Map<UUID, Map<String, Object>> passes = new LinkedHashMap<>();
        if (!slips.isEmpty()) {
            jdbc.sql("""
                    SELECT DISTINCT ON (slip_id) slip_id, pass_no, status, entered_at, exited_at FROM weighbridge.gate_passes
                    WHERE slip_id IN (:ids) AND broke_down_at IS NULL ORDER BY slip_id, entered_at DESC
                    """).param("ids", slips.stream().map(LoadingApi.Slip::id).toList()).query().listOfRows()
                    .forEach(r -> passes.put((UUID) r.remove("slip_id"), r));
            jdbc.sql("""
                    SELECT DISTINCT ON (slip_id) slip_id, ticket_no, outcome AS status, source, tare_kg AS first_kg, gross_kg, weighed_at AS first_at,
                           outcome_note AS hold_reason, bay_gross_kg FROM weighbridge.tickets
                    WHERE slip_id IN (:ids) AND voided_at IS NULL ORDER BY slip_id, weighed_at DESC
                    """).param("ids", slips.stream().map(LoadingApi.Slip::id).toList()).query().listOfRows()
                    .forEach(r -> tickets.put((UUID) r.get("slip_id"), r));
        }
        boolean weighbridge = settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH);
        int points = settings.integer(SettingKey.SALES_LOADING_POINTS);
        List<Map<String, Object>> lanes = new ArrayList<>();
        for (int p = 1; p <= points; p++) {
            lanes.add(lane(p, "Loading point " + p, slips, tickets, passes, weighbridge));
        }
        lanes.add(lane(null, "Bulk spouts", slips, tickets, passes, weighbridge));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("date", d);
        out.put("lanes", lanes);
        out.put("weighbridgeDispatch", weighbridge);
        // The bay warns when a short count puts the load outside it: the exit bridge then holds the truck for sales.
        out.put("weightTolerance", settings.decimal(SettingKey.SALES_WEIGHT_TOLERANCE));
        return out;
    }

    private Map<String, Object> lane(Integer point, String label, List<LoadingApi.Slip> slips, Map<UUID, Map<String, Object>> tickets,
                                     Map<UUID, Map<String, Object>> passes, boolean weighbridge) {
        List<Map<String, Object>> trucks = new ArrayList<>();
        for (LoadingApi.Slip s : slips) {
            boolean here = point == null ? !s.bagged() || s.loadingPoint() == null : s.bagged() && point.equals(s.loadingPoint());
            if (!here) {
                continue;
            }
            Map<String, Object> t = new LinkedHashMap<>();
            t.put("slip", s);
            t.put("ticket", tickets.get(s.id()));
            Map<String, Object> pass = passes.get(s.id());
            t.put("pass", pass);
            t.putAll(readiness(s, tickets.get(s.id()), pass, weighbridge));
            trucks.add(t);
        }
        Map<String, Object> lane = new LinkedHashMap<>();
        lane.put("point", point);
        lane.put("label", label);
        lane.put("trucks", trucks);
        return lane;
    }

    /**
     * May the bay mark this truck loaded now, and when did it reach the bay. With the weighbridge dispatching: once weighed in
     * empty. Without it: once the gate has let it in, and only while sales still clears it (the gate's own checks).
     */
    private Map<String, Object> readiness(LoadingApi.Slip s, Map<String, Object> ticket, Map<String, Object> pass, boolean weighbridge) {
        boolean inside = pass != null && "ON_SITE".equals(pass.get("status"));
        boolean loadable = false;
        String blocked = null;
        Object since = null;
        if (weighbridge) {
            loadable = "WEIGHED_IN".equals(s.status());
            since = s.weighedInAt() != null ? s.weighedInAt() : ticket == null ? null : ticket.get("first_at");
        } else if (Set.of("ISSUED", "WEIGHED_IN").contains(s.status())) {
            if (!inside) {
                blocked = "Not in yet: the gate lets it in first.";
            } else {
                List<String> problems = loading.gate(s.slipNo()).problems();
                loadable = problems.isEmpty();
                blocked = loadable ? null : problems.getFirst();
            }
        }
        if (since == null && inside && Set.of("ISSUED", "WEIGHED_IN", "LOADED", "HELD").contains(s.status())) {
            since = pass.get("entered_at");
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("loadable", loadable);
        out.put("blocked", blocked);
        out.put("onBaySince", since);
        return out;
    }

    /**
     * Marks a truck loaded, with the bags put on it (fewer than the slip if short, never more). With the weighbridge
     * dispatching, after its empty weigh-in: its loaded weight follows from its empty weight and the bags, noted on its ticket
     * for the exit bridge. Without it, once the gate has let it in and sales still clears it; the gate bills it as it leaves.
     * Marked again with another count, the count is corrected.
     */
    public LoadingApi.Slip confirm(UUID slipId, BigDecimal bags, String photo) {
        LoadingApi.Slip s = loading.slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        photos.keep(slipId, photo, !"LOADED".equals(s.status()));
        return confirm(slipId, bags);
    }

    public LoadingApi.Slip confirm(UUID slipId, BigDecimal bags) {
        requireBay("mark a truck loaded");
        LoadingApi.Slip s = loading.slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        BigDecimal count = count(s, bags);
        if ("LOADED".equals(s.status())) {
            if (count == null || (s.bagsLoaded() != null && s.bagsLoaded().compareTo(count) == 0)) {
                return s;
            }
            LoadingApi.Slip after = loading.loaded(s.slipNo(), count);
            noteGross(after);
            audit.record("loading_bay.recounted", "loading_slip", slipId, Map.of("bags", String.valueOf(s.bagsLoaded())),
                    Map.of("bags", String.valueOf(count)));
            return after;
        }
        if (settings.flag(SettingKey.SALES_WEIGHBRIDGE_DISPATCH)) {
            if (!"WEIGHED_IN".equals(s.status())) {
                throw new BusinessRuleException("NOT_ON_BAY", truck(s) + " is " + Tickets.label(s.status())
                        + ": a truck is loaded after it is weighed in empty.");
            }
        } else {
            if (!Set.of("ISSUED", "WEIGHED_IN").contains(s.status())) {
                throw new BusinessRuleException("NOT_ON_BAY", truck(s) + " is " + Tickets.label(s.status()) + ": it can't be loaded now.");
            }
            boolean inside = jdbc.sql("SELECT count(*) FROM weighbridge.gate_passes WHERE slip_id = :s AND status = 'ON_SITE' AND broke_down_at IS NULL")
                    .param("s", s.id()).query(Long.class).single() > 0;
            if (!inside) {
                throw new BusinessRuleException("NOT_IN_YET", truck(s) + " hasn't come in through the gate yet: the gate records it in first.");
            }
            List<String> problems = loading.gate(s.slipNo()).problems();
            if (!problems.isEmpty()) {
                throw new BusinessRuleException("NOT_CLEARED", problems.getFirst());
            }
        }
        LoadingApi.Slip after = loading.loaded(s.slipNo(), count);
        BigDecimal gross = noteGross(after);
        Map<String, Object> state = new LinkedHashMap<>();
        state.put("status", after.status());
        state.put("bags", String.valueOf(count));
        state.put("grossKg", gross == null ? "" : gross.toPlainString());
        state.put("at", OffsetDateTime.now().toString());
        audit.record("loading_bay.loaded", "loading_slip", slipId, Map.of("status", s.status()), state);
        return after;
    }

    /**
     * The bay marked a truck loaded by mistake: it waits to be loaded again, without its count or loaded weight. Possible
     * until the truck is weighed out or the gate lets it out; after that, sales corrects it.
     */
    public LoadingApi.Slip undo(UUID slipId, String reason) {
        requireBay("undo loading");
        LoadingApi.Slip s = loading.slip(slipId).orElseThrow(() -> NotFoundException.of("Loading slip", slipId));
        if (Set.of("ISSUED", "WEIGHED_IN").contains(s.status())) {
            return s;
        }
        if (!"LOADED".equals(s.status())) {
            throw new BusinessRuleException("TOO_LATE", truck(s) + " is " + Tickets.label(s.status()) + ": too late to undo its loading here. Ask sales.");
        }
        String why = reason == null || reason.isBlank() ? null : OperationsAccess.text(reason, 300, "The reason");
        LoadingApi.Slip after = loading.loadUndone(s.slipNo(), why);
        jdbc.sql("UPDATE weighbridge.tickets SET bay_gross_kg = NULL WHERE slip_id = :slip AND voided_at IS NULL AND gross_kg IS NULL")
                .param("slip", s.id()).update();
        audit.record("loading_bay.undone", "loading_slip", slipId, Map.of("status", "LOADED", "bags", String.valueOf(s.bagsLoaded())),
                Map.of("status", after.status(), "reason", why == null ? "" : why));
        return after;
    }

    /** Loading is the warehouse's: the loading bay screen and the weighbridge only watch. */
    private void requireBay(String what) {
        if (!access.user().has(Permission.FINISHED_GOODS_MANAGE)) {
            throw new BusinessRuleException("FORBIDDEN", "Only the warehouse can " + what + ".");
        }
    }

    /** The bags put on a bagged truck: whole, at least one, up to the slip; left out, the slip's. Bulk has no count. */
    private static BigDecimal count(LoadingApi.Slip s, BigDecimal bags) {
        if (!s.bagged()) {
            return null;
        }
        BigDecimal count = bags != null ? bags : s.quantity();
        if (count.signum() <= 0 || count.stripTrailingZeros().scale() > 0 || count.compareTo(s.quantity()) > 0) {
            throw new BusinessRuleException("BAD_BAGS", "Enter the whole bags put on the truck, up to the " + Amounts.quantityText(s.quantity())
                    + " on the slip.");
        }
        return count;
    }

    private static String truck(LoadingApi.Slip s) {
        return (s.vehicleReg() == null ? "The truck" : s.vehicleReg()) + " (slip " + s.slipNo() + ")";
    }

    /** Notes the loaded weight on the truck's open ticket (its empty weight logged, its loaded weight not yet). */
    private BigDecimal noteGross(LoadingApi.Slip s) {
        List<Map<String, Object>> open = jdbc.sql("""
                SELECT id, tare_kg FROM weighbridge.tickets
                WHERE slip_id = :slip AND voided_at IS NULL AND gross_kg IS NULL AND tare_kg IS NOT NULL
                ORDER BY weighed_at DESC LIMIT 1""").param("slip", s.id()).query().listOfRows();
        BigDecimal gross = open.isEmpty() ? null : s.loadedGrossKg((BigDecimal) open.get(0).get("tare_kg"));
        if (gross != null) {
            jdbc.sql("UPDATE weighbridge.tickets SET bay_gross_kg = :g WHERE id = :id").param("g", gross).param("id", open.get(0).get("id")).update();
        }
        return gross;
    }
}
