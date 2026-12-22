// What procurement shows people: requisitions, quote requests, purchase orders, receipts, invoices, suppliers, files and settings.
package com.pms.finance.procurement;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;

public final class ProcurementViews {

    private ProcurementViews() {
    }

    public record RequisitionView(UUID id, String reqNo, String department, String departmentName, String category, String categoryName, String title,
                                  String reason, LocalDate neededBy, String urgency, String sourceType, String sourceRef, BigDecimal estimatedTotal,
                                  String status, String statusWords, String requesterId, String requesterName, OffsetDateTime createdAt,
                                  String decidedName, OffsetDateTime decidedAt, String decisionNote, String cancelReason, boolean mine,
                                  List<RequisitionLineView> lines, RequisitionBudgetView budget, UUID quoteRequestId, List<PurchaseOrderRef> orders) {
    }

    public record RequisitionLineView(UUID id, int lineNo, String description, BigDecimal quantity, String unit, BigDecimal estUnitPrice,
                                      BigDecimal estimatedAmount, UUID itemId, String itemCode) {
    }

    public record RequisitionBudgetView(String department, String departmentName, int year, BigDecimal budget, BigDecimal committed,
                                        BigDecimal thisRequest, BigDecimal remaining, boolean overBudget) {
    }

    public record PurchaseOrderRef(UUID id, String poNo, String status, String statusWords) {
    }

    public record SupplierScoreView(int receipts, boolean enough, Integer onTimePct, Integer qualityPct, Integer pricePct, Integer score, String band) {
    }

    public record QuoteRequestView(UUID id, String rfqNo, UUID requisitionId, String reqNo, String title, String status, String statusWords,
                                   LocalDate closesOn, String note, OffsetDateTime createdAt, String createdName,
                                   UUID awardedSupplierId, String awardReason, int quotesIn, boolean reasonNeededToAward, List<QuoteView> quotes,
                                   List<RequisitionLineView> lines) {
    }

    public record QuoteView(UUID id, UUID supplierId, String supplierName, String status, String statusWords, String currency,
                            BigDecimal total, BigDecimal totalGhs, boolean lowest, Integer deliveryDays, String paymentTerms, LocalDate validUntil,
                            String note, List<QuotePriceView> prices, SupplierScoreView score) {
    }

    public record QuotePriceView(UUID requisitionLineId, BigDecimal unitPrice) {
    }

    public record PurchaseOrderView(UUID id, String poNo, UUID requisitionId, String reqNo, String title, String department, String category,
                                    String requesterId, UUID supplierId, String supplierName, String status, String statusWords, boolean late,
                                    String currency, BigDecimal fxRate, BigDecimal subtotal, BigDecimal vatRate, BigDecimal vatAmount,
                                    BigDecimal total, BigDecimal totalGhs, BigDecimal estimateGhs, String deliverySite, LocalDate deliverBy,
                                    String incoterm, int paymentTermsDays, BigDecimal advancePct, String terms, String directReason,
                                    String awardReason, String createdName, OffsetDateTime createdAt, String decidedName, OffsetDateTime decidedAt,
                                    String decisionNote, OffsetDateTime issuedAt, String cancelReason, String closeReason,
                                    boolean pdfReady, List<PurchaseOrderLineView> lines, List<PurchaseReceiptView> receipts,
                                    List<PurchaseInvoiceView> invoices) {
    }

    public record PurchaseOrderLineView(UUID id, int lineNo, UUID requisitionLineId, String description, BigDecimal quantity, String unit,
                                        BigDecimal unitPrice, BigDecimal net, UUID itemId, String itemCode, String receiveMethod, BigDecimal received,
                                        BigDecimal rejected, BigDecimal accepted, BigDecimal remaining) {
    }

    public record PurchaseReceiptView(UUID id, String grnNo, String kind, String ticketNo, String deliveryNote, LocalDate receivedOn, String note,
                                      boolean voided, String voidReason, String createdName, OffsetDateTime createdAt,
                                      List<PurchaseReceiptLineView> lines) {
    }

    public record PurchaseReceiptLineView(UUID id, UUID orderLineId, String description, BigDecimal received, BigDecimal rejected, BigDecimal accepted,
                                          String rejectReason, boolean labRejected, UUID invoiceId) {
    }

    public record PurchaseInvoiceView(UUID id, UUID orderId, String poNo, String supplierName, String invoiceNo, LocalDate invoiceDate,
                                      BigDecimal printedTotal, BigDecimal netTotal, BigDecimal vatTotal, String currency, UUID billId, String billNo,
                                      String billStatus, String billStatusWords, BigDecimal billTotal, BigDecimal billPaid, BigDecimal billCredited, BigDecimal billBalance, LocalDate billDueDate,
                                      String matchNote, String createdName, OffsetDateTime createdAt, String status, String holdReasons,
                                      OffsetDateTime supersededAt, String supersededReason, List<PurchaseDeliveryRef> deliveryAppointments) {
    }

    public record PurchaseDeliveryRef(UUID id, String appointmentNo, String vehicleReg, String ticketNo, String grnNo) {}

    public record PurchaseToInvoiceView(UUID orderId, String poNo, UUID supplierId, String supplierName, String currency, BigDecimal vatRate,
                                        List<PurchaseToInvoiceLine> lines) {
    }

    public record PurchaseToInvoiceLine(UUID receiptLineId, UUID orderLineId, String grnNo, LocalDate receivedOn, String ticketNo, String description,
                                        BigDecimal accepted, BigDecimal unitPrice) {
    }

    public record PurchaseInvoiceList(List<PurchaseToInvoiceView> toRecord, List<PurchaseInvoiceView> recorded) {
    }

    public record PurchaseTicketView(UUID ticketId, String ticketNo, UUID supplierId, String supplierName, String material, BigDecimal tonnes,
                                     LocalDate receivedOn) {
    }

    public record PurchaseReceivingView(List<PurchaseOrderView> toDeliver, List<PurchaseOrderView> delivered, List<PurchaseOrderView> weighbridge, List<PurchaseTicketView> tickets) {
    }

    public record SupplierRecordView(UUID id, String code, String name, String category, String tin, String phone, String email, String address,
                               String status, boolean vatRegistered, int termsDays, String contactPerson, String notes, int openOrders,
                               int expiringDocuments, SupplierScoreView score, List<PurchaseFileView> documents, List<PurchaseOrderRef> recentOrders) {
    }

    public record PurchaseFileView(UUID id, String subjectType, UUID subjectId, String kind, String fileName, String contentType, int sizeBytes,
                                   LocalDate expiresOn, boolean expiring, String uploadedName, OffsetDateTime uploadedAt) {
    }

    public record PurchaseSettingsView(BigDecimal smallPurchaseLimit, int quotesRequired, BigDecimal poTolerancePct, BigDecimal priceTolerancePct,
                                       BigDecimal vatRatePct, int year, List<PurchaseBudgetView> budgets, List<PurchaseAccountView> accounts) {
    }

    public record PurchaseStockView(UUID id, String code, String name, String kind, String uom, boolean critical, BigDecimal inStock, BigDecimal inProduction,
                                    BigDecimal reorderLevel, boolean belowReorder) {
    }

    public record PurchasePlanView(List<PurchasePlanOrderView> plans, List<PurchasePlanMaterialView> materials) {
    }

    public record PurchasePlanOrderView(UUID id, String prodNo, String cement, LocalDate plannedFor, BigDecimal plannedTonnes, String status, String statusWords) {
    }

    public record PurchasePlanMaterialView(UUID itemId, String code, String name, String kind, String uom, BigDecimal needed, BigDecimal inStock, BigDecimal shortBy) {
    }

    public record PurchaseBudgetView(String department, String departmentName, int year, BigDecimal amount, BigDecimal committed) {
    }

    public record PurchaseAccountView(String category, String categoryName, String supplierCategory, String accountCode, String accountName) {
    }

    public record PurchaseSummaryView(long toApprove, long toBuy, long quotesOpen, long toIssue, long late, long toReceive,
                                      long toInvoice, long mineReturned) {
    }
}
