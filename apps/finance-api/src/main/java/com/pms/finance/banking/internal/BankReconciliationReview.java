package com.pms.finance.banking.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * The finance manager's review of a reconciled bank statement (sales controls, section 5, record a receipt): once every
 * line is matched or set aside, the person who reconciled it sends it for review, and the finance manager signs it off.
 */
@Service
public class BankReconciliationReview implements ApprovalHandler {

    private final JdbcClient jdbc;
    private final ApprovalsApi approvals;
    private final AuditService audit;

    BankReconciliationReview(JdbcClient jdbc, ApprovalsApi approvals, AuditService audit) {
        this.jdbc = jdbc;
        this.approvals = approvals;
        this.audit = audit;
    }

    @Transactional
    public Map<String, Object> submit(UUID importId) {
        Map<String, Object> i = jdbc.sql("""
                SELECT i.file_name, i.review_status, b.name AS account_name,
                       (SELECT count(*) FROM banking.statement_lines l WHERE l.import_id = i.id) AS lines,
                       (SELECT count(*) FROM banking.statement_lines l WHERE l.import_id = i.id AND l.status IN ('UNMATCHED', 'SUGGESTED')) AS open,
                       (SELECT coalesce(sum(l.amount) FILTER (WHERE l.direction = 'IN'), 0) FROM banking.statement_lines l WHERE l.import_id = i.id) AS money_in,
                       (SELECT coalesce(sum(l.amount) FILTER (WHERE l.direction = 'OUT'), 0) FROM banking.statement_lines l WHERE l.import_id = i.id) AS money_out
                FROM banking.statement_imports i JOIN banking.bank_accounts b ON b.id = i.bank_account_id
                WHERE i.id = :id FOR UPDATE OF i
                """).param("id", importId).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Statement", importId));
        if ("PENDING".equals(i.get("review_status"))) {
            throw new BusinessRuleException("ALREADY_SENT", "This statement is already waiting for the finance manager's review.");
        }
        if ("REVIEWED".equals(i.get("review_status"))) {
            throw new BusinessRuleException("ALREADY_REVIEWED", "The finance manager has already reviewed this statement.");
        }
        long open = ((Number) i.get("open")).longValue();
        if (open > 0) {
            throw new BusinessRuleException("NOT_RECONCILED", open + " line(s) on this statement aren't matched yet. Match or set them aside first.");
        }
        CurrentUser u = CurrentUserProvider.current();
        String summary = "Bank statement " + i.get("file_name") + " (" + i.get("account_name") + "): " + i.get("lines") + " lines reconciled, GHS "
                + money((BigDecimal) i.get("money_in")) + " in, GHS " + money((BigDecimal) i.get("money_out")) + " out";
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.BANK_RECONCILIATION, "bank_statement", importId,
                (String) i.get("file_name"), (BigDecimal) i.get("money_in"), summary, Map.of("importId", importId.toString())));
        jdbc.sql("""
                UPDATE banking.statement_imports SET review_status = 'PENDING', review_request_id = :r, submitted_name = :name, submitted_at = now(),
                    reviewed_name = NULL, reviewed_at = NULL, review_note = NULL WHERE id = :id
                """).param("r", t.id()).param("name", u.label()).param("id", importId).update();
        audit.record("banking.review_requested", "bank_statement", importId, null, Map.of("approval", t.requestNo()));
        return Map.of("requestNo", t.requestNo(), "status", t.status());
    }

    @Override
    public String actionType() {
        return ActionTypes.BANK_RECONCILIATION;
    }

    @Override
    public void approved(Decision d) {
        jdbc.sql("""
                UPDATE banking.statement_imports SET review_status = 'REVIEWED', reviewed_name = :name, reviewed_at = now(), review_note = :note
                WHERE id = :id
                """).param("name", d.decidedBy().label()).param("note", d.note()).param("id", d.subjectId()).update();
    }

    @Override
    public void rejected(Decision d) {
        jdbc.sql("""
                UPDATE banking.statement_imports SET review_status = :s, reviewed_name = :name, reviewed_at = now(), review_note = :note
                WHERE id = :id AND review_status = 'PENDING'
                """).param("s", "CANCELLED".equals(d.outcome()) ? null : "RETURNED").param("name", d.decidedBy().label())
                .param("note", d.note()).param("id", d.subjectId()).update();
    }

    private static String money(BigDecimal v) {
        return String.format("%,.2f", v == null ? BigDecimal.ZERO : v);
    }
}
