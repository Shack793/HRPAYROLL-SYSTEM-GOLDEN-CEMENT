// Permits to work: requested for a job, approved by the HSE manager (never their own), live for one shift, then closed out.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Permits {

    static final List<String> KINDS = List.of("HOT_WORK", "CONFINED_SPACE", "WORK_AT_HEIGHT", "ELECTRICAL_ISOLATION", "EXCAVATION", "LIFTING");
    static final List<String> SCOPES = List.of("OUR_STAFF", "EXTERNAL");
    static final int MOST_STEPS = 30;

    private static final String SELECT = """
            SELECT p.id, p.permit_no, p.kind, p.location, p.work, p.crew, p.precautions, p.isolation_points, p.gas_test, p.valid_from, p.valid_to,
                   p.status,
                   CASE WHEN p.status <> 'APPROVED' THEN p.status
                        WHEN :now < p.valid_from THEN 'UPCOMING'
                        WHEN :now <= p.valid_to THEN 'LIVE'
                        ELSE 'EXPIRED' END AS state,
                   p.requested_by, p.requested_name, p.requested_at, p.decided_name, p.decided_at, p.decision_note, p.closed_name, p.closed_at,
                   p.close_note, p.cancel_reason, p.scope, p.contractor, cardinality(p.steps) AS step_count,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_id = p.id)::int AS files
            FROM hse.permits p
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Permits(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record PermitInput(String kind, String location, String work, String crew, String precautions, String isolationPoints, String gasTest,
                       OffsetDateTime validFrom, OffsetDateTime validTo, List<String> steps, String scope, String contractor) {
    }

    record PermitDecisionInput(String note, String gasTest) {
    }

    record PermitView(UUID id, String permitNo, String kind, String location, String work, String crew, String precautions, String isolationPoints,
                      String gasTest, OffsetDateTime validFrom, OffsetDateTime validTo, String status, String state, String requestedBy,
                      String requestedName, OffsetDateTime requestedAt, String decidedName, OffsetDateTime decidedAt, String decisionNote,
                      String closedName, OffsetDateTime closedAt, String closeNote, String cancelReason, int files, String scope, String contractor,
                      int stepCount) {
    }

    PermitView request(PermitInput in) {
        PermitInput d = in == null ? new PermitInput(null, null, null, null, null, null, null, null, null, null, null, null) : in;
        String kind = Values.oneOf(d.kind(), KINDS, "Choose the kind of permit.");
        String location = OperationsAccess.requiredText(d.location(), 120, "Say where the work is.");
        String work = OperationsAccess.requiredText(d.work(), 1000, "Describe the work.");
        String crew = OperationsAccess.requiredText(d.crew(), 300, "Name who does the work (the crew or the contractor).");
        String precautions = OperationsAccess.requiredText(d.precautions(), 2000, "List the hazards and the precautions.");
        if (location.length() < 2 || work.length() < 5 || crew.length() < 2 || precautions.length() < 5) {
            throw new BusinessRuleException("REQUIRED", "Fill in where, what, who and the precautions.");
        }
        String isolation = OperationsAccess.text(d.isolationPoints(), 500, "The isolation points");
        if (kind.equals("ELECTRICAL_ISOLATION") && isolation == null) {
            throw new BusinessRuleException("REQUIRED", "List the isolation points and lock numbers.");
        }
        String gas = OperationsAccess.text(d.gasTest(), 300, "The gas test");
        List<String> steps = steps(d.steps());
        String scope = d.scope() == null || d.scope().isBlank() ? "OUR_STAFF" : Values.oneOf(d.scope(), SCOPES, "Say whether our staff or an external contractor does the work.");
        String contractor = null;
        if (scope.equals("EXTERNAL")) {
            contractor = OperationsAccess.requiredText(d.contractor(), 160, "Name the external contractor.");
            if (contractor.length() < 2) {
                throw new BusinessRuleException("REQUIRED", "Name the external contractor.");
            }
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime from = Values.moment(d.validFrom(), now.minusHours(1), now.plusDays(14), "The permit starts within the next 14 days.");
        OffsetDateTime to = Values.moment(d.validTo(), from.plusMinutes(15), from.plusHours(24), "A permit lasts from 15 minutes up to 24 hours.");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.permits (id, permit_no, kind, location, work, crew, precautions, isolation_points, gas_test, valid_from, valid_to,
                    requested_by, requested_name, requested_at, steps, scope, contractor)
                VALUES (:id, :no, :kind, :location, :work, :crew, :precautions, :isolation, :gas, :from, :to, :by, :name, :now, :steps, :scope,
                    :contractor)
                """).param("id", id).param("no", numbers.next("PTW", clock.today().getYear())).param("kind", kind).param("location", location)
                .param("work", work).param("crew", crew).param("precautions", precautions).param("isolation", isolation).param("gas", gas)
                .param("from", from).param("to", to).param("by", me.id()).param("name", me.label()).param("now", now)
                .param("steps", steps.toArray(String[]::new)).param("scope", scope).param("contractor", contractor).update();
        PermitView created = get(id);
        audit.record("hse.permit_requested", "hse_permit", id, null, Map.of("no", created.permitNo(), "kind", kind, "location", location, "scope", scope,
                "steps", steps.size()));
        return created;
    }

    PermitView approve(UUID id, PermitDecisionInput in) {
        PermitView before = get(id);
        CurrentUser me = access.decider(Permission.HSE_APPROVE, before.requestedBy(), "HSE manager");
        requireStatus(before, "REQUESTED");
        if (!clock.now().isBefore(before.validTo())) {
            throw new BusinessRuleException("EXPIRED", before.permitNo() + " has already run out. Ask for a new permit.");
        }
        String gas = OperationsAccess.text(in == null ? null : in.gasTest(), 300, "The gas test");
        String gasTest = gas != null ? gas : before.gasTest();
        if (before.scope().equals("EXTERNAL") && before.files() == 0) {
            throw new BusinessRuleException("DOCUMENTS_REQUIRED", "Attach the documents " + before.contractor()
                    + " presented (for example their method statement, insurance or certificates) before approving.");
        }
        if (before.kind().equals("CONFINED_SPACE") && gasTest == null) {
            throw new BusinessRuleException("GAS_TEST_REQUIRED", "Record the gas test (oxygen, flammable and toxic gas readings) before approving entry.");
        }
        String note = OperationsAccess.text(in == null ? null : in.note(), 500, "The note");
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE hse.permits SET status = 'APPROVED', gas_test = :gas, decided_by = :me, decided_name = :meName, decided_at = :now,
                    decision_note = :note, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'REQUESTED'
                """).param("gas", gasTest).param("me", me.id()).param("meName", me.label()).param("now", now).param("note", note).param("id", id).update();
        changed(changed, before);
        audit.record("hse.permit_approved", "hse_permit", id, Map.of("status", before.status()), Map.of("status", "APPROVED"));
        return get(id);
    }

    PermitView reject(UUID id, PermitDecisionInput in) {
        PermitView before = get(id);
        CurrentUser me = access.decider(Permission.HSE_APPROVE, before.requestedBy(), "HSE manager");
        requireStatus(before, "REQUESTED");
        String note = OperationsAccess.requiredText(in == null ? null : in.note(), 500, "Say why the permit is refused.");
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE hse.permits SET status = 'REJECTED', decided_by = :me, decided_name = :meName, decided_at = :now, decision_note = :note,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'REQUESTED'
                """).param("me", me.id()).param("meName", me.label()).param("now", now).param("note", note).param("id", id).update();
        changed(changed, before);
        audit.record("hse.permit_rejected", "hse_permit", id, Map.of("status", before.status()), Map.of("status", "REJECTED", "note", note));
        return get(id);
    }

    PermitView close(UUID id, String note) {
        PermitView before = get(id);
        requireStatus(before, "APPROVED");
        String n = OperationsAccess.requiredText(note, 1000, "Say the work is finished and the area is safe, or what is left.");
        CurrentUser me = access.user();
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE hse.permits SET status = 'CLOSED', closed_by = :me, closed_name = :meName, closed_at = :now, close_note = :note,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'APPROVED'
                """).param("me", me.id()).param("meName", me.label()).param("now", now).param("note", n).param("id", id).update();
        changed(changed, before);
        audit.record("hse.permit_closed", "hse_permit", id, Map.of("status", before.status()), Map.of("status", "CLOSED", "note", n));
        return get(id);
    }

    PermitView cancel(UUID id, String reason) {
        PermitView before = get(id);
        if (!before.status().equals("REQUESTED") && !before.status().equals("APPROVED")) {
            throw new BusinessRuleException("NOT_OPEN", before.permitNo() + " is " + before.status().toLowerCase() + ".");
        }
        String r = OperationsAccess.requiredText(reason, 500, "Say why the permit is cancelled.");
        CurrentUser me = access.user();
        OffsetDateTime now = clock.now();
        int changed = jdbc.sql("""
                UPDATE hse.permits SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :me, cancelled_name = :meName, cancelled_at = :now,
                    version = version + 1, updated_at = :now
                WHERE id = :id AND status IN ('REQUESTED','APPROVED')
                """).param("reason", r).param("me", me.id()).param("meName", me.label()).param("now", now).param("id", id).update();
        changed(changed, before);
        audit.record("hse.permit_cancelled", "hse_permit", id, Map.of("status", before.status()), Map.of("status", "CANCELLED", "reason", r));
        return get(id);
    }

    @Transactional(readOnly = true)
    PermitView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE p.id = :id").param("id", id).param("now", clock.now()).query(PermitView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Permit", id));
    }

    @Transactional(readOnly = true)
    List<PermitView> list(String status) {
        String s = status == null || status.isBlank() ? "CURRENT" : status.strip().toUpperCase();
        String where = switch (s) {
            case "CURRENT" -> " WHERE p.status IN ('REQUESTED','APPROVED')";
            case "REQUESTED", "APPROVED", "REJECTED", "CLOSED", "CANCELLED" -> " WHERE p.status = :status AND p.requested_at >= :from";
            case "ALL" -> " WHERE p.requested_at >= :from";
            default -> throw new BusinessRuleException("BAD_CHOICE", "Choose current, requested, approved, rejected, closed, cancelled or all.");
        };
        return jdbc.sql(SELECT + where + " ORDER BY p.status = 'REQUESTED' DESC, p.valid_from DESC LIMIT 500")
                .param("now", clock.now()).param("from", clock.now().minusDays(365)).param("status", s).query(PermitView.class).list();
    }

    @Transactional(readOnly = true)
    List<String> steps(UUID id) {
        return jdbc.sql("SELECT steps FROM hse.permits WHERE id = :id").param("id", id)
                .query((rs, i) -> List.of((String[]) rs.getArray("steps").getArray())).optional().orElse(List.of());
    }

    static List<String> steps(List<String> sent) {
        if (sent == null) {
            return List.of();
        }
        List<String> out = sent.stream().filter(x -> x != null && !x.isBlank()).map(x -> x.strip().replaceAll("\\s+", " ")).toList();
        if (out.size() > MOST_STEPS) {
            throw new BusinessRuleException("TOO_MANY_STEPS", "A method statement has up to " + MOST_STEPS + " steps.");
        }
        for (String step : out) {
            OperationsAccess.text(step, 300, "Each step");
        }
        return out;
    }

    private static void requireStatus(PermitView p, String status) {
        if (!p.status().equals(status)) {
            throw new BusinessRuleException("WRONG_STATUS", p.permitNo() + " is " + p.status().toLowerCase() + ".");
        }
    }

    private static void changed(int rows, PermitView before) {
        if (rows == 0) {
            throw new BusinessRuleException("CHANGED", before.permitNo() + " was changed by someone else. Open it again.");
        }
    }
}
