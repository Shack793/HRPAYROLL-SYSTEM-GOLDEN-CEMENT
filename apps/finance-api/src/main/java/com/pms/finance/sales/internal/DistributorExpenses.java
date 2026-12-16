package com.pms.finance.sales.internal;

import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/portal/expenses")
@PreAuthorize("hasAuthority('PERM_PORTAL_ACCOUNT')")
@Transactional
public class DistributorExpenses {
    private final JdbcClient jdbc;
    private final SalesAccess access;
    private final AuditService audit;
    public DistributorExpenses(JdbcClient jdbc, SalesAccess access, AuditService audit) { this.jdbc = jdbc; this.access = access; this.audit = audit; }
    @GetMapping
    public List<Map<String, Object>> list() {
        access.requireOwner("view the account's expenses");
        return jdbc.sql("SELECT * FROM sales.distributor_expenses WHERE customer_id = :c ORDER BY expense_date DESC, created_at DESC LIMIT 500")
                .param("c", access.portalCustomer()).query().listOfRows();
    }
    public record Expense(String category, String description, BigDecimal amount, LocalDate expenseDate,
                          LocalDate dueDate, String reference, String vehicleReg, boolean paid) {}
    @PostMapping
    public Map<String, Object> create(@RequestBody Expense in) {
        access.requirePortal(SalesAccess.PAYING, "record expenses");
        if (in.category() == null || !Set.of("BILL", "TRUCK_FUNDING", "FUEL", "MAINTENANCE", "OTHER").contains(in.category())
                || in.description() == null || in.description().isBlank() || in.description().length() > 500
                || in.amount() == null || in.amount().signum() <= 0 || in.amount().scale() > 2 || in.amount().precision() > 19
                || in.expenseDate() == null || (in.reference() != null && in.reference().length() > 200)
                || (in.vehicleReg() != null && in.vehicleReg().length() > 50)) {
            throw new BusinessRuleException("BAD_EXPENSE", "Provide a category, description, date and positive amount with at most two decimal places.");
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("""
            INSERT INTO sales.distributor_expenses
            (id, customer_id, category, description, amount, expense_date, due_date, reference, vehicle_reg, paid, created_by)
            VALUES (:id, :c, :k, :d, :a, :on, :due, :ref, :reg, :paid, :by)
            """).param("id", id).param("c", access.portalCustomer()).param("k", in.category()).param("d", in.description().trim())
                .param("a", in.amount()).param("on", in.expenseDate()).param("due", in.dueDate()).param("ref", in.reference())
                .param("reg", in.vehicleReg()).param("paid", in.paid()).param("by", access.user().id()).update();
        audit.record("expense.created", "distributor_expense", id, null, Map.of("customerId", access.portalCustomer(),
                "category", in.category(), "amount", in.amount(), "expenseDate", in.expenseDate(), "paid", in.paid()));
        return Map.of("id", id);
    }
    @PostMapping("/{id}/paid")
    public Map<String, Object> paid(@PathVariable UUID id) {
        access.requirePortal(SalesAccess.PAYING, "mark expenses paid");
        Map<String, Object> before = jdbc.sql("SELECT amount, paid FROM sales.distributor_expenses WHERE id = :id AND customer_id = :c")
                .param("id", id).param("c", access.portalCustomer()).query().listOfRows().stream().findFirst().orElse(null);
        int changed = jdbc.sql("UPDATE sales.distributor_expenses SET paid = true WHERE id = :id AND customer_id = :c")
                .param("id", id).param("c", access.portalCustomer()).update();
        if (changed == 0) throw new BusinessRuleException("EXPENSE_NOT_FOUND", "Expense not found.");
        audit.record("expense.paid", "distributor_expense", id, before, Map.of("amount", before.get("amount"), "paid", true));
        return Map.of("id", id, "paid", true);
    }
}
