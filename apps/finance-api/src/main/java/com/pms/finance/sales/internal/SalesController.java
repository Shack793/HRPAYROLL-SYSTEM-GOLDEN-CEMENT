package com.pms.finance.sales.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.PageResult;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.sales.internal.DistributorService.ActivityInput;
import com.pms.finance.sales.internal.DistributorService.ApplicationInput;
import com.pms.finance.sales.internal.DistributorService.NamedFile;
import com.pms.finance.sales.internal.DistributorService.SiteInput;
import com.pms.finance.sales.internal.DistributorService.TruckInput;
import com.pms.finance.sales.internal.Sales.CatalogItem;
import com.pms.finance.sales.internal.Sales.ClaimView;
import com.pms.finance.sales.internal.Sales.DecisionInput;
import com.pms.finance.sales.internal.Sales.OrderDetail;
import com.pms.finance.sales.internal.Sales.OrderInput;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.Priced;
import com.pms.finance.sales.internal.Sales.TruckAssignment;
import com.pms.finance.staff.StaffApi;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/** The sales team's API: orders and approvals, distributors, the loading plan and the dashboards. */
@Tag(name = "Sales")
@RestController
@RequestMapping("/api/v1/sales")
@PreAuthorize("hasAuthority('PERM_SALES_VIEW')")
public class SalesController {

    private final OrderService orders;
    private final OrderReads reads;
    private final LoadingService loading;
    private final DistributorService distributors;
    private final SalesDashboards dashboards;
    private final SalesDocuments documents;
    private final DocumentsApi docs;
    private final CompanyStock companyStock;
    private final SpecialPrices specialPrices;

    public SalesController(OrderService orders, OrderReads reads, LoadingService loading, DistributorService distributors,
                           SalesDashboards dashboards, SalesDocuments documents, DocumentsApi docs, CompanyStock companyStock,
                           SpecialPrices specialPrices) {
        this.specialPrices = specialPrices;
        this.orders = orders;
        this.reads = reads;
        this.loading = loading;
        this.distributors = distributors;
        this.dashboards = dashboards;
        this.documents = documents;
        this.docs = docs;
        this.companyStock = companyStock;
    }

    /* ================================================================ dashboards */

    @Operation(summary = "The sales manager's overview")
    @GetMapping("/overview")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE') or hasAuthority('PERM_EXECUTIVE_VIEW')")
    public Map<String, Object> overview() {
        return dashboards.overview();
    }

    @Operation(summary = "A sales officer's day: what needs them, today's trucks, follow-ups and the call list")
    @GetMapping("/my-day")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> myDay() {
        return dashboards.myDay();
    }

    @Operation(summary = "Trucks booked for a day, by loading point")
    @GetMapping("/plan")
    public Map<String, Object> plan(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate date) {
        return dashboards.plan(date);
    }

    @Operation(summary = "Each officer's month: target, tonnes, value, active distributors")
    @GetMapping("/team")
    public List<Map<String, Object>> team(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate month) {
        return dashboards.team(month);
    }

    @GetMapping("/counts")
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW') or hasAuthority('PERM_RECEIPTS_RECORD')")
    public Map<String, Object> counts() {
        return reads.counts();
    }

    @GetMapping("/staff")
    public List<StaffApi.Member> salesStaff() {
        return distributors.salesTeam();
    }

    /* ================================================================ orders */

    @GetMapping("/catalog")
    public List<CatalogItem> catalog(@RequestParam UUID customerId) {
        return orders.catalog(customerId);
    }

    @GetMapping("/availability")
    public List<Map<String, Object>> availability(@RequestParam(defaultValue = "21") int days) {
        return reads.availability(days);
    }

    @Operation(summary = "Finished cement: in store, set aside for paid orders, free for new ones, and wanted by orders not paid yet")
    @GetMapping("/stock")
    public List<StockPosition.Line> stock() {
        return reads.stock();
    }

    @Operation(summary = "The sales manager's stock page: all the plant's finished cement, what paid orders have set aside, what is free, "
            + "what unpaid orders want, how fast it leaves and is made, and the orders behind it")
    @GetMapping("/stock/overview")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public Map<String, Object> stockOverview() {
        return companyStock.overview();
    }

    @Operation(summary = "Every bag in and out of the plant's store, newest first (kind: IN, OUT, OUTPUT, DISPATCH, COUNT, ADJUSTMENT...)")
    @GetMapping("/stock/moves")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public PageResult<Map<String, Object>> stockMoves(@RequestParam(required = false) String sku, @RequestParam(required = false) String kind,
                                                      @RequestParam(defaultValue = "0") int page, @RequestParam(required = false) Integer size) {
        return companyStock.moves(sku, kind, page, size == null ? 25 : size);
    }

    @Operation(summary = "Price an order without saving it")
    @PostMapping("/quote")
    public Priced quote(@RequestBody OrderInput in) {
        return orders.quote(in);
    }

    @GetMapping("/orders")
    public PageResult<OrderView> list(@RequestParam(required = false) String status, @RequestParam(required = false) UUID customerId,
                                      @RequestParam(required = false) String q,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                      @RequestParam(required = false) String scope, @RequestParam(required = false) String payment,
                                      @RequestParam(required = false) String collection, @RequestParam(required = false) Integer page,
                                      @RequestParam(required = false) Integer size) {
        return reads.list(status, customerId, q, from, to, scope, payment, collection, page == null ? 0 : Math.max(0, page), PageResult.limit(size));
    }

    @Operation(summary = "Take an order for a distributor (set submit to send it for approval at once)")
    @PostMapping("/orders")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView create(@RequestBody OrderInput in) {
        return orders.create(in);
    }

    @GetMapping("/orders/summary")
    public Map<String, Object> orderSummary(@RequestParam(required = false) String scope) {
        return reads.statusSummary(scope);
    }

    @GetMapping("/orders/{id}")
    public OrderDetail detail(@PathVariable UUID id) {
        return reads.detail(id);
    }

    @PutMapping("/orders/{id}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView update(@PathVariable UUID id, @RequestBody OrderInput in) {
        return orders.update(id, in);
    }

    @PostMapping("/orders/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView submit(@PathVariable UUID id) {
        return orders.submit(id);
    }

    @Operation(summary = "The order's special price request, if any, and whether one can be asked for now")
    @GetMapping("/orders/{id}/special-price")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> specialPrice(@PathVariable UUID id) {
        return specialPrices.view(id);
    }

    @Operation(summary = "Ask for a special price on an order not yet approved: the sales manager reviews, the finance manager approves")
    @PostMapping("/orders/{id}/special-price")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> askSpecialPrice(@PathVariable UUID id, @RequestBody SpecialPrices.RequestInput in) {
        return specialPrices.request(id, in);
    }

    @Operation(summary = "Withdraw the order's special price request that is waiting for approval")
    @PostMapping("/orders/{id}/special-price/withdraw")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> withdrawSpecialPrice(@PathVariable UUID id) {
        return specialPrices.withdraw(id);
    }

    @Operation(summary = "Approve an order, optionally moving the date or loading point; credit or prepaid funds are reserved")
    @PostMapping("/orders/{id}/approve")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderService.Decision approve(@PathVariable UUID id, @RequestBody(required = false) DecisionInput in) {
        return orders.approve(id, in);
    }

    @Operation(summary = "Approve several orders whose checks are all clear")
    @PostMapping("/orders/approve-many")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public List<Map<String, Object>> approveMany(@RequestBody BulkDecision in) {
        if (in == null || in.ids() == null || in.ids().isEmpty()) {
            throw new BusinessRuleException("NOTHING_CHOSEN", "Choose the orders to approve.");
        }
        if (in.ids().size() > 50) {
            throw new BusinessRuleException("TOO_MANY", "Approve up to 50 orders at a time.");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        for (UUID id : in.ids()) {
            Map<String, Object> r = new LinkedHashMap<>();
            r.put("id", id);
            try {
                OrderService.Decision d = orders.approve(id, new DecisionInput(in.note(), null, null));
                r.put("orderNo", d.order().orderNo());
                r.put("status", d.order().status());
                r.put("repriced", d.repriced());
                r.put("message", d.message());
            } catch (RuntimeException e) {
                r.put("status", "FAILED");
                r.put("message", e.getMessage());
            }
            out.add(r);
        }
        return out;
    }

    @PostMapping("/orders/{id}/return")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView returnOrder(@PathVariable UUID id, @RequestBody Note in) {
        return orders.returnOrder(id, in.note());
    }

    @PostMapping("/orders/{id}/reject")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView reject(@PathVariable UUID id, @RequestBody Note in) {
        return orders.reject(id, in.note());
    }

    @PostMapping("/orders/{id}/cancel")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView cancel(@PathVariable UUID id, @RequestBody Note in) {
        return orders.cancel(id, in.note());
    }

    @Operation(summary = "Ask credit control again for an order waiting for payment or credit")
    @PostMapping("/orders/{id}/recheck")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView recheck(@PathVariable UUID id) {
        return orders.recheck(id);
    }

    @Operation(summary = "Ask finance to let a held order load over the credit limit (decided in Approvals)")
    @PostMapping("/orders/{id}/credit-override")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView requestOverride(@PathVariable UUID id, @RequestBody Note in) {
        return orders.requestOverride(id, in.note());
    }

    @PostMapping("/orders/{id}/reschedule")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView reschedule(@PathVariable UUID id, @RequestBody DecisionInput in) {
        return orders.reschedule(id, in);
    }

    @PostMapping("/orders/{id}/trucks")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public OrderView trucks(@PathVariable UUID id, @RequestBody List<TruckAssignment> in) {
        return orders.assignTrucks(id, in);
    }

    @GetMapping("/orders/{id}/pdf")
    public ResponseEntity<byte[]> orderPdf(@PathVariable UUID id) {
        reads.detail(id);
        return pdf(docs, documents.order(id));
    }

    @GetMapping("/orders/{id}/invoices/{invoiceId}/pdf")
    public ResponseEntity<byte[]> orderInvoicePdf(@PathVariable UUID id, @PathVariable UUID invoiceId) {
        return pdf(docs, documents.orderInvoice(reads.detail(id).invoices(), invoiceId));
    }

    @GetMapping("/slips/{id}/pdf")
    public ResponseEntity<byte[]> slipPdf(@PathVariable UUID id) {
        reads.detail(loading.get(id).orderId());
        return pdf(docs, documents.slip(id, false));
    }

    @Operation(summary = "Let a truck held at the weighbridge go with the load it has")
    @PostMapping("/slips/{id}/release")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public LoadingService.WeighOutResult release(@PathVariable UUID id, @RequestBody Note in) {
        return loading.release(id, in.note());
    }

    @Operation(summary = "Send a held truck back to be loaded again and re-weighed")
    @PostMapping("/slips/{id}/reweigh")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Sales.SlipView reweigh(@PathVariable UUID id, @RequestBody Note in) {
        return loading.reweigh(id, in.note());
    }

    @Operation(summary = "Orders waiting for the sales manager, newest first, with the checks for each")
    @GetMapping("/approvals")
    public List<OrderReads.QueueItem> approvals() {
        return reads.queue();
    }

    /* ================================================================ distributors */

    @GetMapping("/distributors")
    public List<Map<String, Object>> distributors(@RequestParam(required = false) String q, @RequestParam(required = false) String scope) {
        return distributors.distributors(q, scope);
    }

    @GetMapping("/distributors/{id}")
    public Map<String, Object> distributor(@PathVariable UUID id) {
        return distributors.distributor(id);
    }

    @PutMapping("/distributors/{id}/assignment")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public Map<String, Object> assign(@PathVariable UUID id, @RequestBody Assignment in) {
        return distributors.assign(id, in.officerId(), in.territory());
    }

    @GetMapping("/distributors/{id}/sites")
    public List<Map<String, Object>> sites(@PathVariable UUID id) {
        return distributors.sites(id);
    }

    @PostMapping("/distributors/{id}/sites")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> addSite(@PathVariable UUID id, @RequestBody SiteInput in) {
        return distributors.saveSite(id, null, in);
    }

    @PutMapping("/distributors/{id}/sites/{siteId}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> saveSite(@PathVariable UUID id, @PathVariable UUID siteId, @RequestBody SiteInput in) {
        return distributors.saveSite(id, siteId, in);
    }

    @DeleteMapping("/distributors/{id}/sites/{siteId}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public void removeSite(@PathVariable UUID id, @PathVariable UUID siteId) {
        distributors.removeSite(id, siteId);
    }

    @GetMapping("/distributors/{id}/trucks")
    public List<Map<String, Object>> trucks(@PathVariable UUID id) {
        return distributors.trucks(id);
    }

    @PostMapping("/distributors/{id}/trucks")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> addTruck(@PathVariable UUID id, @RequestBody TruckInput in) {
        return distributors.saveTruck(id, null, in);
    }

    @PutMapping("/distributors/{id}/trucks/{truckId}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> saveTruck(@PathVariable UUID id, @PathVariable UUID truckId, @RequestBody TruckInput in) {
        return distributors.saveTruck(id, truckId, in);
    }

    @DeleteMapping("/distributors/{id}/trucks/{truckId}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public void removeTruck(@PathVariable UUID id, @PathVariable UUID truckId) {
        distributors.removeTruck(id, truckId);
    }

    @PostMapping("/distributors/{id}/activities")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> addActivity(@PathVariable UUID id, @RequestBody ActivityInput in) {
        return distributors.addActivity(id, in);
    }

    @PostMapping("/activities/{id}/done")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public void activityDone(@PathVariable UUID id) {
        distributors.completeActivity(id);
    }

    /* ================================================================ targets and stand-ins */

    @GetMapping("/targets")
    public List<Map<String, Object>> targets(@RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate month) {
        return distributors.targets(month);
    }

    @PutMapping("/targets")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public Map<String, Object> setTarget(@RequestBody Target in) {
        return distributors.setTarget(in.officerId(), in.month(), in.tonnes());
    }

    @GetMapping("/stand-ins")
    public List<Map<String, Object>> standIns() {
        return distributors.standIns();
    }

    @PostMapping("/stand-ins")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public Map<String, Object> nameStandIn(@RequestBody StandIn in) {
        return distributors.nameStandIn(in.deputyId(), in.from(), in.until());
    }

    @PostMapping("/stand-ins/{id}/end")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public void endStandIn(@PathVariable UUID id) {
        distributors.endStandIn(id);
    }

    /* ================================================================ claims and payment notices */

    @GetMapping("/claims")
    public List<ClaimView> claims(@RequestParam(required = false) String status) {
        return distributors.claims(status);
    }

    @GetMapping("/claims/{id}/photos")
    public List<Map<String, Object>> claimPhotos(@PathVariable UUID id) {
        return distributors.claimPhotos(id);
    }

    @GetMapping("/claims/{id}/photos/{photoId}")
    public ResponseEntity<byte[]> claimPhoto(@PathVariable UUID id, @PathVariable UUID photoId) {
        return file(distributors.claimPhoto(id, photoId));
    }

    @PostMapping("/claims/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public ClaimView decideClaim(@PathVariable UUID id, @RequestBody ClaimDecision in) {
        return distributors.decideClaim(id, in.status(), in.resolution());
    }

    @Operation(summary = "Payments distributors say they made, for cashiers to find and post")
    @GetMapping("/payment-notices")
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW') or hasAuthority('PERM_RECEIPTS_RECORD')")
    public List<Map<String, Object>> paymentNotices(@RequestParam(required = false) String status) {
        return distributors.paymentNotices(status);
    }

    public record PointInput(Integer point) {
    }

    /** Accounts choose an order's loading point: a number, or none for the least busy point that day. */
    @PostMapping("/orders/{id}/loading-point")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public Sales.OrderView loadingPoint(@PathVariable UUID id, @RequestBody PointInput in) {
        return orders.loadingPoint(id, in.point());
    }

    @PostMapping("/payment-notices/{id}")
    @PreAuthorize("hasAuthority('PERM_RECEIPTS_RECORD')")
    public Map<String, Object> markNotice(@PathVariable UUID id, @RequestBody OrderPaymentVerification.Decision in) {
        return distributors.markNotice(id, in);
    }

    @GetMapping("/payment-notices/{id}/slip")
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW') or hasAuthority('PERM_RECEIPTS_RECORD')")
    public ResponseEntity<byte[]> noticeSlip(@PathVariable UUID id) {
        return file(distributors.noticeSlip(id));
    }

    @GetMapping("/payment-notices/{id}/files")
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW') or hasAuthority('PERM_RECEIPTS_RECORD')")
    public List<Map<String, Object>> noticeFiles(@PathVariable UUID id) {
        return distributors.noticeFiles(id);
    }

    @GetMapping("/payment-notices/{id}/files/{fileId}")
    @PreAuthorize("hasAuthority('PERM_SALES_VIEW') or hasAuthority('PERM_RECEIPTS_RECORD')")
    public ResponseEntity<byte[]> noticeFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        return file(distributors.noticeFile(id, fileId));
    }

    /* ================================================================ new distributors */

    @GetMapping("/applications")
    public List<Map<String, Object>> applications(@RequestParam(required = false) String status) {
        return distributors.applications(status);
    }

    @GetMapping("/applications/{id}")
    public Map<String, Object> application(@PathVariable UUID id) {
        return distributors.application(id);
    }

    @PostMapping("/applications")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> createApplication(@RequestBody ApplicationInput in) {
        return distributors.saveApplication(null, in);
    }

    @PutMapping("/applications/{id}")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> saveApplication(@PathVariable UUID id, @RequestBody ApplicationInput in) {
        return distributors.saveApplication(id, in);
    }

    @Operation(summary = "A sales officer registers a new customer on the full form, with the business registration (or an institution's authority letter) and the contact's Ghana Card (up to three files each); it goes straight to the sales manager. With id: a returned application, corrected")
    @PostMapping(path = "/applications/register", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> registerDistributor(@ModelAttribute Registrations.SignUp in,
                                                   @RequestParam(required = false) UUID id,
                                                   @RequestParam(required = false) String accountType,
                                                   @RequestPart(name = "registration", required = false) List<MultipartFile> registration,
                                                   @RequestPart(name = "ghanaCard", required = false) List<MultipartFile> ghanaCard,
                                                   @RequestPart(name = "tinCertificate", required = false) List<MultipartFile> tinCertificate,
                                                   @RequestPart(name = "authorityLetter", required = false) List<MultipartFile> authorityLetter) throws IOException {
        List<Registrations.Upload> files = new ArrayList<>();
        for (var part : List.of(Map.entry("REGISTRATION", registration == null ? List.<MultipartFile>of() : registration),
                Map.entry("GHANA_CARD", ghanaCard == null ? List.<MultipartFile>of() : ghanaCard),
                Map.entry("TIN", tinCertificate == null ? List.<MultipartFile>of() : tinCertificate),
                Map.entry("AUTHORITY_LETTER", authorityLetter == null ? List.<MultipartFile>of() : authorityLetter))) {
            for (MultipartFile file : part.getValue()) {
                if (file != null && !file.isEmpty()) {
                    files.add(new Registrations.Upload(part.getKey(), file.getOriginalFilename(), file.getContentType(), file.getBytes()));
                }
            }
        }
        return distributors.registerApplication(id, in, accountType, files);
    }

    @PostMapping(path = "/applications/{id}/files", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> addApplicationFile(@PathVariable UUID id, @RequestParam String kind,
                                                  @RequestPart("file") MultipartFile file) throws IOException {
        return distributors.addApplicationFile(id, kind, file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @GetMapping("/applications/{id}/files/{fileId}")
    public ResponseEntity<byte[]> applicationFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        return file(distributors.applicationFile(id, fileId));
    }

    @PostMapping("/applications/{id}/submit")
    @PreAuthorize("hasAuthority('PERM_SALES_ORDERS')")
    public Map<String, Object> submitApplication(@PathVariable UUID id) {
        return distributors.submitApplication(id);
    }

    @Operation(summary = "Approve (opens the account and invites the owner to the portal) or decline a new distributor")
    @PostMapping("/applications/{id}/decide")
    @PreAuthorize("hasAuthority('PERM_SALES_APPROVE')")
    public Map<String, Object> decideApplication(@PathVariable UUID id, @RequestBody AppDecision in) {
        return distributors.decideApplication(id, in.approve(), in.note(), in.officerId());
    }

    /* ================================================================ helpers */

    static ResponseEntity<byte[]> pdf(DocumentsApi docs, DocumentsApi.StoredDocument d) {
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(d.docNo() + ".pdf").build().toString())
                .header("Cache-Control", "private, no-store")
                .body(docs.content(d.id()));
    }

    /** The files of a multipart form: any sent as "files" (several), and an older client's single "file". */
    static List<NamedFile> uploads(MultipartFile one, List<MultipartFile> many) throws IOException {
        List<NamedFile> out = new java.util.ArrayList<>();
        for (MultipartFile f : many == null ? List.<MultipartFile>of() : many) {
            if (f != null && !f.isEmpty()) out.add(new NamedFile(f.getOriginalFilename(), f.getContentType(), f.getBytes()));
        }
        if (one != null && !one.isEmpty()) out.add(new NamedFile(one.getOriginalFilename(), one.getContentType(), one.getBytes()));
        return out;
    }

    static ResponseEntity<byte[]> file(NamedFile f) {
        return ResponseEntity.ok().contentType(MediaType.parseMediaType(f.contentType()))
                .header(HttpHeaders.CONTENT_DISPOSITION, ContentDisposition.inline().filename(f.filename()).build().toString())
                .header("Cache-Control", "private, no-store")
                .header("X-Content-Type-Options", "nosniff")
                .header("Content-Security-Policy", "default-src 'none'; img-src 'self'; style-src 'unsafe-inline'; sandbox")
                .body(f.bytes());
    }

    public record Note(String note) {
    }

    public record BulkDecision(List<UUID> ids, String note) {
    }

    public record Assignment(String officerId, String territory) {
    }

    public record Target(String officerId, LocalDate month, BigDecimal tonnes) {
    }

    public record StandIn(String deputyId, LocalDate from, LocalDate until) {
    }

    public record ClaimDecision(String status, String resolution) {
    }

    public record NoticeStatus(String status) {
    }

    public record AppDecision(boolean approve, String note, String officerId) {
    }
}
