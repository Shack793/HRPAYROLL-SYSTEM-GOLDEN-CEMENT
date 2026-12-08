package com.pms.finance.weighbridge.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.sales.SalesEvents;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Sales decides a held cement truck: released, its ticket is finished; sent back to reload, the ticket
 * closes and a new one continues on the same empty weight, ready for the next weigh-out.
 */
@Component
class SalesFollowUp {

    private static final CurrentUser ACTOR = CurrentUser.system("Weighbridge");

    private final Tickets tickets;

    SalesFollowUp(Tickets tickets) {
        this.tickets = tickets;
    }

    @ApplicationModuleListener
    void on(SalesEvents.LoadingSlipChanged e) {
        if ("DISPATCHED".equals(e.status())) {
            CurrentUserProvider.runAs(ACTOR, () -> {
                tickets.slipDispatched(e.slipId());
                return null;
            });
        } else if ("WEIGHED_IN".equals(e.status())) {
            CurrentUserProvider.runAs(ACTOR, () -> {
                tickets.slipReloaded(e.slipId());
                return null;
            });
        }
    }
}
