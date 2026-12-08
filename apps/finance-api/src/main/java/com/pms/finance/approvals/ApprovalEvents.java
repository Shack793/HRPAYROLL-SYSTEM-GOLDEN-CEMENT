package com.pms.finance.approvals;

import java.math.BigDecimal;
import java.util.UUID;

/** Published after an approval request is created or decided (for live screens and notifications). */
public final class ApprovalEvents {

    private ApprovalEvents() {
    }

    public record Requested(UUID requestId, String requestNo, String actionType, String subjectRef, BigDecimal amount,
                            String requiredRole, String requestedBy) {
    }

    public record Decided(UUID requestId, String requestNo, String actionType, String subjectRef, String outcome,
                          String decidedBy) {
    }
}
