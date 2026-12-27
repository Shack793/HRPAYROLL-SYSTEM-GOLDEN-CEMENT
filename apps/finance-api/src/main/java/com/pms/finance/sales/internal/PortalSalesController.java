package com.pms.finance.sales.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.platform.PageResult;
import com.pms.finance.sales.internal.DistributorService.ClaimInput;
import com.pms.finance.sales.internal.DistributorService.NoticeInput;
import com.pms.finance.sales.internal.DistributorService.SiteInput;
import com.pms.finance.sales.internal.DistributorTeam.TeamInput;
import com.pms.finance.sales.internal.DistributorService.TruckInput;
import com.pms.finance.sales.internal.Sales.CatalogItem;
import com.pms.finance.sales.internal.Sales.ClaimView;
import com.pms.finance.sales.internal.Sales.OrderDetail;
import com.pms.finance.sales.internal.Sales.OrderInput;
import com.pms.finance.sales.internal.Sales.OrderView;
import com.pms.finance.sales.internal.Sales.Priced;
import com.pms.finance.sales.internal.Sales.TruckAssignment;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.io.IOException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.format.annotation.DateTimeFormat;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RequestPart;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * The distributor portal's ordering API. Everything here acts on the signed-in person's own
 * distributor account, with the access the account owner gave them.
 */
@Tag(name = "Distributor portal")
@RestController
@RequestMapping("/api/v1/portal")
@PreAuthorize("hasAuthority('PERM_PORTAL_SELF')")
public class PortalSalesController {

    private final OrderService orders;
    private final OrderReads reads;
    private final LoadingService loading;
    private final DistributorService distributors;
    private final SalesDocuments documents;
    private final SalesAccess access;
    private final DocumentsApi docs;
    private final DistributorTeam team;
    private final CompanyDeliveries deliveries;

    public PortalSalesController(OrderService orders, OrderReads reads, LoadingService loading, DistributorService distributors,
                                 SalesDocuments documents, SalesAccess access, DocumentsApi docs, DistributorTeam team,
                                 CompanyDeliveries deliveries) {
        this.deliveries = deliveries;
        this.orders = orders;
        this.reads = reads;
        this.loading = loading;
        this.distributors = distributors;
        this.documents = documents;
        this.access = access;
        this.docs = docs;
        this.team = team;
    }

    @Operation(summary = "The distributor's home: money position, orders needing them, upcoming pickups")
    @GetMapping("/home")
    public Map<String, Object> home() {
        team.seen();
        return reads.portalHome();
    }

    @GetMapping("/proformas")
    public List<OrderView> proformas(){return reads.proformas();}

    @GetMapping("/proformas/invoices")
    public List<OrderReads.ProformaInvoice> proformaInvoices(){return reads.proformaInvoices();}

    @GetMapping("/catalog")
    public List<CatalogItem> catalog() {
        return orders.catalog(access.portalCustomer());
    }

    @Operation(summary = "Free truck slots for the coming days")
    @GetMapping("/availability")
    public List<Map<String, Object>> availability(@RequestParam(defaultValue = "21") int days) {
        return reads.availability(days);
    }

    @PostMapping("/quote")
    public Priced quote(@RequestBody OrderInput in) {
        return orders.quote(in);
    }

    /* ================================================================ orders */

    @GetMapping("/orders")
    public PageResult<OrderView> list(@RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
                                      @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to,
                                      @RequestParam(required = false) Integer page, @RequestParam(required = false) Integer size) {
        return reads.list(status, null, q, from, to, null, page == null ? 0 : Math.max(0, page), PageResult.limit(size));
    }

    @Operation(summary = "Place an order (set submit to send it for approval at once; otherwise it is saved as a draft)")
    @PostMapping("/orders")
    public OrderView create(@RequestBody OrderInput in) {
        return orders.create(in);
    }

    @GetMapping("/orders/{id}")
    public OrderDetail detail(@PathVariable UUID id) {
        return reads.detail(id);
    }

    @PutMapping("/orders/{id}")
    public OrderView update(@PathVariable UUID id, @RequestBody OrderInput in) {
        return orders.update(id, in);
    }

    @PostMapping("/orders/{id}/submit")
    public OrderView submit(@PathVariable UUID id) {
        return orders.submit(id);
    }

    @PostMapping("/orders/{id}/cancel")
    public OrderView cancel(@PathVariable UUID id, @RequestBody(required = false) SalesController.Note in) {
        return orders.cancel(id, in == null ? null : in.note());
    }

    @Operation(summary = "Check again whether a held order can go ahead (after paying in)")
    @PostMapping("/orders/{id}/recheck")
    public OrderView recheck(@PathVariable UUID id) {
        return orders.recheck(id);
    }

    @Operation(summary = "Add trucks and drivers to the loading slips; each driver is texted their slip")
    @PostMapping("/orders/{id}/trucks")
    public OrderView trucks(@PathVariable UUID id, @RequestBody List<TruckAssignment> in) {
        return orders.assignTrucks(id, in);
    }

    @Operation(summary = "A truck broke down on the road after it left the plant: say what happened and the truck that took the load on")
    @PostMapping("/slips/{slipId}/road-breakdown")
    public Sales.SlipView roadBreakdown(@PathVariable UUID slipId, @RequestBody RoadBreakdown in) {
        return loading.roadBreakdown(slipId, in == null ? null : in.note(), in == null ? null : in.replacementReg());
    }

    public record RoadBreakdown(String note, String replacementReg) {
    }

    @Operation(summary = "Confirm the cement arrived: any Golden Cement delivery still waiting is confirmed and invoiced too")
    @PostMapping("/orders/{id}/received")
    public OrderView received(@PathVariable UUID id) {
        return deliveries.confirmReceipt(id);
    }

    @Operation(summary = "Confirm a Golden Cement truck's delivery: its load is invoiced then")
    @PostMapping("/orders/{id}/slips/{slipId}/confirm-delivery")
    public Sales.SlipView confirmDelivery(@PathVariable UUID id, @PathVariable UUID slipId) {
        return deliveries.confirm(id, slipId);
    }

    @Operation(summary = "Report short or broken bags, or another problem with a delivery")
    @PostMapping("/orders/{id}/claims")
    public ClaimView claim(@PathVariable UUID id, @RequestBody ClaimInput in) {
        return distributors.raiseClaim(id, in);
    }

    @Operation(summary = "Tell accounts about a bank or mobile money payment, with one to five photos or PDFs proving it (parts named \"files\")")
    @PostMapping(path = "/orders/{id}/payment-notices", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> paymentNotice(@PathVariable UUID id, @RequestParam BigDecimal amount, @RequestParam String method,
                                             @RequestParam String reference,
                                             @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate paidOn,
                                             @RequestPart(value = "file", required = false) MultipartFile file,
                                             @RequestPart(value = "files", required = false) List<MultipartFile> files) throws IOException {
        return distributors.paymentNotice(id, new NoticeInput(amount, method, reference, paidOn), SalesController.uploads(file, files));
    }

    @GetMapping("/orders/{id}/pdf")
    public ResponseEntity<byte[]> orderPdf(@PathVariable UUID id) {
        reads.requireApprovedDocument(reads.detail(id));
        if (!access.seesPrices()) {
            throw new com.pms.finance.platform.error.BusinessRuleException("PRICES_HIDDEN",
                    "The order document shows prices, which your distributor keeps private. Ask them for a copy.");
        }
        return SalesController.pdf(docs, documents.order(id));
    }

    @GetMapping("/orders/{id}/invoices/{invoiceId}/pdf")
    public ResponseEntity<byte[]> portalOrderInvoicePdf(@PathVariable UUID id, @PathVariable UUID invoiceId) {
        var detail = reads.detail(id);
        if (!access.seesPrices()) {
            throw new com.pms.finance.platform.error.BusinessRuleException("PRICES_HIDDEN",
                    "The invoice shows prices, which your distributor keeps private. Ask them for a copy.");
        }
        return SalesController.pdf(docs, documents.orderInvoice(detail.invoices(), invoiceId));
    }

    @GetMapping("/slips/{id}/pdf")
    public ResponseEntity<byte[]> slipPdf(@PathVariable UUID id) {
        reads.detail(loading.get(id).orderId());
        return SalesController.pdf(docs, documents.slip(id, false));
    }

    /* ================================================================ claims */

    @GetMapping("/claims")
    public List<ClaimView> claims() {
        return distributors.claims(null);
    }

    @PostMapping(path = "/claims/{id}/photos", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public Map<String, Object> claimPhoto(@PathVariable UUID id, @RequestPart("file") MultipartFile file) throws IOException {
        return distributors.addClaimPhoto(id, file.getOriginalFilename(), file.getContentType(), file.getBytes());
    }

    @GetMapping("/claims/{id}/photos")
    public List<Map<String, Object>> claimPhotos(@PathVariable UUID id) {
        return distributors.claimPhotos(id);
    }

    @GetMapping("/claims/{id}/photos/{photoId}")
    public ResponseEntity<byte[]> photo(@PathVariable UUID id, @PathVariable UUID photoId) {
        return SalesController.file(distributors.claimPhoto(id, photoId));
    }

    @GetMapping("/payment-notices/{id}/slip")
    public ResponseEntity<byte[]> noticeSlip(@PathVariable UUID id) {
        return SalesController.file(distributors.noticeSlip(id));
    }

    @GetMapping("/payment-notices/{id}/files")
    public List<Map<String, Object>> noticeFiles(@PathVariable UUID id) {
        return distributors.noticeFiles(id);
    }

    @GetMapping("/payment-notices/{id}/files/{fileId}")
    public ResponseEntity<byte[]> noticeFile(@PathVariable UUID id, @PathVariable UUID fileId) {
        return SalesController.file(distributors.noticeFile(id, fileId));
    }

    /* ================================================================ trucks and sites */

    @GetMapping("/sites")
    public List<Map<String, Object>> sites() {
        return distributors.sites(null);
    }

    @PostMapping("/sites")
    public Map<String, Object> addSite(@RequestBody SiteInput in) {
        return distributors.saveSite(null, null, in);
    }

    @PutMapping("/sites/{siteId}")
    public Map<String, Object> saveSite(@PathVariable UUID siteId, @RequestBody SiteInput in) {
        return distributors.saveSite(null, siteId, in);
    }

    @DeleteMapping("/sites/{siteId}")
    public void removeSite(@PathVariable UUID siteId) {
        distributors.removeSite(null, siteId);
    }

    @GetMapping("/trucks")
    public List<Map<String, Object>> trucks() {
        return distributors.trucks(null);
    }

    @PostMapping("/trucks")
    public Map<String, Object> addTruck(@RequestBody TruckInput in) {
        return distributors.saveTruck(null, null, in);
    }

    @PutMapping("/trucks/{truckId}")
    public Map<String, Object> saveTruck(@PathVariable UUID truckId, @RequestBody TruckInput in) {
        return distributors.saveTruck(null, truckId, in);
    }

    @DeleteMapping("/trucks/{truckId}")
    public void removeTruck(@PathVariable UUID truckId) {
        distributors.removeTruck(null, truckId);
    }

    /* ================================================================ the distributor's people */

    @Operation(summary = "Your retailers: their rules, whether they can sign in, this month and their last 30 days")
    @GetMapping("/team")
    public Map<String, Object> team() {
        return team.overview();
    }

    @Operation(summary = "One person on your team: their orders, payment notices and what was changed about them")
    @GetMapping("/team/{userId}")
    public Map<String, Object> member(@PathVariable String userId) {
        return team.member(userId);
    }

    @Operation(summary = "Add a retailer: with a password they choose their own at first sign-in; without one they get an email link")
    @PostMapping("/team")
    public Map<String, Object> invite(@RequestBody TeamInput in) {
        return team.invite(in);
    }

    @Operation(summary = "Whether a retailer's orders wait for your approval, and their monthly limit (TONNES or GHS, or none)")
    @PutMapping("/team/{userId}/rules")
    public Map<String, Object> rules(@PathVariable String userId, @RequestBody DistributorTeam.RulesInput in) {
        return team.rules(userId, in);
    }

    @Operation(summary = "Everyone on your team is a retailer: the only access you can give is RETAILER")
    @PutMapping("/team/{userId}/access")
    public Map<String, Object> changeAccess(@PathVariable String userId, @RequestBody Access in) {
        return team.changeAccess(userId, in.access());
    }

    @Operation(summary = "Give someone on your team a new password; they choose their own at next sign-in")
    @PostMapping("/team/{userId}/password")
    public void setPassword(@PathVariable String userId, @RequestBody NewPassword in) {
        team.setPassword(userId, in.password());
    }

    @Operation(summary = "Suspend someone: they stay on the team but can't sign in, and are signed out now")
    @PostMapping("/team/{userId}/suspend")
    public void suspend(@PathVariable String userId, @RequestBody(required = false) Reason in) {
        team.suspend(userId, in == null ? null : in.reason());
    }

    @PostMapping("/team/{userId}/resume")
    public void resume(@PathVariable String userId) {
        team.resume(userId);
    }

    /** The earlier names for suspend and resume. */
    @PostMapping("/team/{userId}/remove")
    public void remove(@PathVariable String userId) {
        team.suspend(userId, null);
    }

    @PostMapping("/team/{userId}/restore")
    public void restore(@PathVariable String userId) {
        team.resume(userId);
    }

    @Operation(summary = "Delete someone's sign-in for good; confirm with their email address. Their past orders keep their name")
    @PostMapping("/team/{userId}/delete")
    public void delete(@PathVariable String userId, @RequestBody Confirm in) {
        team.delete(userId, in.confirm());
    }

    @PutMapping("/team/{userId}/name")
    public void rename(@PathVariable String userId, @RequestBody Name in) {
        team.rename(userId, in.firstName(), in.lastName());
    }

    @Operation(summary = "Sign someone out on every device")
    @PostMapping("/team/{userId}/sign-out")
    public void signOut(@PathVariable String userId) {
        team.signOut(userId);
    }

    public record Access(String access) {
    }

    public record Reason(String reason) {
    }

    public record Confirm(String confirm) {
    }

    public record Name(String firstName, String lastName) {
    }

    public record NewPassword(String password) {
        @Override
        public String toString() {
            return "NewPassword[password=***]";
        }
    }
}
