// The corporate affairs dashboard: progress by pillar for the quarter (each completed action adds 5 %), the pillars the head keeps, open work and licences due.
package com.pms.finance.compliance.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class CorporateDashboard {

    static final int STEP_PCT = 5;
    private static final Pattern CYCLE = Pattern.compile("^(20\\d{2})-Q([1-4])$");

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Requests requests;
    private final Licences licences;
    private final AuditService audit;

    CorporateDashboard(JdbcClient jdbc, OperationsAccess access, FinanceClock clock, Requests requests, Licences licences, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.clock = clock;
        this.requests = requests;
        this.licences = licences;
        this.audit = audit;
    }

    record PillarView(String pillar, String label, String description, int weightPct, String approverId, String approverName, boolean active, long open,
                      long completed, int progressPct) {
    }

    record PillarInput(String label, String description, Integer weightPct, String approverId) {
    }

    @Transactional(readOnly = true)
    Map<String, Object> summary() {
        CurrentUser me = access.user();
        Map<String, Object> counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'AWAITING_APPROVAL' AND (approver_id = :me OR (CAST(:head AS boolean) AND created_by <> :me))) AS awaiting_me,
                       count(*) FILTER (WHERE status IN ('RETURNED','EVIDENCE_NEEDED') AND (owner_id = :me OR created_by = :me)) AS back_to_me
                FROM compliance.requests
                """).param("me", me.id()).param("head", Requests.head(me)).query().singleRow();
        long awaiting = ((Number) counts.get("awaiting_me")).longValue();
        long back = ((Number) counts.get("back_to_me")).longValue();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("awaitingMe", awaiting);
        out.put("backToMe", back);
        out.put("attention", awaiting + back);
        return out;
    }

    @Transactional(readOnly = true)
    Map<String, Object> overview(String cycle) {
        CurrentUser me = access.user();
        LocalDate[] range = range(cycle);
        LocalDate today = clock.today();
        List<PillarView> pillars = pillars(range[0], range[1]);
        int weights = pillars.stream().mapToInt(PillarView::weightPct).sum();
        int overall = weights == 0 ? 0 : (int) Math.round(pillars.stream().mapToInt(PillarView::progressPct).sum() * 100.0 / weights);
        Map<String, Object> counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')) AS open,
                       count(*) FILTER (WHERE status = 'AWAITING_APPROVAL' AND (approver_id = :me OR (CAST(:head AS boolean) AND created_by <> :me))) AS awaiting_me,
                       count(*) FILTER (WHERE status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') AND due_on < :today) AS overdue,
                       count(*) FILTER (WHERE status = 'EVIDENCE_NEEDED') AS evidence_needed
                FROM compliance.requests
                """).param("me", me.id()).param("head", Requests.head(me)).param("today", today).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cycle", label(range[0]));
        out.put("cycleStart", range[0]);
        out.put("cycleEnd", range[1]);
        out.put("cycles", recentCycles());
        out.put("overallPct", overall);
        out.put("weightsPct", weights);
        out.put("stepPct", STEP_PCT);
        out.put("counts", counts);
        out.put("pillars", pillars);
        out.put("items", requests.dashboardItems(range[0], range[1]));
        out.put("licencesDue", licences.list(null, "ACTIVE").stream().filter(l -> l.state().equals("DUE") || l.state().equals("EXPIRED")).toList());
        return out;
    }

    @Transactional(readOnly = true)
    List<PillarView> pillars(LocalDate from, LocalDate to) {
        return query(from, to, true);
    }

    @Transactional(readOnly = true)
    List<PillarView> allPillars() {
        LocalDate[] range = range(null);
        return query(range[0], range[1], false);
    }

    private List<PillarView> query(LocalDate from, LocalDate to, boolean activeOnly) {
        return jdbc.sql("""
                SELECT p.pillar, p.label, p.description, p.weight_pct, p.approver_id, p.approver_name, p.active,
                       (SELECT count(*) FROM compliance.requests r WHERE r.pillar = p.pillar
                          AND r.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')) AS open,
                       (SELECT count(*) FROM compliance.requests r WHERE r.pillar = p.pillar AND r.status = 'COMPLETED'
                          AND r.completed_at >= :from AND r.completed_at < :to) AS completed
                FROM compliance.pillars p
                """ + (activeOnly ? " WHERE p.active" : "") + " ORDER BY p.active DESC, p.position")
                .param("from", from.atStartOfDay(clock.zone()).toOffsetDateTime()).param("to", to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query((rs, n) -> {
                    int weight = rs.getInt("weight_pct");
                    long completed = rs.getLong("completed");
                    return new PillarView(rs.getString("pillar"), rs.getString("label"), rs.getString("description"), weight, rs.getString("approver_id"),
                            rs.getString("approver_name"), rs.getBoolean("active"), rs.getLong("open"), completed, (int) Math.min(weight, completed * STEP_PCT));
                }).list();
    }

    PillarView addPillar(PillarInput in) {
        CurrentUser me = head();
        PillarFields f = fields(in, null);
        String code = codeFor(f.label());
        jdbc.sql("""
                INSERT INTO compliance.pillars (pillar, label, description, weight_pct, position, approver_id, approver_name, updated_by, updated_name, updated_at)
                VALUES (:pillar, :label, :description, :weight, (SELECT coalesce(max(position), 0) + 1 FROM compliance.pillars), :approver, :approverName,
                        :by, :byName, :now)
                """).param("pillar", code).param("label", f.label()).param("description", f.description()).param("weight", f.weight())
                .param("approver", f.approver() == null ? null : f.approver().id()).param("approverName", f.approver() == null ? null : f.approver().name())
                .param("by", me.id()).param("byName", me.label()).param("now", clock.now()).update();
        PillarView created = pillar(code);
        audit.record("compliance.pillar_added", "compliance_pillar", code, null, created);
        return created;
    }

    PillarView savePillar(String code, PillarInput in) {
        CurrentUser me = head();
        PillarView before = pillar(code);
        PillarFields f = fields(in, before.pillar());
        jdbc.sql("""
                UPDATE compliance.pillars SET label = :label, description = :description, weight_pct = :weight, approver_id = :approver,
                       approver_name = :approverName, updated_by = :by, updated_name = :byName, updated_at = :now
                WHERE pillar = :pillar
                """).param("label", f.label()).param("description", f.description()).param("weight", f.weight())
                .param("approver", f.approver() == null ? null : f.approver().id()).param("approverName", f.approver() == null ? null : f.approver().name())
                .param("by", me.id()).param("byName", me.label()).param("now", clock.now()).param("pillar", before.pillar()).update();
        PillarView after = pillar(before.pillar());
        audit.record("compliance.pillar_changed", "compliance_pillar", before.pillar(), before, after);
        return after;
    }

    PillarView retirePillar(String code) {
        CurrentUser me = head();
        PillarView before = pillar(code);
        if (!before.active()) {
            throw new BusinessRuleException("ALREADY_RETIRED", before.label() + " is already retired.");
        }
        if (before.open() > 0) {
            throw new BusinessRuleException("OPEN_REQUESTS", "Finish or cancel the " + before.open() + " open request" + (before.open() == 1 ? "" : "s")
                    + " in " + before.label() + " first.");
        }
        if (pillars(clock.today(), clock.today()).size() == 1) {
            throw new BusinessRuleException("LAST_PILLAR", "Keep at least one pillar in use.");
        }
        return setActive(me, before, false, "compliance.pillar_retired");
    }

    PillarView restorePillar(String code) {
        CurrentUser me = head();
        PillarView before = pillar(code);
        if (before.active()) {
            throw new BusinessRuleException("IN_USE", before.label() + " is already in use.");
        }
        return setActive(me, before, true, "compliance.pillar_restored");
    }

    private PillarView setActive(CurrentUser me, PillarView before, boolean active, String action) {
        jdbc.sql("UPDATE compliance.pillars SET active = :active, updated_by = :by, updated_name = :byName, updated_at = :now WHERE pillar = :pillar")
                .param("active", active).param("by", me.id()).param("byName", me.label()).param("now", clock.now()).param("pillar", before.pillar()).update();
        PillarView after = pillar(before.pillar());
        audit.record(action, "compliance_pillar", before.pillar(), before, after);
        return after;
    }

    private record PillarFields(String label, String description, int weight, Requests.StaffChoice approver) {
    }

    private PillarFields fields(PillarInput in, String self) {
        PillarInput d = in == null ? new PillarInput(null, null, null, null) : in;
        String label = OperationsAccess.requiredText(d.label(), 80, "Name the pillar.");
        if (label.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Name the pillar.");
        }
        boolean taken = jdbc.sql("SELECT count(*) FROM compliance.pillars WHERE lower(label) = lower(:label) AND pillar <> coalesce(:self, '')")
                .param("label", label).param("self", self).query(Long.class).single() > 0;
        if (taken) {
            throw new BusinessRuleException("DUPLICATE", "There is already a pillar called " + label + ".");
        }
        String description = OperationsAccess.text(d.description(), 500, "The description");
        int weight = Values.whole(d.weightPct(), 1, 100, "Give the pillar a weight from 1 to 100 %.");
        Requests.StaffChoice approver = d.approverId() == null || d.approverId().isBlank() ? null
                : requests.approvers().stream().filter(a -> a.id().equals(d.approverId().strip())).findFirst()
                        .orElseThrow(() -> new BusinessRuleException("BAD_APPROVER", "Choose an approver: the head of corporate affairs or an executive."));
        return new PillarFields(label, description, weight, approver);
    }

    private String codeFor(String label) {
        String base = label.toUpperCase(Locale.ROOT).replaceAll("[^A-Z0-9]+", "_").replaceAll("^_+|_+$", "");
        if (base.isEmpty() || !Character.isLetter(base.charAt(0))) {
            base = "PILLAR" + (base.isEmpty() ? "" : "_" + base);
        }
        base = base.length() > 34 ? base.substring(0, 34).replaceAll("_+$", "") : base;
        String code = base;
        for (int n = 2; jdbc.sql("SELECT count(*) FROM compliance.pillars WHERE pillar = :p").param("p", code).query(Long.class).single() > 0; n++) {
            code = base + "_" + n;
        }
        return code;
    }

    private PillarView pillar(String code) {
        String c = code == null ? "" : code.strip().toUpperCase(Locale.ROOT);
        return allPillars().stream().filter(p -> p.pillar().equals(c)).findFirst()
                .orElseThrow(() -> NotFoundException.of("Pillar", c));
    }

    private CurrentUser head() {
        CurrentUser me = access.user();
        if (!me.has(Permission.COMPLIANCE_MANAGE) || !me.has(Permission.COMPLIANCE_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "The head of corporate affairs keeps the pillars.");
        }
        return me;
    }

    LocalDate[] range(String cycle) {
        LocalDate start;
        if (cycle == null || cycle.isBlank()) {
            LocalDate today = clock.today();
            start = LocalDate.of(today.getYear(), ((today.getMonthValue() - 1) / 3) * 3 + 1, 1);
        } else {
            Matcher m = CYCLE.matcher(cycle.strip().toUpperCase());
            if (!m.matches()) {
                throw new BusinessRuleException("BAD_CYCLE", "Choose a quarter such as 2026-Q4.");
            }
            start = LocalDate.of(Integer.parseInt(m.group(1)), (Integer.parseInt(m.group(2)) - 1) * 3 + 1, 1);
        }
        return new LocalDate[] {start, start.plusMonths(3).minusDays(1)};
    }

    private static String label(LocalDate start) {
        return start.getYear() + "-Q" + ((start.getMonthValue() - 1) / 3 + 1);
    }

    private List<String> recentCycles() {
        LocalDate start = range(null)[0];
        List<String> out = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            out.add(label(start.minusMonths(3L * i)));
        }
        return out;
    }
}
