package com.pms.finance.payables;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.modulith.events.Externalized;

/** Payables operations for the integration endpoints (Inventory and Payments modules). */
public interface PayablesApi {

    /** Goods received by Inventory: Dr inventory, Cr goods received not invoiced. Idempotent by GRN number. */
    UUID receiveGoods(GoodsReceived grn);

    /** The Payments module paid a payment-run item. */
    void confirmPayout(UUID runItemId, String payoutRef, OffsetDateTime paidAt);

    List<String> OPERATIONS_CATEGORIES = List.of("RAW_MATERIAL", "PACKAGING", "LOGISTICS");

    List<String> SUPPLIER_CATEGORIES = List.of("RAW_MATERIAL", "ENERGY", "PACKAGING", "SERVICES", "LOGISTICS", "SPARES", "OTHER");

    UUID addOperationsSupplier(SupplierProfile profile);

    void updateSupplierProfile(UUID supplierId, SupplierProfile profile);

    void setSupplierStatus(UUID supplierId, String status);

    record SupplierProfile(String name, String category, String tin, String phone, String email, String address) {
    }

    PurchaseBill billPurchase(PurchaseInvoice invoice);

    Optional<BillState> billState(UUID billId);

    /** The payables sub-ledgers (open bills, advances, goods received not invoiced) against the general ledger at a date. */
    List<SubLedgerTie> tieOut(LocalDate asAt);

    /**
     * Money paid out to suppliers in a currency between two dates: each paid payment-run item (net of withholding tax)
     * and each paid advance. Banking matches these to the money-out lines of the bank statement.
     */
    List<PaidOut> paidOut(String currency, LocalDate from, LocalDate to);

    /**
     * {@code kind}: PAYMENT (a payment-run item; {@code ref} is the run number) or ADVANCE ({@code ref} is the advance number).
     * {@code amount}: what left the bank, in {@code currency}.
     */
    /** A supplier payment ({@code kind} PAYMENT) or advance (ADVANCE) confirmed as paid: Banking looks for it on statements already imported. */
    record SupplierPaymentMade(UUID eventId, String kind, UUID id, String currency) {
    }

    record PaidOut(String kind, UUID id, UUID runId, String ref, String billNo, String payoutRef, UUID supplierId,
                   String supplierName, String ledgerAccount, String currency, BigDecimal amount, LocalDate paidOn,
                   java.time.OffsetDateTime paidAt) {
    }

    /** {@code difference}: ledger less sub-ledger, in cedis. */
    record SubLedgerTie(String area, BigDecimal subLedger, BigDecimal ledger, BigDecimal difference) {
    }

    record PurchaseInvoice(UUID supplierId, String supplierInvoiceNo, LocalDate invoiceDate, LocalDate dueDate, String currency,
                           BigDecimal fxRate, String poRef, String matchNote, List<PurchaseLine> lines) {
    }

    record PurchaseLine(String description, String accountCode, String grnNo, String sku, BigDecimal quantity, BigDecimal unitPrice) {
    }

    record PurchaseBill(UUID billId, String billNo, String status, String matchStatus, BigDecimal total) {
    }

    record BillState(UUID billId, String billNo, String status, String currency, BigDecimal total, BigDecimal paidTotal, BigDecimal creditedTotal,
                     LocalDate dueDate) {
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
