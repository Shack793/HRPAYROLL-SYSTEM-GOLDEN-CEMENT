package com.pms.finance.payables;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/** Payables operations for the integration endpoints (Inventory and Payments modules). */
public interface PayablesApi {

    /** Goods received by Inventory: Dr inventory, Cr goods received not invoiced. Idempotent by GRN number. */
    UUID receiveGoods(GoodsReceived grn);

    /** The Payments module paid a payment-run item. */
    void confirmPayout(UUID runItemId, String payoutRef, OffsetDateTime paidAt);

    List<String> OPERATIONS_CATEGORIES = List.of("RAW_MATERIAL", "PACKAGING", "LOGISTICS");

    UUID addOperationsSupplier(SupplierProfile profile);

    void updateSupplierProfile(UUID supplierId, SupplierProfile profile);

    void setSupplierStatus(UUID supplierId, String status);

    record SupplierProfile(String name, String category, String tin, String phone, String email, String address) {
    }

    /** {@code ticketNo}: the weighbridge ticket it was weighed on, when it came through the weighbridge. */
    record GoodsReceived(String grnNo, String poRef, String supplierRef, LocalDate receivedOn, String currency,
                         String inventory, List<ReceivedLine> lines, String ticketNo) {

        public GoodsReceived(String grnNo, String poRef, String supplierRef, LocalDate receivedOn, String currency,
                             String inventory, List<ReceivedLine> lines) {
            this(grnNo, poRef, supplierRef, receivedOn, currency, inventory, lines, null);
        }

        public record ReceivedLine(String sku, String description, BigDecimal quantity, String uom, BigDecimal unitCost) {
        }
    }

    @Externalized("finance.events::payout.requested")
    record PayoutRequested(UUID eventId, UUID runItemId, String runNo, UUID supplierId, String supplierName,
                           String billNo, String supplierInvoiceNo, String currency, BigDecimal amount,
                           String bankName, String bankAccount, String momoNumber, OffsetDateTime occurredAt) {
    }
}
