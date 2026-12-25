package com.pms.finance.creditcontrol.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Releasing a credit or overdue hold (sales controls, section 5): the finance manager or general manager releases it,
 * with a reason. Anyone else who may work holds asks, and the hold stays until one of them approves.
 */
@Service
public class HoldReleases implements ApprovalHandler {

    private final JdbcClient jdbc;
    private final CreditControlService service;
    private final ApprovalsApi approvals;
    private final AuditService audit;

    HoldReleases(JdbcClient jdbc, CreditControlService service, ApprovalsApi approvals, AuditService audit) {
        this.jdbc = jdbc;
        this.service = service;
        this.approvals = approvals;
        this.audit = audit;
    }

    /** Returns the request number when the release waits for approval, or null when it was released now. */
    @Transactional
    public String release(UUID holdId, String reason) {
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give the reason for releasing the hold.");
        }
        Map<String, Object> h = jdbc.sql("""
                SELECT h.customer_id, h.active, h.reason, c.code, c.name FROM creditcontrol.holds h
                JOIN customers.customers c ON c.id = h.customer_id WHERE h.id = :id FOR UPDATE OF h
                """).param("id", holdId).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Hold", holdId));
        if (!Boolean.TRUE.equals(h.get("active"))) {
            throw new BusinessRuleException("NOT_ACTIVE", "This hold has already been released.");
        }
        CurrentUser u = CurrentUserProvider.current();
        if (Roles.canApproveAs(u.roles(), Roles.FINANCE_MANAGER) || u.roles().contains(Roles.GENERAL_MANAGER)) {
            service.releaseHold(holdId, why);
            return null;
        }
        long waiting = jdbc.sql("SELECT count(*) FROM creditcontrol.hold_releases WHERE hold_id = :h AND status = 'REQUESTED'")
                .param("h", holdId).query(Long.class).single();
        if (waiting > 0) {
            throw new BusinessRuleException("ALREADY_ASKED", "Releasing this hold is already waiting for the finance manager or general manager.");
        }
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO creditcontrol.hold_releases (id, hold_id, reason, requested_by, requested_name)
                VALUES (:id, :h, :r, :by, :name)
                """).param("id", id).param("h", holdId).param("r", why).param("by", u.id()).param("name", u.label()).update();
        String kind = "OVERDUE".equals(h.get("reason")) ? "overdue hold" : "credit hold";
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.CREDIT_HOLD_RELEASE, "credit_hold_release", id,
                (String) h.get("code"), null, "Release the " + kind + " on " + h.get("name") + ": " + why,
                Map.of("holdId", holdId.toString(), "customerId", h.get("customer_id").toString())));
        jdbc.sql("UPDATE creditcontrol.hold_releases SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        audit.record("credit.hold_release_requested", "customer", (UUID) h.get("customer_id"), null, Map.of("hold", holdId.toString(), "reason", why));
        return t.requestNo();
    }

    @Override
    public String actionType() {
        return ActionTypes.CREDIT_HOLD_RELEASE;
    }

    @Override
    public void approved(Decision d) {
        Map<String, Object> r = jdbc.sql("SELECT hold_id, reason FROM creditcontrol.hold_releases WHERE id = :id AND status = 'REQUESTED' FOR UPDATE")
                .param("id", d.subjectId()).query().listOfRows().stream().findFirst().orElse(null);
        if (r == null) {
            return;
        }
        jdbc.sql("UPDATE creditcontrol.hold_releases SET status = 'APPROVED' WHERE id = :id").param("id", d.subjectId()).update();
        UUID holdId = (UUID) r.get("hold_id");
        Boolean active = jdbc.sql("SELECT active FROM creditcontrol.holds WHERE id = :id").param("id", holdId).query(Boolean.class).single();
        if (Boolean.TRUE.equals(active)) {
            String note = r.get("reason") + (d.note() == null || d.note().isBlank() ? "" : " · " + d.note().trim()) + " (approved by " + d.decidedBy().label() + ")";
            service.releaseHold(holdId, note);
        }
    }

    @Override
    public void rejected(Decision d) {
        jdbc.sql("UPDATE creditcontrol.hold_releases SET status = :s WHERE id = :id AND status = 'REQUESTED'")
                .param("s", "CANCELLED".equals(d.outcome()) ? "CANCELLED" : "REJECTED").param("id", d.subjectId()).update();
    }
}
