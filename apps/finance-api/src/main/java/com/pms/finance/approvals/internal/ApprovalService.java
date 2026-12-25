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
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.HashSet;
import java.util.Set;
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
                    requested_by, requested_name, approvals_required, co_signer_role, alt_role)
                VALUES (:id, :no, :action, :subjectType, :subjectId, :subjectRef, :amount, :summary,
                    CAST(:payload AS jsonb), CAST(:before AS jsonb), CAST(:after AS jsonb), 'PENDING', :role, :stepUp,
                    :policyId, :by, :byName, :signatures, :coSigner, :altRole)
                """)
                .param("id", id).param("no", no).param("action", s.actionType()).param("subjectType", s.subjectType())
                .param("subjectId", s.subjectId()).param("subjectRef", s.subjectRef()).param("amount", amount)
                .param("summary", s.summary()).param("payload", json.write(s.payload() == null ? Map.of() : s.payload()))
                .param("before", json.write(s.before())).param("after", json.write(s.after()))
                .param("role", policy.requiredRole()).param("stepUp", policy.requireStepUp())
                .param("policyId", policy.id()).param("by", user.id()).param("byName", user.label())
                .param("signatures", policy.requiredRole() == null ? 1 : policy.approvalsRequired()).param("coSigner", policy.coSignerRole())
                .param("altRole", policy.altRole())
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
        boolean approver = approver(user, r);
        if (!approver && !coSigner(user, r)) {
            throw new BusinessRuleException("NOT_APPROVER", "This request needs " + approverText(r) + " to decide it.");
        }
        if (signedBy(user.id()).contains(id)) {
            throw new BusinessRuleException("ALREADY_SIGNED", "You have already signed this request. It waits for the next signature.");
        }
        if (approve && r.requireStepUp() && properties.security().requireStepUp()
                && user.acr().compareTo(properties.security().stepUpAcr()) < 0) {
            throw new BusinessRuleException("STEP_UP_REQUIRED",
                    "Confirm it is you with your authenticator code before approving.");
        }
        if (!approve && (note == null || note.trim().length() < 3)) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the request is rejected.");
        }
        if (approve && r.approvalsRequired() > 1) {
            List<Boolean> earlier = jdbc.sql("SELECT as_approver FROM approvals.signatures WHERE request_id = :r").param("r", id)
                    .query(Boolean.class).list();
            int count = earlier.size() + 1;
            if (count >= r.approvalsRequired() && !approver && !earlier.contains(Boolean.TRUE)) {
                throw new BusinessRuleException("APPROVER_SIGNS_TOO",
                        approverText(r).substring(0, 1).toUpperCase() + approverText(r).substring(1) + " signs this request too: it waits for their signature first.");
            }
            if (count >= r.approvalsRequired() && r.coSignerRole() != null && approver && !earlier.contains(Boolean.FALSE)) {
                throw new BusinessRuleException("CO_SIGNER_SIGNS_TOO",
                        "This request also needs a " + r.coSignerRole().replace('_', ' ') + " co-signature.");
            }
            jdbc.sql("""
                    INSERT INTO approvals.signatures (request_id, signer_id, signer_name, as_approver, note)
                    VALUES (:r, :by, :name, :approver, :note)
                    """).param("r", id).param("by", user.id()).param("name", user.label()).param("approver", approver)
                    .param("note", note).update();
            audit.record("approval.signed", "approval", id, null, Map.of("signature", count, "of", r.approvalsRequired(),
                    "as", approver ? "approver" : "co-signer"));
            if (count < r.approvalsRequired()) {
                return get(id);
            }
        }
        decideInternal(id, approve, note, user);
        return get(id);
    }

    @Override
    @Transactional
    public Ticket sign(UUID requestId, boolean approve, String note) {
        RequestView r = decide(requestId, approve, note);
        return new Ticket(r.id(), r.requestNo(), r.status(), r.requiredRole());
    }

    /** A second signatory: the policy names a role besides the approver's that may sign. */
    private static boolean coSigner(CurrentUser user, RequestView r) {
        return r.approvalsRequired() > 1 && r.coSignerRole() != null && user.roles().contains(r.coSignerRole()) && !approver(user, r);
    }

    /** The final signature: the approver's role (or one above it), or the policy's other approver (the general manager). */
    private static boolean approver(CurrentUser user, RequestView r) {
        return Roles.canApproveAs(user.roles(), r.requiredRole()) || r.altRole() != null && user.roles().contains(r.altRole());
    }

    private static String approverText(RequestView r) {
        String role = r.requiredRole().replace('_', ' ');
        return r.altRole() == null ? "a " + role : "the " + role + " or " + r.altRole().replace('_', ' ');
    }

    /**
     * Finance sees every request. Anyone else sees only the ones they may sign, as approver, other approver or
     * co-signer (the general manager on hold releases and stock changes), and the ones they asked for themselves.
     */
    private static boolean visible(CurrentUser user, RequestView r) {
        return user.has(Permission.FINANCE_VIEW) || user.id().equals(r.requestedBy()) || approver(user, r)
                || r.coSignerRole() != null && user.roles().contains(r.coSignerRole());
    }

    private static boolean canDecide(CurrentUser user, RequestView r, Set<UUID> signed) {
        return "PENDING".equals(r.status()) && !user.id().equals(r.requestedBy()) && !signed.contains(r.id())
                && (approver(user, r) || coSigner(user, r));
    }

    private Set<UUID> signedBy(String userId) {
        return new HashSet<>(jdbc.sql("SELECT request_id FROM approvals.signatures WHERE signer_id = :u").param("u", userId)
                .query(UUID.class).list());
    }

    @Override
    public List<String> signers(UUID requestId) {
        return jdbc.sql("SELECT signer_name FROM approvals.signatures WHERE request_id = :r ORDER BY signed_at, signer_name")
                .param("r", requestId).query(String.class).list();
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
        if (!user.id().equals(r.requestedBy()) && !approver(user, r) && !coSigner(user, r)) {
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
                SELECT id, required_role, require_step_up, approvals_required, co_signer_role, alt_role FROM approvals.policies
                WHERE action_type = :a AND active AND min_amount <= :amt AND (max_amount IS NULL OR :amt < max_amount)
                ORDER BY min_amount DESC LIMIT 1
                """).param("a", actionType).param("amt", amount).query(Policy.class).optional()
                .orElse(new Policy(null, Roles.FINANCE_SUPERVISOR, true, 1, null, null));
    }

    public RequestView get(UUID id) {
        RequestView r = jdbc.sql(SELECT + " WHERE r.id = :id").param("id", id).query(RequestView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Approval request", id));
        CurrentUser user = CurrentUserProvider.current();
        if (user != null && !user.isSystem() && !user.service() && !visible(user, r)) {
            throw NotFoundException.of("Approval request", id);
        }
        return r;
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
                .query(RequestView.class).list().stream().filter(r -> user.service() || visible(user, r)).toList();
        if (decidable) {
            Set<UUID> signed = signedBy(user.id());
            all = all.stream().filter(r -> canDecide(user, r, signed)).toList();
        }
        int limit = PageResult.limit(size);
        int offset = PageResult.offset(page, size);
        List<RequestView> slice = all.stream().skip(offset).limit(limit).toList();
        return new PageResult<>(slice, page == null ? 0 : page, limit, all.size());
    }

    public Map<String, Long> counts() {
        CurrentUser user = CurrentUserProvider.current();
        List<RequestView> pending = jdbc.sql(SELECT + " WHERE r.status = 'PENDING'").query(RequestView.class).list().stream()
                .filter(r -> user.service() || visible(user, r)).toList();
        Set<UUID> signed = signedBy(user.id());
        long forMe = pending.stream().filter(r -> canDecide(user, r, signed)).count();
        long mine = pending.stream().filter(r -> user.id().equals(r.requestedBy())).count();
        return Map.of("pending", (long) pending.size(), "awaitingMe", forMe, "mine", mine);
    }

    /* ---------------------------------------------------------------- policies */

    public List<PolicyView> policies() {
        return jdbc.sql("""
                SELECT id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                       approvals_required, co_signer_role, alt_role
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
        int signatures = in.approvalsRequired() == null ? 1 : in.approvalsRequired();
        if (signatures < 1 || signatures > 3) {
            throw new BusinessRuleException("BAD_SIGNATURES", "A request needs one, two or three signatures.");
        }
        String coSigner = in.coSignerRole() == null || in.coSignerRole().isBlank() ? null : in.coSignerRole();
        if (coSigner != null && !Roles.ALL.contains(coSigner)) {
            throw new BusinessRuleException("UNKNOWN_ROLE", "Unknown role " + coSigner);
        }
        UUID key = id != null ? id : Ids.newId();
        List<PolicyView> before = id == null ? List.of() : policies().stream().filter(p -> p.id().equals(id)).toList();
        jdbc.sql("""
                INSERT INTO approvals.policies (id, action_type, min_amount, max_amount, required_role, require_step_up, description, active,
                    approvals_required, co_signer_role)
                VALUES (:id, :a, :min, :max, :role, :step, :desc, :active, :signatures, :coSigner)
                ON CONFLICT (id) DO UPDATE SET action_type = EXCLUDED.action_type, min_amount = EXCLUDED.min_amount,
                  max_amount = EXCLUDED.max_amount, required_role = EXCLUDED.required_role,
                  require_step_up = EXCLUDED.require_step_up, description = EXCLUDED.description, active = EXCLUDED.active,
                  approvals_required = EXCLUDED.approvals_required, co_signer_role = EXCLUDED.co_signer_role
                """).param("id", key).param("a", in.actionType()).param("min", Amounts.money(in.minAmount()))
                .param("max", in.maxAmount() == null ? null : Amounts.money(in.maxAmount()))
                .param("role", in.requiredRole()).param("step", in.requireStepUp()).param("desc", in.description())
                .param("active", in.active()).param("signatures", signatures).param("coSigner", coSigner).update();
        audit.record("approval.policy.saved", "approval_policy", key, before.isEmpty() ? null : before.getFirst(), in);
        return policies().stream().filter(p -> p.id().equals(key)).findFirst().orElseThrow();
    }

    private static final String SELECT = """
            SELECT r.id, r.request_no, r.action_type, r.subject_type, r.subject_id, r.subject_ref, r.amount, r.summary,
                   r.payload::text AS payload, r.before_state::text AS before_state, r.after_state::text AS after_state,
                   r.status, r.required_role, r.require_step_up, r.requested_by, r.requested_name, r.requested_at,
                   r.decided_by, r.decided_name, r.decided_at, r.decision_note, r.approvals_required, r.co_signer_role, r.alt_role,
                   (SELECT count(*) FROM approvals.signatures s WHERE s.request_id = r.id) AS signature_count,
                   (SELECT string_agg(s.signer_name, ', ' ORDER BY s.signed_at) FROM approvals.signatures s WHERE s.request_id = r.id) AS signed_by
            FROM approvals.requests r""";

    record Policy(UUID id, String requiredRole, boolean requireStepUp, int approvalsRequired, String coSignerRole, String altRole) {
    }

    /** {@code approvalsRequired}: signatures needed, from different people (1 to 3); {@code coSignerRole} may give the extra ones. */
    public record PolicyView(UUID id, String actionType, BigDecimal minAmount, BigDecimal maxAmount,
                             String requiredRole, boolean requireStepUp, String description, boolean active,
                             Integer approvalsRequired, String coSignerRole, String altRole) {
    }

    public record RequestView(UUID id, String requestNo, String actionType, String subjectType, UUID subjectId,
                              String subjectRef, BigDecimal amount, String summary, String payload,
                              String beforeState, String afterState, String status, String requiredRole,
                              boolean requireStepUp, String requestedBy, String requestedName,
                              OffsetDateTime requestedAt, String decidedBy, String decidedName,
                              OffsetDateTime decidedAt, String decisionNote, int approvalsRequired, String coSignerRole,
                              String altRole, int signatureCount, String signedBy) {

        /** As the approver sees it: a second factor is asked for only when this installation enforces step-up. */
        RequestView effective(boolean stepUpEnforced) {
            return stepUpEnforced || !requireStepUp ? this : new RequestView(id, requestNo, actionType, subjectType, subjectId,
                    subjectRef, amount, summary, payload, beforeState, afterState, status, requiredRole, false, requestedBy,
                    requestedName, requestedAt, decidedBy, decidedName, decidedAt, decisionNote, approvalsRequired, coSignerRole,
                    altRole, signatureCount, signedBy);
        }
    }

    @SuppressWarnings("unused")
    private static List<String> noop() {
        return new ArrayList<>();
    }
}
