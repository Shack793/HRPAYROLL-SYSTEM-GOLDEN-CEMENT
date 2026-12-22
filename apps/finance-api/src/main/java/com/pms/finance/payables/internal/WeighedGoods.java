package com.pms.finance.payables.internal;

import com.pms.finance.payables.PayablesApi.GoodsReceived;
import com.pms.finance.payables.PayablesApi.GoodsReceived.ReceivedLine;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.weighbridge.WeighbridgeEvents;
import java.math.BigDecimal;
import java.util.List;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

/**
 * Raw material weighed in from a supplier becomes a goods received note (GRN-&lt;ticket no&gt;) with the supplier and the
 * tonnes, valued later by the supplier's bill. The bill is then matched against what the weighbridge weighed.
 */
@Component
class WeighedGoods {

    private static final CurrentUser ACTOR = CurrentUser.system("Weighbridge");

    private final PayablesService payables;

    WeighedGoods(PayablesService payables) {
        this.payables = payables;
    }

    static String grnNo(String ticketNo) {
        return "GRN-" + ticketNo;
    }

    @ApplicationModuleListener
    void on(WeighbridgeEvents.MaterialReceived e) {
        String what = (e.material() != null ? e.material() : "Raw material") + ", weighbridge ticket " + e.ticketNo()
                + (e.waybillNo() != null ? ", waybill " + e.waybillNo() : "");
        CurrentUserProvider.runAs(ACTOR, () -> payables.receiveGoods(new GoodsReceived(grnNo(e.ticketNo()), e.poRef(), e.supplierId().toString(),
                e.receivedOn(), e.currency(), "RAW", List.of(new ReceivedLine(e.itemCode(), what, e.tonnes(), "TONNE", BigDecimal.ZERO)), e.ticketNo())));
    }

    @ApplicationModuleListener
    void on(WeighbridgeEvents.MaterialReceiptVoided e) {
        CurrentUserProvider.runAs(ACTOR, () -> {
            payables.voidGoods(grnNo(e.ticketNo()), "Weighbridge ticket voided: " + e.reason());
            return null;
        });
    }
}
