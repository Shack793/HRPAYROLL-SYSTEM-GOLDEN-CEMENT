package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;

/**
 * Maker-checker on a supplier's bank account and mobile money number. A change to details already on file is held
 * until someone other than the person who made it approves it (the finance manager, or the general manager when the
 * finance manager made it); payments keep going to the details on file until then. A new supplier's details are taken
 * as given when the supplier is added.
 */
@Service
class SupplierBankChanges {

    private final JdbcClient jdbc;
    private final ApprovalsApi approvals;
    private final AuditService audit;

    SupplierBankChanges(JdbcClient jdbc, ApprovalsApi approvals, AuditService audit) {
        this.jdbc = jdbc;
        this.approvals = approvals;
        this.audit = audit;
    }

    /**
     * Holds the change for approval when the bank name, account number or mobile money number differs from what is on
     * file. A null field means "not changed". Returns true when a change is now waiting.
     */
    /** The details as the approver compares them: "Now" beside "After approval". */
    private static Map<String, Object> bankState(String bank, String account, String momo) {
        Map<String, Object> m = new java.util.LinkedHashMap<>();
        m.put("bank", bank == null ? "—" : bank);
        m.put("account number", account == null ? "—" : account);
        m.put("mobile money", momo == null ? "—" : momo);
        return m;
    }

    boolean requestIfChanged(Map<String, Object> before, String bankName, String bankAccount, String momoNumber, String reason) {
        String oldBank = text(before.get("bank_name"));
        String oldAccount = text(before.get("bank_account"));
        String oldMomo = text(before.get("momo_number"));
        String newBank = bankName == null ? oldBank : text(bankName);
        String newAccount = bankAccount == null ? oldAccount : text(bankAccount);
        String newMomo = momoNumber == null ? oldMomo : text(momoNumber);
        if (Objects.equals(oldAccount, newAccount) && Objects.equals(oldMomo, newMomo) && Objects.equals(oldBank, newBank)) {
            return false;
        }
        String why = text(reason);
        if (why == null) {
            throw new BusinessRuleException("BANK_CHANGE_REASON",
                    "Say why the bank details are changing, for example the supplier's signed letter and the date it came.");
        }
        UUID supplierId = (UUID) before.get("id");
        if (pending(supplierId).isPresent()) {
            throw new BusinessRuleException("BANK_CHANGE_PENDING",
                    "A change to this supplier's bank details is already waiting for approval. Approve or reject it first.");
        }
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.supplier_bank_changes (id, supplier_id, old_bank_name, old_bank_account, old_momo_number,
                    new_bank_name, new_bank_account, new_momo_number, reason, requested_by, requested_name)
                VALUES (:id, :s, :ob, :oa, :om, :nb, :na, :nm, :why, :by, :name)
                """).param("id", id).param("s", supplierId).param("ob", oldBank).param("oa", oldAccount).param("om", oldMomo)
                .param("nb", newBank).param("na", newAccount).param("nm", newMomo).param("why", why)
                .param("by", u.id()).param("name", u.label()).update();
        String summary = "Bank details for " + before.get("name") + ": " + describe(newBank, newAccount, newMomo)
                + " (was " + describe(oldBank, oldAccount, oldMomo) + "). " + why;
        ApprovalsApi.Ticket t = approvals.submit(new ApprovalsApi.Submission(ActionTypes.SUPPLIER_BANK_CHANGE, "supplier_bank_change", id,
                String.valueOf(before.get("code")), Amounts.ZERO, summary,
                Map.of("supplierId", supplierId.toString(), "reason", why),
                bankState(oldBank, oldAccount, oldMomo), bankState(newBank, newAccount, newMomo)));
        jdbc.sql("UPDATE payables.supplier_bank_changes SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        audit.record("supplier.bank_change_requested", "supplier", supplierId,
                Map.of("bank", describe(oldBank, oldAccount, oldMomo)), Map.of("bank", describe(newBank, newAccount, newMomo), "reason", why));
        return true;
    }

    /** The change waiting for approval, if any. */
    Optional<Map<String, Object>> pending(UUID supplierId) {
        return jdbc.sql("""
                SELECT id, new_bank_name, new_bank_account, new_momo_number, reason, requested_name, requested_at, approval_request_id
                FROM payables.supplier_bank_changes WHERE supplier_id = :s AND status = 'PENDING'
                """).param("s", supplierId).query().listOfRows().stream().findFirst();
    }

    void approved(ApprovalHandler.Decision d) {
        Map<String, Object> c = jdbc.sql("SELECT * FROM payables.supplier_bank_changes WHERE id = :id AND status = 'PENDING' FOR UPDATE")
                .param("id", d.subjectId()).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> new BusinessRuleException("BANK_CHANGE_GONE", "This bank details change was already decided."));
        UUID supplierId = (UUID) c.get("supplier_id");
        jdbc.sql("""
                UPDATE payables.suppliers SET bank_name = :b, bank_account = :a, momo_number = :m, bank_checked_name = :n, bank_checked_at = now()
                WHERE id = :s
                """).param("b", c.get("new_bank_name")).param("a", c.get("new_bank_account")).param("m", c.get("new_momo_number"))
                .param("n", d.decidedBy().label()).param("s", supplierId).update();
        decide(d, "APPROVED");
        audit.record("supplier.bank_changed", "supplier", supplierId,
                Map.of("bank", describe(text(c.get("old_bank_name")), text(c.get("old_bank_account")), text(c.get("old_momo_number")))),
                Map.of("bank", describe(text(c.get("new_bank_name")), text(c.get("new_bank_account")), text(c.get("new_momo_number"))),
                        "approvedBy", d.decidedBy().label()));
    }

    void rejected(ApprovalHandler.Decision d) {
        decide(d, "REJECTED");
    }

    private void decide(ApprovalHandler.Decision d, String status) {
        jdbc.sql("""
                UPDATE payables.supplier_bank_changes SET status = :st, decided_name = :n, decided_at = now(), decision_note = :note
                WHERE id = :id AND status = 'PENDING'
                """).param("st", status).param("n", d.decidedBy().label()).param("note", d.note()).param("id", d.subjectId()).update();
    }

    /** What the supplier screen shows about the bank details: who checked them, or the change waiting. */
    Map<String, Object> summary(UUID supplierId) {
        Map<String, Object> s = new LinkedHashMap<>();
        pending(supplierId).ifPresent(p -> s.put("pendingBankChange", p));
        return s;
    }

    static String describe(String bank, String account, String momo) {
        StringBuilder b = new StringBuilder();
        if (account != null) {
            b.append(bank != null ? bank + " " : "").append(account);
        }
        if (momo != null) {
            b.append(b.isEmpty() ? "" : ", ").append("MoMo ").append(momo);
        }
        return b.isEmpty() ? "none" : b.toString();
    }

    private static String text(Object o) {
        return o == null || String.valueOf(o).isBlank() ? null : String.valueOf(o).trim();
    }

    @Component
    static class BankChangeApproval implements ApprovalHandler {
        private final SupplierBankChanges s;

        BankChangeApproval(SupplierBankChanges s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.SUPPLIER_BANK_CHANGE;
        }

        @Override
        public void approved(Decision d) {
            s.approved(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejected(d);
        }
    }
}
