package com.pms.finance.creditcontrol.internal;

import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.creditcontrol.CreditControlApi.CheckRequest;
import com.pms.finance.creditcontrol.CreditControlApi.CreditDecision;
import com.pms.finance.platform.FinanceClock;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@Tag(name = "Credit control")
@RestController
@RequestMapping("/api/v1/credit")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
public class CreditControlController {

    private final CreditControlService service;
    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final HoldReleases holdReleases;

    public CreditControlController(CreditControlService service, JdbcClient jdbc, FinanceClock clock, HoldReleases holdReleases) {
        this.holdReleases = holdReleases;
        this.service = service;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** The desk: every account customer's credit position in one list. */
    @GetMapping("/desk")
    public List<Map<String, Object>> desk(@RequestParam(required = false) String q,
                                          @RequestParam(defaultValue = "false") boolean onlyIssues) {
        List<Map<String, Object>> rows = jdbc.sql("""
                WITH inv AS (
                  SELECT customer_id,
                         sum(total - paid_total - credited_total - written_off_total) AS open_balance,
                         sum(total - paid_total - credited_total - written_off_total) FILTER (WHERE due_date < :today) AS overdue,
                         max(:today - due_date) FILTER (WHERE due_date < :today) AS oldest_overdue_days
                  FROM billing.invoices WHERE status IN ('ISSUED','PART_PAID') AND kind IN ('INVOICE','DEBIT_NOTE')
                  GROUP BY customer_id),
                unb AS (SELECT customer_id, sum(estimated_total) AS unbilled FROM billing.billable_items
                        WHERE status IN ('UNBILLED','ON_DRAFT') GROUP BY customer_id),
                res AS (SELECT r.customer_id, sum(r.remaining) AS reserved FROM creditcontrol.reservations r
                        JOIN customers.customers rc ON rc.id = r.customer_id
                        WHERE r.status = 'ACTIVE' AND r.expires_at > now()
                          AND r.funding = CASE WHEN rc.account_type IN ('PREPAID','CASH') THEN 'DEPOSIT' ELSE 'CREDIT' END
                        GROUP BY r.customer_id),
                dep AS (SELECT customer_id, sum(credit) - sum(debit) AS deposits FROM ledger.journal_lines
                        WHERE account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'customer_deposits') AND customer_id IS NOT NULL
                        GROUP BY customer_id),
                hold AS (SELECT customer_id, string_agg(reason, ',') AS hold_reasons FROM creditcontrol.holds WHERE active GROUP BY customer_id)
                SELECT c.id, c.code, c.name, c.segment, c.account_type, c.credit_limit, c.status, c.terms_days,
                       coalesce(inv.open_balance, 0) AS open_balance, coalesce(inv.overdue, 0) AS overdue,
                       coalesce(inv.oldest_overdue_days, 0) AS oldest_overdue_days, coalesce(unb.unbilled, 0) AS unbilled,
                       coalesce(res.reserved, 0) AS reserved, coalesce(dep.deposits, 0) AS deposits, hold.hold_reasons,
                       coalesce(inv.open_balance, 0) + coalesce(unb.unbilled, 0) + coalesce(res.reserved, 0) AS exposure
                FROM customers.customers c
                LEFT JOIN inv ON inv.customer_id = c.id LEFT JOIN unb ON unb.customer_id = c.id
                LEFT JOIN res ON res.customer_id = c.id LEFT JOIN dep ON dep.customer_id = c.id
                LEFT JOIN hold ON hold.customer_id = c.id
                WHERE c.status <> 'CLOSED' AND (CAST(:q AS text) IS NULL OR c.name ILIKE :q OR c.code ILIKE :q)
                ORDER BY hold.hold_reasons IS NULL, coalesce(inv.overdue, 0) DESC, c.name
                """).param("today", clock.today()).param("q", q == null || q.isBlank() ? null : "%" + q.trim() + "%")
                .query().listOfRows();
        rows.forEach(r -> {
            BigDecimal limit = (BigDecimal) r.get("credit_limit");
            BigDecimal exposure = (BigDecimal) r.get("exposure");
            boolean account = "ACCOUNT".equals(r.get("account_type"));
            BigDecimal available = account ? limit.subtract(exposure) : ((BigDecimal) r.get("deposits")).subtract((BigDecimal) r.get("reserved"));
            r.put("available", available);
            r.put("utilisation", account && limit.signum() > 0
                    ? exposure.multiply(BigDecimal.valueOf(100)).divide(limit, 1, java.math.RoundingMode.HALF_UP) : null);
        });
        if (onlyIssues) {
            rows.removeIf(r -> r.get("hold_reasons") == null && ((BigDecimal) r.get("overdue")).signum() == 0
                    && ((BigDecimal) r.get("available")).signum() >= 0);
        }
        return rows;
    }

    @PostMapping("/checks")
    @PreAuthorize("hasAuthority('PERM_CREDIT_CONTROL') or hasAuthority('PERM_BILLING_RUN')")
    public CreditDecision check(@Valid @RequestBody CheckRequest in) {
        return service.check(in);
    }

    @GetMapping("/checks")
    public List<Map<String, Object>> checks(@RequestParam(required = false) UUID customerId,
                                            @RequestParam(required = false) String decision) {
        return jdbc.sql("""
                SELECT k.id, k.customer_id, c.name AS customer_name, k.order_ref, k.amount, k.decision, k.reasons,
                       k.credit_limit, k.exposure, k.available, k.reservation_id, k.requested_by, k.created_at
                FROM creditcontrol.checks k JOIN customers.customers c ON c.id = k.customer_id
                WHERE (CAST(:c AS uuid) IS NULL OR k.customer_id = :c) AND (CAST(:d AS text) IS NULL OR k.decision = :d)
                ORDER BY k.created_at DESC LIMIT 200
                """).param("c", customerId).param("d", decision).query().listOfRows();
    }

    @GetMapping("/reservations")
    public List<Map<String, Object>> reservations(@RequestParam(required = false) UUID customerId) {
        return jdbc.sql("""
                SELECT r.id, r.customer_id, c.name AS customer_name, r.order_ref, r.amount, r.remaining, r.status, r.expires_at,
                       r.created_at, r.consumed_at, r.funding
                FROM creditcontrol.reservations r JOIN customers.customers c ON c.id = r.customer_id
                WHERE (CAST(:c AS uuid) IS NULL OR r.customer_id = :c)
                ORDER BY (r.status = 'ACTIVE') DESC, r.created_at DESC LIMIT 200
                """).param("c", customerId).query().listOfRows();
    }

    @PostMapping("/reservations/{id}/release")
    @PreAuthorize("hasAuthority('PERM_CREDIT_CONTROL')")
    public void release(@PathVariable UUID id) {
        service.releaseReservation(id);
    }

    @GetMapping("/holds")
    public List<Map<String, Object>> holds(@RequestParam(defaultValue = "true") boolean active) {
        return jdbc.sql("""
                SELECT h.id, h.customer_id, c.name AS customer_name, c.code AS customer_code, h.reason, h.note, h.active,
                       h.placed_name, h.placed_at, h.released_name, h.released_at, h.release_note,
                       (SELECT a.request_no FROM creditcontrol.hold_releases r JOIN approvals.requests a ON a.id = r.approval_request_id
                        WHERE r.hold_id = h.id AND r.status = 'REQUESTED' LIMIT 1) AS release_request_no
                FROM creditcontrol.holds h JOIN customers.customers c ON c.id = h.customer_id
                WHERE h.active = :a ORDER BY h.placed_at DESC LIMIT 200
                """).param("a", active).query().listOfRows();
    }

    @PostMapping("/holds")
    @PreAuthorize("hasAuthority('PERM_CREDIT_CONTROL')")
    public Map<String, Object> placeHold(@RequestBody HoldInput in) {
        return Map.of("id", service.placeHold(in.customerId(), "MANUAL", in.note()));
    }

    /**
     * Releases a hold, with a reason. The finance manager or general manager releases it now; anyone else's release waits
     * for one of them to approve it ({@code requestNo} is then the approval request).
     */
    @PostMapping("/holds/{id}/release")
    @PreAuthorize("hasAuthority('PERM_CREDIT_CONTROL')")
    public Map<String, Object> releaseHold(@PathVariable UUID id, @RequestBody(required = false) Map<String, String> body) {
        String requestNo = holdReleases.release(id, body == null ? null : body.get("note"));
        Map<String, Object> out = new java.util.LinkedHashMap<>();
        out.put("released", requestNo == null);
        out.put("requestNo", requestNo);
        return out;
    }

    @GetMapping("/overrides")
    public List<Map<String, Object>> overrides() {
        return jdbc.sql("""
                SELECT o.id, o.customer_id, c.name AS customer_name, o.order_ref, o.amount, o.reason, o.status, o.valid_until,
                       o.requested_name, o.created_at, o.decided_name, o.decided_at, o.used_at, o.approval_request_id
                FROM creditcontrol.overrides o JOIN customers.customers c ON c.id = o.customer_id
                ORDER BY o.created_at DESC LIMIT 200
                """).query().listOfRows();
    }

    @PostMapping("/overrides")
    @PreAuthorize("hasAuthority('PERM_CREDIT_CONTROL') or hasAuthority('PERM_BILLING_RUN')")
    public ApprovalsApi.Ticket requestOverride(@RequestBody OverrideInput in) {
        return service.requestOverride(in.customerId(), in.orderRef(), in.amount(), in.reason(), in.validHours());
    }

    public record HoldInput(UUID customerId, String note) {
    }

    public record OverrideInput(UUID customerId, String orderRef, BigDecimal amount, String reason, Integer validHours) {
    }
}
