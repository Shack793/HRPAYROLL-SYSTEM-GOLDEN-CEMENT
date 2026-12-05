package com.pms.finance.allocation.internal;

import com.pms.finance.allocation.internal.AllocationDesk.HeldOrder;
import com.pms.finance.allocation.internal.AllocationDesk.Inv;
import com.pms.finance.allocation.internal.AllocationDesk.Plan;
import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.creditcontrol.CreditControlApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.receivables.ReceivablesApi;
import com.pms.finance.receivables.ReceivablesApi.AppliedBatch;
import com.pms.finance.receivables.ReceivablesApi.CreditLine;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * What the cash allocation desk changes: applying credit (never the money held for trucks being loaded), settle-all,
 * undo (directly the same day, through Approvals after that), the nightly auto-apply and who has it.
 */
@Service
public class AllocationService implements ApprovalHandler {

    private static final Logger log = LoggerFactory.getLogger(AllocationService.class);
    private static final CurrentUser AUTO = CurrentUser.system("Nightly auto-apply");

    private final JdbcClient jdbc;
    private final ReceivablesApi receivables;
    private final CreditControlApi credit;
    private final ApprovalsApi approvals;
    private final AllocationDesk desk;
    private final AuditService audit;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final TransactionTemplate each;

    public AllocationService(JdbcClient jdbc, ReceivablesApi receivables, CreditControlApi credit, ApprovalsApi approvals,
                             AllocationDesk desk, AuditService audit, FinanceClock clock, FinanceProperties properties,
                             PlatformTransactionManager txManager) {
        this.jdbc = jdbc;
        this.receivables = receivables;
        this.credit = credit;
        this.approvals = approvals;
        this.desk = desk;
        this.audit = audit;
        this.clock = clock;
        this.properties = properties;
        this.each = new TransactionTemplate(txManager);
        this.each.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    /** Credit free to apply: what the customer has paid in, less what held orders keep for trucks being loaded. */
    BigDecimal free(UUID customerId) {
        return receivables.depositBalance(customerId).subtract(credit.reservedDeposits(customerId)).max(BigDecimal.ZERO);
    }

    @Transactional
    public Map<String, Object> apply(UUID customerId, List<CreditLine> lines, String strategy) {
        String s = strategy == null || !AllocationDesk.STRATEGIES.contains(strategy.toUpperCase()) ? "MANUAL" : strategy.toUpperCase();
        List<HeldOrder> heldBefore = desk.heldOrders(List.of(customerId)).getOrDefault(customerId, List.of());
        AppliedBatch b = receivables.applyCredit(customerId, lines, free(customerId), s, false);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("batchId", b.id());
        out.put("batchNo", b.batchNo());
        out.put("applied", b.amount());
        out.put("invoices", b.invoices());
        out.put("creditLeft", b.creditLeft());
        out.put("heldOrders", heldBefore.stream().map(h -> Map.of("id", h.id(), "orderNo", h.orderNo(), "total", h.total(),
                "prepayment", h.prepayment())).toList());
        return out;
    }

    /** Applies the plans the user reviewed, each distributor on its own: one that fails doesn't stop the others. */
    public Map<String, Object> settleAll(List<CustomerPlan> plans) {
        if (plans == null || plans.isEmpty()) {
            throw new BusinessRuleException("NOTHING_TO_APPLY", "Choose the distributors to settle.");
        }
        List<Map<String, Object>> results = new ArrayList<>();
        BigDecimal applied = BigDecimal.ZERO;
        int ok = 0;
        for (CustomerPlan p : plans) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("customerId", p.customerId());
            try {
                AppliedBatch b = each.execute(tx -> receivables.applyCredit(p.customerId(), p.lines(), free(p.customerId()), "SETTLE_ALL", false));
                r.put("ok", true);
                r.put("batchNo", b.batchNo());
                r.put("applied", b.amount());
                applied = applied.add(b.amount());
                ok++;
            } catch (BusinessRuleException | NotFoundException e) {
                r.put("ok", false);
                r.put("error", e.getMessage());
            }
            results.add(r);
        }
        if (ok > 0) {
            Map<String, Object> summary = Map.of("distributors", ok, "amount", applied.toPlainString());
            each.executeWithoutResult(tx -> audit.record("credit.settle_all", "allocation", null, null, summary));
        }
        return Map.of("results", results, "applied", applied, "settled", ok, "failed", plans.size() - ok);
    }

    public record CustomerPlan(UUID customerId, List<CreditLine> lines) {
    }

    /**
     * Undoes an application. The same day the desk does it at once; an earlier day's needs a finance supervisor in
     * Approvals, as the books for that day may already have been looked at.
     */
    @Transactional
    public Map<String, Object> undo(UUID batchId, String reason) {
        Map<String, Object> b = jdbc.sql("""
                SELECT b.batch_no, b.amount, b.created_at, b.undone_at, c.name AS customer_name FROM receivables.allocation_batches b
                JOIN customers.customers c ON c.id = b.customer_id WHERE b.id = :id
                """).param("id", batchId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Credit application", batchId));
        String batchNo = (String) b.get("batch_no");
        if (b.get("undone_at") != null) {
            throw new BusinessRuleException("ALREADY_UNDONE", batchNo + " has already been undone.");
        }
        String why = reason == null ? "" : reason.trim();
        if (why.length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the credit is taken back.");
        }
        LocalDate applied = AllocationDesk.odt(b.get("created_at")).atZoneSameInstant(clock.zone()).toLocalDate();
        if (applied.equals(clock.today())) {
            receivables.undoCreditBatch(batchId, why);
            return Map.of("status", "UNDONE", "batchNo", batchNo);
        }
        if (approvals.pending(ActionTypes.CREDIT_UNAPPLY).stream().anyMatch(p -> batchId.equals(p.subjectId()))) {
            throw new BusinessRuleException("ALREADY_REQUESTED", "Undoing " + batchNo + " is already waiting for approval.");
        }
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.CREDIT_UNAPPLY, "allocation_batch", batchId, batchNo,
                (BigDecimal) b.get("amount"), "Undo credit application " + batchNo + " (" + b.get("customer_name") + "): " + why,
                Map.of("reason", why)));
        return Map.of("status", "REQUESTED", "batchNo", batchNo, "requestNo", t.requestNo());
    }

    @Override
    public String actionType() {
        return ActionTypes.CREDIT_UNAPPLY;
    }

    @Override
    public void approved(Decision d) {
        receivables.undoCreditBatch(d.subjectId(), d.payload().get("reason") + " (approved " + d.requestNo() + ")");
    }

    @Transactional
    public Map<String, Object> setAutoApply(UUID customerId, boolean enabled) {
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO receivables.auto_apply (customer_id, enabled, set_by, set_name, set_at) VALUES (:c, :e, :by, :name, now())
                ON CONFLICT (customer_id) DO UPDATE SET enabled = :e, set_by = :by, set_name = :name, set_at = now()
                """).param("c", customerId).param("e", enabled).param("by", u.id()).param("name", u.label()).update();
        audit.record(enabled ? "credit.auto_apply_on" : "credit.auto_apply_off", "customer", customerId, null, Map.of("enabled", enabled));
        return Map.of("customerId", customerId, "autoApply", enabled);
    }

    /* ---------------------------------------------------------------- nightly auto-apply */

    @Scheduled(cron = "0 0 2 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "allocation.auto-apply")
    public void nightly() {
        if (!properties.jobs().enabled() || SeedFlag.active()) {
            return;
        }
        Map<String, Object> r = runAutoApply();
        log.info("Auto-apply: {} distributors, {} applied", r.get("settled"), r.get("applied"));
    }

    /**
     * For each distributor with auto-apply on: their free credit to the oldest invoices, skipping invoices under a
     * claim. Each in its own transaction, as the system ("Nightly auto-apply").
     */
    public Map<String, Object> runAutoApply() {
        List<UUID> ids = jdbc.sql("SELECT customer_id FROM receivables.auto_apply WHERE enabled").query(UUID.class).list();
        Map<UUID, List<Inv>> invoices = desk.openInvoices(ids);
        BigDecimal applied = BigDecimal.ZERO;
        int settled = 0;
        List<Map<String, Object>> results = new ArrayList<>();
        for (UUID id : ids) {
            List<Inv> open = invoices.getOrDefault(id, List.of());
            if (open.isEmpty()) {
                continue;
            }
            try {
                AppliedBatch b = CurrentUserProvider.runAs(AUTO, () -> each.execute(tx -> {
                    BigDecimal free = free(id);
                    if (free.signum() <= 0) {
                        return null;
                    }
                    Plan plan = desk.oldestFirst(open, free);
                    if (plan.lines().isEmpty()) {
                        return null;
                    }
                    List<CreditLine> lines = plan.lines().stream().map(l -> new CreditLine(l.invoiceId(), l.amount(), null)).toList();
                    return receivables.applyCredit(id, lines, free, "AUTO", true);
                }));
                if (b != null) {
                    applied = applied.add(b.amount());
                    settled++;
                    results.add(Map.of("customerId", id, "batchNo", b.batchNo(), "applied", b.amount()));
                }
            } catch (BusinessRuleException | NotFoundException e) {
                results.add(Map.of("customerId", id, "error", e.getMessage()));
            }
        }
        return Map.of("settled", settled, "applied", Amounts.money(applied), "results", results);
    }
}
