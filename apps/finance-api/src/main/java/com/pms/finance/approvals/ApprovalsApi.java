package com.pms.finance.approvals;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Submit an action for approval. The matching policy decides who may approve it. */
public interface ApprovalsApi {

    /**
     * Creates an approval request inside the caller's transaction. When the policy needs no approver
     * the request is approved at once and the handler runs before this returns.
     */
    Ticket submit(Submission submission);

    /** Withdraws a pending request for a subject (for example when the subject is cancelled). */
    void withdraw(UUID requestId, String reason);

    /** Who signed a request that needs more than one signature, in the order they signed. */
    List<String> signers(UUID requestId);

    Ticket sign(UUID requestId, boolean approve, String note);

    /** Requests of one action type still waiting for a decision, oldest first. */
    List<Pending> pending(String actionType);

    record Pending(UUID id, String requestNo, UUID subjectId, String subjectRef, Map<String, Object> payload) {
    }

    record Submission(String actionType, String subjectType, UUID subjectId, String subjectRef, BigDecimal amount,
                      String summary, Map<String, Object> payload, Map<String, Object> before,
                      Map<String, Object> after) {

        public static Submission of(String actionType, String subjectType, UUID subjectId, String subjectRef,
                                    BigDecimal amount, String summary, Map<String, Object> payload) {
            return new Submission(actionType, subjectType, subjectId, subjectRef, amount, summary, payload, null, null);
        }
    }

    record Ticket(UUID id, String requestNo, String status, String requiredRole) {

        public boolean approved() {
            return "APPROVED".equals(status);
        }
    }
}
