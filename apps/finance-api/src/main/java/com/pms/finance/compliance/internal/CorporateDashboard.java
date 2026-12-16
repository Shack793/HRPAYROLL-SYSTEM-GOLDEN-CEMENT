// The corporate affairs dashboard: progress by pillar for the quarter (each completed action adds 5 %), open work, approvals and licences due.
package com.pms.finance.compliance.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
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

    record PillarView(String pillar, String label, int weightPct, String approverId, String approverName, long completed, int progressPct) {
    }

    @Transactional(readOnly = true)
    Map<String, Object> summary() {
        CurrentUser me = access.user();
        Map<String, Object> counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE status = 'AWAITING_APPROVAL' AND approver_id = :me) AS awaiting_me,
                       count(*) FILTER (WHERE status IN ('RETURNED','EVIDENCE_NEEDED') AND (owner_id = :me OR created_by = :me)) AS back_to_me
                FROM compliance.requests
                """).param("me", me.id()).query().singleRow();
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
        int overall = pillars.stream().mapToInt(PillarView::progressPct).sum();
        Map<String, Object> counts = jdbc.sql("""
                SELECT count(*) FILTER (WHERE status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED')) AS open,
                       count(*) FILTER (WHERE status = 'AWAITING_APPROVAL' AND approver_id = :me) AS awaiting_me,
                       count(*) FILTER (WHERE status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') AND due_on < :today) AS overdue,
                       count(*) FILTER (WHERE status = 'EVIDENCE_NEEDED') AS evidence_needed
                FROM compliance.requests
                """).param("me", me.id()).param("today", today).query().singleRow();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("cycle", label(range[0]));
        out.put("cycleStart", range[0]);
        out.put("cycleEnd", range[1]);
        out.put("cycles", recentCycles());
        out.put("overallPct", overall);
        out.put("stepPct", STEP_PCT);
        out.put("counts", counts);
        out.put("pillars", pillars);
        out.put("tasks", requests.list("OPEN", null).stream().limit(50).toList());
        out.put("licencesDue", licences.list(false).stream().filter(l -> l.state().equals("DUE") || l.state().equals("EXPIRED")).toList());
        return out;
    }

    @Transactional(readOnly = true)
    List<PillarView> pillars(LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT p.pillar, p.label, p.weight_pct, p.approver_id, p.approver_name,
                       (SELECT count(*) FROM compliance.requests r WHERE r.pillar = p.pillar AND r.status = 'COMPLETED'
                          AND r.completed_at >= :from AND r.completed_at < :to) AS completed
                FROM compliance.pillars p ORDER BY p.position
                """).param("from", from.atStartOfDay(clock.zone()).toOffsetDateTime()).param("to", to.plusDays(1).atStartOfDay(clock.zone()).toOffsetDateTime())
                .query((rs, n) -> {
                    int weight = rs.getInt("weight_pct");
                    long completed = rs.getLong("completed");
                    return new PillarView(rs.getString("pillar"), rs.getString("label"), weight, rs.getString("approver_id"), rs.getString("approver_name"),
                            completed, (int) Math.min(weight, completed * STEP_PCT));
                }).list();
    }

    PillarView setApprover(String pillar, String approverId) {
        CurrentUser me = access.user();
        if (!me.has(Permission.COMPLIANCE_MANAGE) || !me.has(Permission.COMPLIANCE_APPROVE)) {
            throw new BusinessRuleException("FORBIDDEN", "The head of corporate affairs sets the pillar approvers.");
        }
        String p = com.pms.finance.operations.Values.oneOf(pillar, Requests.PILLARS, "Choose the pillar.");
        Requests.StaffChoice approver = approverId == null || approverId.isBlank() ? null
                : requests.approvers().stream().filter(a -> a.id().equals(approverId.strip())).findFirst()
                        .orElseThrow(() -> new BusinessRuleException("BAD_APPROVER", "Choose an approver: the head of corporate affairs or an executive."));
        PillarView before = pillars(clock.today(), clock.today()).stream().filter(v -> v.pillar().equals(p)).findFirst().orElseThrow();
        jdbc.sql("""
                UPDATE compliance.pillars SET approver_id = :id, approver_name = :name, updated_by = :by, updated_name = :byName, updated_at = :now
                WHERE pillar = :pillar
                """).param("id", approver == null ? null : approver.id()).param("name", approver == null ? null : approver.name()).param("by", me.id())
                .param("byName", me.label()).param("now", clock.now()).param("pillar", p).update();
        PillarView after = pillars(clock.today(), clock.today()).stream().filter(v -> v.pillar().equals(p)).findFirst().orElseThrow();
        audit.record("compliance.pillar_approver_set", "compliance_pillar", p, before, after);
        return after;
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
