package com.pms.finance.billing;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Billing operations other modules rely on. Methods run in the caller's transaction. */
public interface BillingApi {

    IntakeResult ingest(BillableEvent event);

    /**
     * Issues the invoice for a dispatched truck whose items are already recorded but not invoiced (queued when it was weighed
     * out, before trucks were invoiced at the gate). Throws if it still can't be issued.
     */
    IntakeResult invoiceDispatch(String slipNo);

    InvoiceBalance balance(UUID invoiceId);

    /** Locks the invoice row for a settlement (receipt, credit note, write-off). */
    InvoiceBalance lockForSettlement(UUID invoiceId);

    /** Issued invoices with something still owed, oldest first. */
    List<InvoiceBalance> openInvoices(UUID customerId, boolean lock);

    /** Adds to (or with negative amounts takes back from) what has been paid, credited and written off. */
    void settle(UUID invoiceId, BigDecimal paid, BigDecimal credited, BigDecimal writtenOff);

    /** Voids an issued invoice that has no payments: it stays on record and its deliveries can be billed again. */
    void voidInvoice(UUID invoiceId, String reason);

    InvoiceSnapshot snapshot(UUID invoiceId);

    /** Invoices (and debit notes) raised for a sales order, newest first. */
    List<InvoiceBalance> invoicesForOrder(String orderRef);

    /** What the customer owes and what is still to be billed, for credit control. */
    Exposure exposure(UUID customerId, LocalDate today);

    record IntakeResult(List<UUID> billableItemIds, String status, UUID invoiceId, String invoiceNo,
                        BigDecimal estimatedTotal, List<String> warnings) {
    }

    record InvoiceBalance(UUID id, String invoiceNo, String kind, UUID customerId, LocalDate invoiceDate,
                          LocalDate dueDate, BigDecimal subtotal, BigDecimal taxTotal, BigDecimal total,
                          BigDecimal paidTotal, BigDecimal creditedTotal, BigDecimal writtenOffTotal,
                          BigDecimal balance, String status, UUID documentId) {
    }

    record TaxPart(String component, BigDecimal rate, BigDecimal base, BigDecimal amount, String outputAccount) {
    }

    record LinePart(String sku, String description, BigDecimal quantity, String uom, BigDecimal tonnes,
                    BigDecimal unitPrice, BigDecimal net, BigDecimal tax, String revenueAccount, String sourceRef) {
    }

    record InvoiceSnapshot(InvoiceBalance header, String orderRef, String notes, List<TaxPart> taxes,
                           List<LinePart> lines) {
    }

    record Exposure(BigDecimal openBalance, BigDecimal overdueBalance, int oldestOverdueDays, long openInvoices,
                    BigDecimal unbilledEstimate) {
    }
}
