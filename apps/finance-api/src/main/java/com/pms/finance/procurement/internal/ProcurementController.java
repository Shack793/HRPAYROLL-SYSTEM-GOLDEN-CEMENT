// Procurement endpoints: requisitions, quotes, purchase orders, receiving, invoices, suppliers, files and settings.
package com.pms.finance.procurement.internal;

import com.pms.finance.procurement.ProcurementInputs.PurchaseAccountInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseBudgetInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseDirectInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseInvoiceInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseNote;
import com.pms.finance.procurement.ProcurementInputs.PurchaseReceiptInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseSettingsInput;
import com.pms.finance.procurement.ProcurementInputs.PurchaseTicketInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteAwardInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRecordInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteRequestInput;
import com.pms.finance.procurement.ProcurementInputs.QuoteSuppliersInput;
import com.pms.finance.procurement.ProcurementInputs.RequisitionInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierCreateInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierContactInput;
import com.pms.finance.procurement.ProcurementInputs.SupplierStatusInput;
import com.pms.finance.procurement.ProcurementViews.PurchaseFileView;
import com.pms.finance.procurement.ProcurementViews.PurchaseInvoiceList;
import com.pms.finance.procurement.ProcurementViews.PurchaseInvoiceView;
import com.pms.finance.procurement.ProcurementViews.PurchaseOrderView;
import com.pms.finance.procurement.ProcurementViews.PurchaseReceivingView;
import com.pms.finance.procurement.ProcurementViews.PurchasePlanView;
import com.pms.finance.procurement.ProcurementViews.PurchaseSettingsView;
import com.pms.finance.procurement.ProcurementViews.PurchaseStockView;
import com.pms.finance.procurement.ProcurementViews.PurchaseSummaryView;
import com.pms.finance.procurement.ProcurementViews.QuoteRequestView;
import com.pms.finance.procurement.ProcurementViews.RequisitionView;
import com.pms.finance.procurement.ProcurementViews.SupplierRecordView;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@Tag(name = "Procurement", description = "Requisitions, quotes, purchase orders, receiving, supplier invoices and suppliers")
@RestController
@RequestMapping("/api/v1/procurement")
@PreAuthorize("hasAnyAuthority('PERM_OPERATIONS_VIEW','PERM_FINANCE_VIEW','PERM_COMPLIANCE_VIEW','PERM_PROCUREMENT_VIEW')")
class ProcurementController {

    private final PurchaseDashboard dashboard;
    private final Requisitions requisitions;
    private final Quotes quotes;
    private final Orders orders;
    private final Receiving receiving;
    private final Invoices invoices;
    private final PurchaseSuppliers suppliers;
    private final PurchaseFiles files;
    private final PurchaseSettings settings;
    private final PurchaseStock stock;

    ProcurementController(PurchaseDashboard dashboard, Requisitions requisitions, Quotes quotes, Orders orders, Receiving receiving, Invoices invoices,
                          PurchaseSuppliers suppliers, PurchaseFiles files, PurchaseSettings settings, PurchaseStock stock) {
        this.dashboard = dashboard;
        this.requisitions = requisitions;
        this.quotes = quotes;
        this.orders = orders;
        this.receiving = receiving;
        this.invoices = invoices;
        this.suppliers = suppliers;
        this.files = files;
        this.settings = settings;
        this.stock = stock;
    }

    @Operation(summary = "The choices the forms offer")
    @GetMapping("/options")
    Map<String, Object> procurementOptions() {
        return dashboard.options();
    }

    @Operation(summary = "The sidebar counts for the signed-in role")
    @GetMapping("/summary")
    PurchaseSummaryView procurementSummary() {
        return dashboard.summary();
    }

    @Operation(summary = "The procurement dashboard")
    @GetMapping("/overview")
    Map<String, Object> procurementOverview() {
        return dashboard.overview();
    }


    @Operation(summary = "Raw materials and packaging in stock against their reorder levels")
    @GetMapping("/stock")
    List<PurchaseStockView> procurementStock() {
        return stock.stock();
    }

    @Operation(summary = "The planned production and the materials it still needs")
    @GetMapping("/production-plan")
    PurchasePlanView procurementProductionPlan() {
        return stock.plan();
    }

    @Operation(summary = "Requisitions: mine, to approve, to buy or all")
    @GetMapping("/requisitions")
    List<RequisitionView> procurementRequisitions(@RequestParam(required = false) String view, @RequestParam(required = false) Integer limit) {
        return requisitions.list(view, limit);
    }

    @Operation(summary = "One requisition with its lines and budget")
    @GetMapping("/requisitions/{id}")
    RequisitionView procurementRequisition(@PathVariable UUID id) {
        return requisitions.get(id);
    }

    @Operation(summary = "Raise a requisition")
    @PostMapping("/requisitions")
    @ResponseStatus(HttpStatus.CREATED)
    RequisitionView procurementRequisitionRaise(@RequestBody RequisitionInput in) {
        return requisitions.create(in);
    }

    @Operation(summary = "Change a returned requisition and send it again")
    @PutMapping("/requisitions/{id}")
    RequisitionView procurementRequisitionResubmit(@PathVariable UUID id, @RequestBody RequisitionInput in) {
        return requisitions.update(id, in);
    }

    @Operation(summary = "The general manager approves a requisition")
    @PostMapping("/requisitions/{id}/approve")
    RequisitionView procurementRequisitionApprove(@PathVariable UUID id, @RequestBody(required = false) PurchaseNote in) {
        return requisitions.approve(id, in);
    }

    @Operation(summary = "The general manager returns a requisition for changes")
    @PostMapping("/requisitions/{id}/return")
    RequisitionView procurementRequisitionReturn(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return requisitions.giveBack(id, in);
    }

    @Operation(summary = "The general manager rejects a requisition")
    @PostMapping("/requisitions/{id}/reject")
    RequisitionView procurementRequisitionReject(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return requisitions.reject(id, in);
    }

    @Operation(summary = "Cancel a requisition")
    @PostMapping("/requisitions/{id}/cancel")
    RequisitionView procurementRequisitionCancel(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return requisitions.cancel(id, in);
    }


    @Operation(summary = "Ask suppliers for quotes on an approved requisition")
    @PostMapping("/requisitions/{id}/quote-request")
    @ResponseStatus(HttpStatus.CREATED)
    QuoteRequestView procurementQuoteRequestOpen(@PathVariable UUID id, @RequestBody QuoteRequestInput in) {
        return quotes.create(id, in);
    }

    @Operation(summary = "Quote requests")
    @GetMapping("/quote-requests")
    List<QuoteRequestView> procurementQuoteRequests(@RequestParam(required = false) String status, @RequestParam(required = false) Integer limit) {
        return quotes.list(status, limit);
    }

    @Operation(summary = "One quote request with the quotes side by side")
    @GetMapping("/quote-requests/{id}")
    QuoteRequestView procurementQuoteRequest(@PathVariable UUID id) {
        return quotes.get(id);
    }

    @Operation(summary = "Ask more suppliers")
    @PostMapping("/quote-requests/{id}/suppliers")
    QuoteRequestView procurementQuoteSuppliers(@PathVariable UUID id, @RequestBody QuoteSuppliersInput in) {
        return quotes.addSuppliers(id, in);
    }

    @Operation(summary = "Record or decline one supplier's quote")
    @PutMapping("/quote-requests/{id}/quotes/{supplierId}")
    QuoteRequestView procurementQuoteRecord(@PathVariable UUID id, @PathVariable UUID supplierId, @RequestBody QuoteRecordInput in) {
        return quotes.record(id, supplierId, in);
    }

    @Operation(summary = "Award the order to a supplier's quote")
    @PostMapping("/quote-requests/{id}/award")
    PurchaseOrderView procurementQuoteAward(@PathVariable UUID id, @RequestBody QuoteAwardInput in) {
        return quotes.award(id, in);
    }

    @Operation(summary = "Cancel a quote request")
    @PostMapping("/quote-requests/{id}/cancel")
    QuoteRequestView procurementQuoteRequestCancel(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return quotes.cancel(id, in);
    }


    @Operation(summary = "Order directly from one supplier, without quotes")
    @PostMapping("/requisitions/{id}/order")
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseOrderView procurementOrderDirect(@PathVariable UUID id, @RequestBody PurchaseDirectInput in) {
        return orders.direct(id, in);
    }

    @Operation(summary = "Purchase orders")
    @GetMapping("/orders")
    List<PurchaseOrderView> procurementOrders(@RequestParam(required = false) String view, @RequestParam(required = false) Integer limit) {
        return orders.list(view, limit);
    }

    @Operation(summary = "One purchase order with its deliveries and invoices")
    @GetMapping("/orders/{id}")
    PurchaseOrderView procurementOrder(@PathVariable UUID id) {
        return orders.get(id);
    }

    @Operation(summary = "The general manager approves an order over the estimate")
    @PostMapping("/orders/{id}/approve")
    PurchaseOrderView procurementOrderApprove(@PathVariable UUID id, @RequestBody(required = false) PurchaseNote in) {
        return orders.approve(id, in);
    }

    @Operation(summary = "The general manager rejects an order")
    @PostMapping("/orders/{id}/reject")
    PurchaseOrderView procurementOrderReject(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return orders.reject(id, in);
    }

    @Operation(summary = "Issue an approved order to the supplier")
    @PostMapping("/orders/{id}/issue")
    PurchaseOrderView procurementOrderIssue(@PathVariable UUID id) {
        return orders.issue(id);
    }

    @Operation(summary = "Cancel an order that has no deliveries")
    @PostMapping("/orders/{id}/cancel")
    PurchaseOrderView procurementOrderCancel(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return orders.cancel(id, in);
    }

    @Operation(summary = "Close a part-delivered order: the rest is no longer expected")
    @PostMapping("/orders/{id}/close")
    PurchaseOrderView procurementOrderClose(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return orders.close(id, in);
    }

    @Operation(summary = "The order as a PDF")
    @GetMapping("/orders/{id}/pdf")
    ResponseEntity<byte[]> procurementOrderPdf(@PathVariable UUID id) {
        Orders.PdfFile pdf = orders.pdf(id);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF).header("Content-Disposition", "inline; filename=\"" + pdf.name() + "\"")
                .header("X-Content-Type-Options", "nosniff").cacheControl(CacheControl.noStore()).body(pdf.bytes());
    }


    @Operation(summary = "What is waiting to be received: store items, services and weighbridge loads")
    @GetMapping("/receiving")
    PurchaseReceivingView procurementReceiving() {
        return receiving.view();
    }

    @Operation(summary = "Record a delivery to the store, or confirm a service")
    @PostMapping("/orders/{id}/receipts")
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseOrderView procurementReceiptRecord(@PathVariable UUID id, @RequestBody PurchaseReceiptInput in) {
        return receiving.receive(id, in);
    }

    @Operation(summary = "Link a weighbridge ticket that did not attach to the order by itself")
    @PostMapping("/orders/{id}/tickets")
    PurchaseOrderView procurementTicketLink(@PathVariable UUID id, @RequestBody PurchaseTicketInput in) {
        return receiving.linkTicket(id, in);
    }


    @Operation(summary = "Supplier invoices to record, or recorded with the state of their bill")
    @GetMapping("/invoices")
    PurchaseInvoiceList procurementInvoices(@RequestParam(required = false) String view) {
        return invoices.list(view);
    }

    @Operation(summary = "Check an invoice on hold against its order again")
    @PostMapping("/invoices/{id}/recheck")
    PurchaseInvoiceView procurementInvoiceRecheck(@PathVariable UUID id) {
        return invoices.recheck(id);
    }

    @Operation(summary = "Reject an invoice on hold and free its deliveries")
    @PostMapping("/invoices/{id}/reject")
    PurchaseInvoiceView procurementInvoiceReject(@PathVariable UUID id, @RequestBody PurchaseNote in) {
        return invoices.reject(id, in);
    }

    @Operation(summary = "The source Procurement invoice for a Finance bill")
    @GetMapping("/invoices/by-bill/{billId}")
    java.util.Optional<PurchaseInvoiceView> procurementInvoiceForBill(@PathVariable UUID billId) {
        return invoices.forBill(billId);
    }

    @Operation(summary = "Release a rejected or void invoice's deliveries for a corrected invoice")
    @PostMapping("/invoices/{id}/release-deliveries")
    PurchaseInvoiceView procurementInvoiceRelease(@PathVariable UUID id, @RequestBody Map<String, String> body) {
        return invoices.releaseDeliveries(id, body.get("reason"));
    }

    @Operation(summary = "Record a supplier invoice against an order and match it")
    @PostMapping("/orders/{id}/invoices")
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseInvoiceView procurementInvoiceRecord(@PathVariable UUID id, @RequestBody PurchaseInvoiceInput in) {
        return invoices.record(id, in);
    }


    @Operation(summary = "Suppliers")
    @GetMapping("/suppliers")
    List<SupplierRecordView> procurementSuppliers(@RequestParam(required = false) String q, @RequestParam(required = false) String status,
                                            @RequestParam(required = false) Integer limit) {
        return suppliers.list(q, status, limit);
    }

    @Operation(summary = "One supplier with documents, orders and score")
    @GetMapping("/suppliers/{id}")
    SupplierRecordView procurementSupplier(@PathVariable UUID id) {
        return suppliers.get(id);
    }

    @Operation(summary = "Add a supplier")
    @PostMapping("/suppliers")
    @ResponseStatus(HttpStatus.CREATED)
    SupplierRecordView procurementSupplierAdd(@RequestBody SupplierCreateInput in) {
        return suppliers.create(in);
    }

    @Operation(summary = "Change a supplier")
    @PatchMapping("/suppliers/{id}")
    SupplierRecordView procurementSupplierChange(@PathVariable UUID id, @RequestBody SupplierCreateInput in) {
        return suppliers.update(id, in);
    }

    @Operation(summary = "Block or unblock a supplier")
    @PostMapping("/suppliers/{id}/status")
    SupplierRecordView procurementSupplierStatus(@PathVariable UUID id, @RequestBody SupplierStatusInput in) {
        return suppliers.setStatus(id, in);
    }

    @Operation(summary = "Save a supplier's contact person and notes")
    @PutMapping("/suppliers/{id}/profile")
    SupplierRecordView procurementSupplierProfile(@PathVariable UUID id, @RequestBody SupplierContactInput in) {
        return suppliers.saveProfile(id, in);
    }


    @Operation(summary = "Attach a scan or photo")
    @PostMapping(path = "/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    PurchaseFileView procurementFileAttach(@RequestParam String subjectType, @RequestParam UUID subjectId, @RequestParam(required = false) String kind,
                                           @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate expiresOn,
                                           @RequestPart("file") MultipartFile file) {
        return files.upload(subjectType, subjectId, kind, expiresOn, file);
    }

    @Operation(summary = "The files on a record")
    @GetMapping("/files")
    List<PurchaseFileView> procurementFiles(@RequestParam UUID subjectId) {
        return files.list(subjectId, false);
    }

    @Operation(summary = "Download a file")
    @GetMapping("/files/{id}")
    ResponseEntity<byte[]> procurementFile(@PathVariable UUID id) {
        return files.download(id);
    }


    @Operation(summary = "Limits, budgets and ledger accounts")
    @GetMapping("/settings")
    PurchaseSettingsView procurementSettings() {
        return settings.view();
    }

    @Operation(summary = "The general manager changes the limits")
    @PutMapping("/settings")
    PurchaseSettingsView procurementSettingsChange(@RequestBody PurchaseSettingsInput in) {
        return settings.update(in);
    }

    @Operation(summary = "The general manager sets a department's budget for a year")
    @PutMapping("/settings/budgets")
    PurchaseSettingsView procurementBudgetSet(@RequestBody PurchaseBudgetInput in) {
        return settings.setBudget(in);
    }

    @Operation(summary = "Set the ledger account a category is billed to")
    @PutMapping("/settings/accounts/{category}")
    PurchaseSettingsView procurementAccountSet(@PathVariable String category, @RequestBody PurchaseAccountInput in) {
        return settings.setAccount(category, in);
    }

    @Operation(summary = "A procurement report as CSV: orders, open orders, deliveries, delivered not invoiced or invoices on hold")
    @GetMapping(path = "/report.csv", produces = "text/csv")
    ResponseEntity<byte[]> procurementReport(@RequestParam(required = false) String kind, @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().contentType(new MediaType("text", "csv", StandardCharsets.UTF_8))
                .header("Content-Disposition", "attachment; filename=\"purchase-orders.csv\"").header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore()).body(dashboard.report(kind, from, to).getBytes(StandardCharsets.UTF_8));
    }
}
