// Listens to the weighbridge: a supplier's weighed-in load attaches to their oldest open order, and a voided ticket is withdrawn from it.
package com.pms.finance.procurement.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.weighbridge.WeighbridgeEvents;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

@Component
class WeighbridgeReceipts {

    private static final CurrentUser ACTOR = CurrentUser.system("Procurement");

    private final Receiving receiving;

    WeighbridgeReceipts(Receiving receiving) {
        this.receiving = receiving;
    }

    @ApplicationModuleListener
    void on(WeighbridgeEvents.MaterialReceived e) {
        CurrentUserProvider.runAs(ACTOR, () -> receiving.attach(e.ticketId(), e.ticketNo(), e.supplierId(), e.itemCode(), e.tonnes(), e.receivedOn()));
    }

    @ApplicationModuleListener
    void on(WeighbridgeEvents.MaterialReceiptVoided e) {
        CurrentUserProvider.runAs(ACTOR, () -> {
            receiving.voidTicket(e.ticketId(), e.reason());
            return null;
        });
    }
}
