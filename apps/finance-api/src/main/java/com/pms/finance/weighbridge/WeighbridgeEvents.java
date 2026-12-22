package com.pms.finance.weighbridge;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.UUID;

/** What the weighbridge tells the rest of the system. Published in the ticket's transaction. */
public final class WeighbridgeEvents {

    private WeighbridgeEvents() {
    }

    /** A supplier's raw material was weighed in and taken into the store: what finance records as goods received. */
    public record MaterialReceived(UUID ticketId, String ticketNo, UUID supplierId, String itemCode, String material, BigDecimal tonnes,
                                   LocalDate receivedOn, String waybillNo, String poRef, String currency) {
        public MaterialReceived(UUID ticketId, String ticketNo, UUID supplierId, String itemCode, String material, BigDecimal tonnes,
                                LocalDate receivedOn, String waybillNo) {
            this(ticketId,ticketNo,supplierId,itemCode,material,tonnes,receivedOn,waybillNo,null,null);
        }
    }

    /** A received ticket was voided, so what it brought in is withdrawn (a corrected ticket, if any, is received on its own). */
    public record MaterialReceiptVoided(UUID ticketId, String ticketNo, String reason) {
    }
}
