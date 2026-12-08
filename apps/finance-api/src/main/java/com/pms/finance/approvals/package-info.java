/**
 * Approvals: maker-checker for every sensitive action (credit notes, write-offs, refunds, manual
 * journals, period reopening, credit overrides, price lists, supplier bills, payment runs, credit
 * limit changes). Modules submit requests through {@link com.pms.finance.approvals.ApprovalsApi} and
 * implement {@link com.pms.finance.approvals.ApprovalHandler} to act when a request is decided.
 */
@ApplicationModule(displayName = "Approvals")
package com.pms.finance.approvals;

import org.springframework.modulith.ApplicationModule;
