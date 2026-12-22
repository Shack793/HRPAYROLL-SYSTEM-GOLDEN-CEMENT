package com.pms.finance.customers.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import org.springframework.context.annotation.Lazy;
import org.springframework.stereotype.Component;

/** Approving a new customer makes it active; a rejection leaves it pending, to be corrected and sent again. */
@Component
class CustomerActivation implements ApprovalHandler {

    private final CustomerService customers;

    CustomerActivation(@Lazy CustomerService customers) {
        this.customers = customers;
    }

    @Override
    public String actionType() {
        return ActionTypes.CUSTOMER_ACTIVATION;
    }

    @Override
    public void approved(Decision decision) {
        customers.activate(decision);
    }

    @Override
    public void rejected(Decision decision) {
        customers.activationRejected(decision);
    }

    /** The same, for a distributor account opened from an approved application. */
    @Component
    static class Distributor implements ApprovalHandler {

        private final CustomerService customers;

        Distributor(@Lazy CustomerService customers) {
            this.customers = customers;
        }

        @Override
        public String actionType() {
            return ActionTypes.DISTRIBUTOR_ACTIVATION;
        }

        @Override
        public void approved(Decision decision) {
            customers.activate(decision);
        }

        @Override
        public void rejected(Decision decision) {
            customers.activationRejected(decision);
        }
    }
}
