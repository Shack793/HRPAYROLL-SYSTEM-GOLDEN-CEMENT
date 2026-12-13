package com.pms.finance.supply.internal;

import com.pms.finance.inventory.InventoryEvents;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/** Each raw-material receipt that goes into the store joins its bulk discharge, when it is clear which one. */
@Component
class ReceiptMatcher {

    private static final CurrentUser ACTOR = CurrentUser.system("Supply: loads matched on receipt");

    private final Discharges discharges;

    ReceiptMatcher(Discharges discharges) {
        this.discharges = discharges;
    }

    @ApplicationModuleListener
    void on(InventoryEvents.RawMaterialReceived e) {
        CurrentUserProvider.runAs(ACTOR, () -> discharges.match(e.ticketId()));
    }
}
