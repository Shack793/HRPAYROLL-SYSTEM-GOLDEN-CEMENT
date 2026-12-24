// What finance and the general manager's second signature does to a stock adjustment, a stock count or a dumping request, and to one they reject.
package com.pms.finance.inventory.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import org.springframework.stereotype.Component;

final class StockApprovals {

    private StockApprovals() {
    }

    @Component
    static class Adjustments implements ApprovalHandler {

        private final StockControl control;

        Adjustments(StockControl control) {
            this.control = control;
        }

        @Override
        public String actionType() {
            return ActionTypes.STOCK_ADJUSTMENT;
        }

        @Override
        public void approved(Decision decision) {
            control.adjustmentApproved(decision);
        }

        @Override
        public void rejected(Decision decision) {
            control.adjustmentClosed(decision);
        }
    }

    @Component
    static class Counts implements ApprovalHandler {

        private final StockControl control;

        Counts(StockControl control) {
            this.control = control;
        }

        @Override
        public String actionType() {
            return ActionTypes.STOCK_COUNT;
        }

        @Override
        public void approved(Decision decision) {
            control.countApproved(decision);
        }

        @Override
        public void rejected(Decision decision) {
            control.countClosed(decision);
        }
    }

    @Component
    static class Dumping implements ApprovalHandler {

        private final Disposals disposals;

        Dumping(Disposals disposals) {
            this.disposals = disposals;
        }

        @Override
        public String actionType() {
            return ActionTypes.RAW_MATERIAL_DUMPING;
        }

        @Override
        public void approved(Decision decision) {
            disposals.approved(decision);
        }

        @Override
        public void rejected(Decision decision) {
            disposals.closed(decision);
        }
    }
}
