// What people send to procurement: requisitions, quotes, order terms, receipts, invoices, supplier details and settings.
package com.pms.finance.procurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

public final class ProcurementInputs {

    private ProcurementInputs() {
    }

    public record RequisitionInput(String title, String department, String category, String reason, LocalDate neededBy, String urgency,
                                   String sourceType, String sourceRef, List<RequisitionLineInput> lines) {
    }

    public record RequisitionLineInput(String description, BigDecimal quantity, String unit, BigDecimal estUnitPrice, UUID itemId) {
    }

    public record PurchaseNote(String note) {
    }

    public record QuoteRequestInput(List<UUID> supplierIds, LocalDate closesOn, String note) {
    }

    public record QuoteSuppliersInput(List<UUID> supplierIds) {
    }

    public record QuoteRecordInput(boolean declined, String currency, Integer deliveryDays, String paymentTerms, LocalDate validUntil, String note,
                                   List<QuotePriceInput> prices) {
    }

    public record QuotePriceInput(UUID requisitionLineId, BigDecimal unitPrice) {
    }

    public record PurchaseTermsInput(String currency, BigDecimal fxRate, String deliverySite, LocalDate deliverBy, String incoterm,
                                     Integer paymentTermsDays, BigDecimal advancePct, String terms, List<PurchaseLineInput> lines) {
    }

    public record PurchaseLineInput(UUID requisitionLineId, BigDecimal quantity, BigDecimal unitPrice, String receiveMethod) {
    }

    public record QuoteAwardInput(UUID supplierId, String reason, PurchaseTermsInput terms) {
    }

    public record PurchaseDirectInput(UUID supplierId, String reason, PurchaseTermsInput terms) {
    }

    public record PurchaseReceiptInput(String deliveryNote, LocalDate receivedOn, String note, List<PurchaseReceiptLineInput> lines, UUID deliveryAppointmentId) {
        public PurchaseReceiptInput(String deliveryNote, LocalDate receivedOn, String note, List<PurchaseReceiptLineInput> lines) {
            this(deliveryNote,receivedOn,note,lines,null);
        }
    }

    public record PurchaseReceiptLineInput(UUID orderLineId, BigDecimal received, BigDecimal rejected, String rejectReason) {
    }

    public record PurchaseTicketInput(UUID ticketId) {
    }

    public record PurchaseInvoiceInput(String invoiceNo, LocalDate invoiceDate, BigDecimal printedTotal, List<UUID> receiptLineIds,
                                       List<PurchaseInvoicePriceInput> prices, UUID invoiceId) {
    }

    public record PurchaseInvoicePriceInput(UUID orderLineId, BigDecimal unitPrice) {
    }

    public record SupplierCreateInput(String name, String category, String tin, String phone, String email, String address) {
    }

    public record SupplierStatusInput(String status) {
    }

    public record SupplierContactInput(String contactPerson, String notes) {
    }

    public record PurchaseSettingsInput(BigDecimal smallPurchaseLimit, Integer quotesRequired, BigDecimal poTolerancePct, BigDecimal priceTolerancePct) {
    }

    public record PurchaseBudgetInput(String department, Integer year, BigDecimal amount) {
    }

    public record PurchaseAccountInput(String accountCode) {
    }
}
