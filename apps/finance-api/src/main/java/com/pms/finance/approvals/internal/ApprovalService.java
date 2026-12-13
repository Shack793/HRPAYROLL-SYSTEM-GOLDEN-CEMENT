package com.pms.finance.approvals.internal;

import com.pms.finance.approvals.ApprovalEvents;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ApprovalService implements ApprovalsApi {

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final Json json;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final ObjectProvider<ApprovalHandler> handlers;
    private final ApplicationEventPublisher events;

    public ApprovalService(JdbcClient jdbc, NumberSeries numbers, AuditService audit, Json json, FinanceClock clock,
                           FinanceProperties properties, ObjectProvider<ApprovalHandler> handlers,
                           ApplicationEventPublisher events) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.json = json;
        this.clock = clock;
        this.properties = properties;
        this.handlers = handlers;
        this.events = events;
    }

    @Override
    @Transactional
    public Ticket submit(Submission s) {
        handler(s.actionType());
        CurrentUser user = CurrentUserProvider.current();
        BigDecimal amount = s.amount() == null ? Amounts.ZERO : Amounts.money(s.amount());
        Policy policy = policyFor(s.actionType(), amount);
        UUID id = Ids.newId();
        String no = numbers.next("APR", clock.today().getYear());
        jdbc.sql("""
                INSERT INTO approvals.requests (id, request_no, action_type, subject_type, subject_id, subject_ref, amount,
                    summary, payload, before_state, after_state, status, required_role, require_step_up, policy_id,
                    requested_by, requested_name)
                VALUES (:id, :no, :action, :subjectType, :subjectId, :subjectRef, :amount, :summary,
                    CAST(:payload AS jsonb), CAST(:before AS jsonb), CAST(:after AS jsonb), 'PENDING', :role, :stepUp,
                    :policyId, :by, :byName)
                """)
                .param("id", id).param("no", no).param("action", s.actionType()).param("subjectType", s.subjectType())
                .param("subjectId", s.subjectId()).param("subjectRef", s.subjectRef()).param("amount", amount)
                .param("summary", s.summary()).param("payload", json.write(s.payload() == null ? Map.of() : s.payload()))
                .param("before", json.write(s.before())).param("after", json.write(s.after()))
                .param("role", policy.requiredRole()).param("stepUp", policy.requireStepUp())
                .param("policyId", policy.id()).param("by", user.id()).param("byName", user.label())
                .update();
        audit.record("approval.requested", "approval", id, null,
                Map.of("requestNo", no, "action", s.actionType(), "subject", String.valueOf(s.subjectRef()),
                        "amount", amount.toPlainString(), "requiredRole", String.valueOf(policy.requiredRole())));
        if (policy.requiredRole() == null) {
            decideInternal(id, true, "Approved automatically by policy", CurrentUser.system("Approval policy"));
            return new Ticket(id, no, "APPROVED", null);
        }
        events.publishEvent(new ApprovalEvents.Requested(id, no, s.actionType(), s.subjectRef(), amount,
                policy.requiredRole(), user.label()));
        return new Ticket(id, no, "PENDING", policy.requiredRole());
    }

    @Transactional
    public RequestView decide(UUID id, boolean approve, String note) {
        CurrentUser user = CurrentUserProvider.current();
        RequestView r = lock(id);
        if (!"PENDING".equals(r.status())) {
            throw new BusinessRuleException("ALREADY_DECIDED", "This request has already been " + r.status().toLowerCase() + ".");
        }
        if (user.id().equals(r.requestedBy())) {
            throw new BusinessRuleException("OWN_REQUEST", "You cannot approve or reject your own request.");
        }
        if (!Roles.canApproveAs(user.roles(), r.requiredRole())) {
            throw new BusinessRuleException("NOT_APPROVER",
                    "This request needs a " + r.requiredRole().replace('_', ' ') + " to decide it.");
        }
        if (approve && r.requireStepUp() && properties.security().requireStepUp()
                && user.acr().compareTo(properties.security().stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED",
                    "Confirm it is you with your authenticator code before approving.");
        }
        if (!approve && (note == null || note.trim().length() < 3)) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the request is rejected.");
        }
        decideInternal(id, approve, note, user);
        return get(id);
    }

    @Override
    public List<Pending> pending(String actionType) {
        return jdbc.sql("""
                SELECT id, request_no, subject_id, subject_ref, payload::text AS payload FROM approvals.requests
                WHERE status = 'PENDING' AND action_type = :a ORDER BY requested_at
                """).param("a", actionType)
                .query((rs, n) -> new Pending(rs.getObject("id", UUID.class), rs.getString("request_no"),
                        rs.getObject("subject_id", UUID.class), rs.getString("subject_ref"), json.readMap(rs.getString("payload"))))
                .list();
    }

    @Override
    @Transactional
    public void withdraw(UUID requestId, String reason) {
        RequestView r = lock(requestId);
        if (!"PENDING".equals(r.status())) {
            return;
        }
        CurrentUser user = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE approvals.requests SET status = 'CANCELLED', decided_by = :by, decided_name = :name,
                    decided_at = now(), decision_note = :note WHERE id = :id
                """).param("by", user.id()).param("name", user.label()).param("note", reason).param("id", requestId).update();
        audit.record("approval.withdrawn", "approval", requestId, Map.of("status", "PENDING"),
                Map.of("status", "CANCELLED", "reason", String.valueOf(reason)));
        handler(r.actionType()).rejected(decision(r, "CANCELLED", user, reason));
        events.publishEvent(new ApprovalEvents.Decided(requestId, r.requestNo(), r.actionType(), r.subjectRef(),
                "CANCELLED", user.label()));
    }

    /** The requester may withdraw their own pending request. */
    @Transactional
    public RequestView cancel(UUID id, String reason) {
        RequestView r = get(id);
        CurrentUser user = CurrentUserProvider.current();
        if (!user.id().equals(r.requestedBy()) && !Roles.canApproveAs(user.roles(), r.requiredRole())) {
            throw new BusinessRuleException("NOT_REQUESTER", "Only the person who asked, or an approver, can withdraw this request.");
        }
        withdraw(id, reason == null || reason.isBlank() ? "Withdrawn" : reason);
        return get(id);
    }

    private void decideInternal(UUID id, boolean approve, String note, CurrentUser user) {
        RequestView r = get(id);
        String outcome = approve ? "APPROVED" : "REJECTED";
        jdbc.sql("""
                UPDATE approvals.requests SET status = :status, decided_by = :by, decided_name = :name, decided_at = now(),
                    decision_note = :note WHERE id = :id AND status = 'PENDING'
                """).param("status", outcome).param("by", user.id()).param("name", user.label())
                .param("note", note).param("id", id).update();
        audit.record(approve ? "approval.approved" : "approval.rejected", "approval", id, Map.of("status", "PENDING"),
                Map.of("status", outcome, "note", String.valueOf(note)));
        ApprovalHandler handler = handler(r.actionType());
        ApprovalHandler.Decision decision = decision(r, outcome, user, note);
        if (approve) {
            handler.approved(decision);
        } else {
            handler.rejected(decision);
        }
        events.publishEvent(new ApprovalEvents.Decided(id, r.requestNo(), r.actionType(), r.subjectRef(), outcome,
                user.label()));
    }

    private ApprovalHandler.Decision decision(RequestView r, String outcome, CurrentUser user, String note) {
        return new ApprovalHandler.Decision(r.id(), r.requestNo(), r.actionType(), r.subjectType(), r.subjectId(),
                r.subjectRef(), r.amount(), json.readMap(r.payload()), outcome, user, note);
    }

    private ApprovalHandler handler(String actionType) {
        return handlers.stream().filter(h -> h.actionType().equals(actionType)).findFirst()
                .orElseThrow(() -> new IllegalStateException("No approval handler for " + actionType));
    }

    private Policy policyFor(String actionType, BigDecimal amount) {
        return jdbc.sql("""
                SELECT id, required_role, require_step_up FROM approvals.policies
                WHERE action_type = :a AND active AND min_amount <= :amt AND (max_amount IS NULL OR :amt < max_amount)
                ORDER BY min_amount DESC LIMIT 1
                """).param("a", actionType).param("amt", amount).query(Policy.class).optional()
                .orElse(new Policy(null, Roles.FINANCE_SUPERVISOR, true));
    }

    public RequestView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).query(RequestView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Approval request", id));
    }

    private RequestView lock(UUID id) {
        jdbc.sql("SELECT id FROM approvals.requests WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class)
                .optional().orElseThrow(() -> NotFoundException.of("Approval request", id));
        return get(id);
    }

    public PageResult<RequestView> list(String status, String actionType, boolean mine, boolean decidable,
                                        Integer page, Integer size) {
        CurrentUser user = CurrentUserProvider.current();
        StringBuilder where = new StringBuilder(" WHERE 1=1");
        Map<String, Object> args = new LinkedHashMap<>();
        if (status != null && !status.isBlank()) {
            where.append(" AND r.status = :status");
            args.put("status", status);
        }
        if (actionType != null && !actionType.isBlank()) {
            where.append(" AND r.action_type = :action");
            args.put("action", actionType);
        }
        if (mine) {
            where.append(" AND r.requested_by = :me");
            args.put("me", user.id());
        }
        List<RequestView> all = jdbc.sql(SELECT + where + " ORDER BY r.requested_at DESC, r.id DESC").params(args)
                .query(RequestView.class).list();
        if (decidable) {
            all = all.stream().filter(r -> "PENDING".equals(r.status()) && !user.id().equals(r.requestedBy())
                    && Roles.canApproveAs(user.roles(), r.requiredRole())).toList();
        }
        int limit = PageResult.limit(size);
        int offset = PageResult.offset(page, size);
        List<RequestView> slice = all.stream().skip(offset).limit(limit).toList();
        return new PageResult<>(slice, page == null ? 0 : page, limit, all.size());
    }

    public Map<String, Long> counts() {
        CurrentUser user = CurrentUserProvider.current();
        List<RequestView> pending = jdbc.sql(SELECT + " WHERE r.status = 'PENDING'").query(RequestView.class).list();
        long forMe = pending.stream().filter(r -> !user.id().equals(r.requestedBy())
                && Roles.canApproveAs(user.roles(), r.requiredRole())).count();
        long mine = pending.stream().filter(r -> user.id().equals(r.requestedBy())).count();
        return Map.of("pending", (long) pending.size(), "awaitingMe", forMe, "mine", mine);
    }

    /* ---------------------------------------------------------------- policies */

    public List<PolicyView> policies() {
        return jdbc.sql("""
                SELECT id, action_type, min_amount, max_amount, required_role, require_step_up, description, active
                FROM approvals.policies ORDER BY action_type, min_amount
                """).query(PolicyView.class).list();
    }

    @Transactional
    public PolicyView savePolicy(UUID id, PolicyView in) {
        if (!com.pms.finance.approvals.ActionTypes.ALL.contains(in.actionType())) {
            throw new BusinessRuleException("UNKNOWN_ACTION", "Unknown action type " + in.actionType());
        }
        if (in.requiredRole() != null && !Roles.ALL.contains(in.requiredRole())) {
            throw new BusinessRuleException("UNKNOWN_ROLE", "Unknown role " + in.requiredRole());
        }
        UUID key = id != null ? id : Ids.newId();
        List<PolicyView> before = id == null ? List.of() : policies().stream().filter(p -> p.id().equals(id)).toList();
        jdbc.sql("""
                INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active)
                VALUES (:id, :a, :min, :max, :role, :step, :desc, :active)
                ON CONFLICT (id) DO UPDATE SET action_type = EXCLUDED.action_type, min_amount = EXCLUDED.min_amount,
                  max_amount = EXCLUDED.max_amount, required_role = EXCLUDED.required_role,
                  require_step_up = EXCLUDED.require_step_up, description = EXCLUDED.description, active = EXCLUDED.active
                """).param("id", key).param("a", in.actionType()).param("min", Amounts.money(in.minAmount()))
                .param("max", in.maxAmount() == null ? null : Amounts.money(in.maxAmount()))
                .param("role", in.requiredRole()).param("step", in.requireStepUp()).param("desc", in.description())
                .param("active", in.active()).update();
        audit.record("approval.policy.saved", "approval_policy", key, before.isEmpty() ? null : before.getFirst(), in);
        return policies().stream().filter(p -> p.id().equals(key)).findFirst().orElseThrow();
    }

    private static final String SELECT = """
            SELECT r.id, r.request_no, r.action_type, r.subject_type, r.subject_id, r.subject_ref, r.amount, r.summary,
                   r.payload::text AS payload, r.before_state::text AS before_state, r.after_state::text AS after_state,
                   r.status, r.required_role, r.require_step_up, r.requested_by, r.requested_name, r.requested_at,
                   r.decided_by, r.decided_name, r.decided_at, r.decision_note
            FROM approvals.requests r""";

    record Policy(UUID id, String requiredRole, boolean requireStepUp) {
    }

    public record PolicyView(UUID id, String actionType, BigDecimal minAmount, BigDecimal maxAmount,
                             String requiredRole, boolean requireStepUp, String description, boolean active) {
    }

    public record RequestView(UUID id, String requestNo, String actionType, String subjectType, UUID subjectId,
                              String subjectRef, BigDecimal amount, String summary, String payload,
                              String beforeState, String afterState, String status, String requiredRole,
                              boolean requireStepUp, String requestedBy, String requestedName,
                              OffsetDateTime requestedAt, String decidedBy, String decidedName,
                              OffsetDateTime decidedAt, String decisionNote) {

        /** As the approver sees it: a second factor is asked for only when this installation enforces step-up. */
        RequestView effective(boolean stepUpEnforced) {
            return stepUpEnforced || !requireStepUp ? this : new RequestView(id, requestNo, actionType, subjectType, subjectId,
                    subjectRef, amount, summary, payload, beforeState, afterState, status, requiredRole, false, requestedBy,
                    requestedName, requestedAt, decidedBy, decidedName, decidedAt, decisionNote);
        }
    }

    @SuppressWarnings("unused")
    private static List<String> noop() {
        return new ArrayList<>();
    }
}
