package com.pms.finance.approvals;

import com.pms.finance.platform.security.CurrentUser;
import java.math.BigDecimal;
import java.util.Map;
import java.util.UUID;

/**
 * Implemented by the module that owns an action type. {@link #approved} runs in the approver's
 * transaction: if it throws (for example because the invoice balance changed since the request),
 * the decision is not recorded and the approver sees the reason.
 */
public interface ApprovalHandler {

    String actionType();

    void approved(Decision decision);

    /** Rejected or withdrawn: put the subject back to where it was. */
    default void rejected(Decision decision) {
    }

    record Decision(UUID requestId, String requestNo, String actionType, String subjectType, UUID subjectId,
                    String subjectRef, BigDecimal amount, Map<String, Object> payload, String outcome,
                    CurrentUser decidedBy, String note) {
    }
}
