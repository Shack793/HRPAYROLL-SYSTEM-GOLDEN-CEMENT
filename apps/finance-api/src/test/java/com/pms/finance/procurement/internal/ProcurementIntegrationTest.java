// Procurement against a real PostgreSQL: requisition to supplier bill, the approval and budget rules, tolerances, receiving and who may do what.
package com.pms.finance.procurement.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import com.pms.finance.inventory.InventoryApi;
import com.pms.finance.inventory.internal.StockLedger;
import com.pms.finance.inventory.internal.StockLedger.ItemInput;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.procurement.ProcurementInputs.*;
import com.pms.finance.procurement.ProcurementViews.*;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.weighbridge.WeighbridgeEvents;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@ActiveProfiles("test")
class ProcurementIntegrationTest {

    static final CurrentUser STAFF = person("t-pc-staff", "Kofi Boakye", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser OTHER_STAFF = person("t-pc-other", "Yaw Darko", Roles.WEIGHBRIDGE_OPERATOR);
    static final CurrentUser BUYER = person("t-pc-buyer", "Akosua Mensah", Roles.PROCUREMENT_OFFICER);
    static final CurrentUser GM = person("t-pc-gm", "Nana Owusu", Roles.GENERAL_MANAGER);
    static final CurrentUser FINANCE = person("t-pc-fin", "Efua Sarpong", Roles.FINANCE_OFFICER);
    static final CurrentUser FINANCE_MANAGER = person("t-pc-finmgr", "Abena Quaye", Roles.FINANCE_MANAGER);
    static final CurrentUser STORE = person("t-pc-store", "Esi Annan", Roles.WAREHOUSE_OFFICER);
    static final CurrentUser RAW = person("t-pc-raw", "Kweku Asare", Roles.RAW_MATERIAL_OFFICER);
    static final CurrentUser SUPERVISOR = person("t-pc-sup", "Ama Serwaa", Roles.OPERATIONS_SUPERVISOR);
    static final CurrentUser BOTH = both();
    static final CurrentUser SYSTEM = CurrentUser.system("Procurement");

    @Autowired Requisitions requisitions;
    @Autowired Quotes quotes;
    @Autowired Orders orders;
    @Autowired Receiving receiving;
    @Autowired Invoices invoices;
    @Autowired PurchaseSuppliers suppliers;
    @Autowired PurchaseFiles files;
    @Autowired PurchaseSettings settings;
    @Autowired PurchaseDashboard dashboard;
    @Autowired PurchaseStock stockView;
    @Autowired PurchaseDocuments purchaseDocuments;
    @Autowired PurchaseJobs jobs;
    @Autowired ApplicationEventPublisher publisher;
    @Autowired PlatformTransactionManager transactions;
    @Autowired StockLedger ledger;
    @Autowired FinanceClock clock;
    @Autowired JdbcClient jdbc;
    @MockitoBean StaffApi staff;

    String tag;
    UUID s1;
    UUID s2;
    UUID s3;

    @BeforeEach
    void setUp() {
        tag = String.valueOf(System.nanoTime() % 1_000_000_000L);
        when(staff.withRole(Roles.GENERAL_MANAGER)).thenReturn(List.of(new StaffApi.Member("t-pc-gm", "gm", "Nana Owusu", "gm@example.test", true)));
        as(GM, () -> settings.update(new PurchaseSettingsInput(new BigDecimal("5000"), 3, new BigDecimal("10"), new BigDecimal("2"))));
        for (String department : List.of("MAINTENANCE", "WAREHOUSE", "PRODUCTION")) {
            as(GM, () -> settings.setBudget(new PurchaseBudgetInput(department, clock.today().getYear(), BigDecimal.ZERO)));
        }
        s1 = supplier("Alpha", "s1-" + tag + "@example.test");
        s2 = supplier("Bravo", null);
        s3 = supplier("Charlie", null);
        jdbc.sql("UPDATE payables.suppliers SET vat_registered = true WHERE id = :id").param("id", s1).update();
        jdbc.sql("UPDATE payables.suppliers SET tin = 'C00112233' WHERE id IN (:ids)").param("ids", List.of(s1, s2, s3)).update();
    }

    @Test
    void aRequisitionBecomesAnOrderADeliveryAndAMatchedBill() {
        var bearing = item("SPARE", "PIECE", "TPS");
        var one = as(STAFF, () -> requisitions.create(requisition("MAINTENANCE", "SPARES", "NORMAL", line("Mill bearing", "4", "PIECE", "3000.00", bearing))));
        assertThat(one.reqNo()).startsWith("REQ-");
        assertThat(one.status()).isEqualTo("SUBMITTED");
        assertThat(one.statusWords()).isEqualTo("Waiting for the GM");
        assertThat(one.estimatedTotal()).isEqualByComparingTo("12000.00");

        assertRule(() -> as(STAFF, () -> requisitions.approve(one.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(BUYER, () -> requisitions.approve(one.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(BUYER, () -> quotes.create(one.id(), new QuoteRequestInput(List.of(s1), clock.today().plusDays(7), null))), "WRONG_STATUS");
        assertRule(() -> as(OTHER_STAFF, () -> requisitions.get(one.id())), "FORBIDDEN");

        as(GM, () -> settings.setBudget(new PurchaseBudgetInput("MAINTENANCE", clock.today().getYear(), new BigDecimal("1.00"))));
        var seen = as(GM, () -> requisitions.get(one.id()));
        assertThat(seen.budget().overBudget()).isTrue();
        assertRule(() -> as(GM, () -> requisitions.approve(one.id(), null)), "NOTE_REQUIRED");
        assertRule(() -> as(GM, () -> requisitions.giveBack(one.id(), new PurchaseNote("x"))), "TOO_SHORT");
        var returned = as(GM, () -> requisitions.giveBack(one.id(), new PurchaseNote("Name the mill and the part number")));
        assertThat(returned.status()).isEqualTo("RETURNED");
        assertRule(() -> as(OTHER_STAFF, () -> requisitions.update(one.id(), requisition("MAINTENANCE", "SPARES", "NORMAL", line("Mill bearing 6324", "4", "PIECE", "3000.00", bearing)))),
                "NOT_YOURS");
        var again = as(STAFF, () -> requisitions.update(one.id(), requisition("MAINTENANCE", "SPARES", "NORMAL", line("Mill bearing 6324", "4", "PIECE", "3000.00", bearing))));
        assertThat(again.status()).isEqualTo("SUBMITTED");
        assertThat(as(STAFF, () -> requisitions.get(one.id())).lines()).hasSize(1).first().satisfies(l -> assertThat(l.description()).isEqualTo("Mill bearing 6324"));
        var approved = as(GM, () -> requisitions.approve(one.id(), new PurchaseNote("The mill drive cannot wait")));
        assertThat(approved.status()).isEqualTo("APPROVED");
        as(GM, () -> settings.setBudget(new PurchaseBudgetInput("MAINTENANCE", clock.today().getYear(), BigDecimal.ZERO)));

        assertRule(() -> as(BUYER, () -> orders.direct(one.id(), new PurchaseDirectInput(s1, null, terms(null)))), "REASON_REQUIRED");
        assertRule(() -> as(STAFF, () -> quotes.create(one.id(), new QuoteRequestInput(List.of(s1, s2, s3), clock.today().plusDays(7), null))), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> quotes.create(one.id(), new QuoteRequestInput(List.of(s1), clock.today().plusDays(120), null))), "BAD_DATE");
        var request = as(BUYER, () -> quotes.create(one.id(), new QuoteRequestInput(List.of(s1, s2, s3), clock.today().plusDays(7), "Quote per piece")));
        assertThat(request.rfqNo()).startsWith("RFQ-");
        assertThat(request.quotes()).hasSize(3);
        assertRule(() -> as(BUYER, () -> quotes.create(one.id(), new QuoteRequestInput(List.of(s1), clock.today().plusDays(7), null))), "OPEN_WORK");
        UUID line = request.lines().get(0).id();
        assertRule(() -> as(BUYER, () -> quotes.record(request.id(), s1, quote("3100", line, 14))), "DOCUMENT_REQUIRED");
        var quotePdf = new MockMultipartFile("file", "quotation.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes());
        for (UUID supplier : List.of(s1, s2)) {
            UUID quoteId = request.quotes().stream().filter(q -> q.supplierId().equals(supplier)).findFirst().orElseThrow().id();
            as(BUYER, () -> files.upload("QUOTE", quoteId, null, null, quotePdf));
        }
        assertRule(() -> as(BUYER, () -> quotes.record(request.id(), s1, quote("3100", line, 0))), "BAD_NUMBER");
        as(BUYER, () -> quotes.record(request.id(), s1, quote("3100", line, 14)));
        var compared = as(BUYER, () -> quotes.record(request.id(), s2, quote("2900", line, 30)));
        as(BUYER, () -> quotes.record(request.id(), s3, new QuoteRecordInput(true, null, null, null, null, "No stock", null)));
        assertThat(compared.quotes()).filteredOn(q -> q.supplierId().equals(s2)).first().satisfies(q -> {
            assertThat(q.lowest()).isTrue();
            assertThat(q.totalGhs()).isEqualByComparingTo("11600.00");
        });
        assertThat(as(BUYER, () -> quotes.get(request.id())).quotesIn()).isEqualTo(2);
        assertRule(() -> as(BUYER, () -> quotes.award(request.id(), new QuoteAwardInput(s3, null, terms(null)))), "NO_QUOTE");
        assertRule(() -> as(BUYER, () -> quotes.award(request.id(), new QuoteAwardInput(s1, null, terms(null)))), "REASON_REQUIRED");
        assertRule(() -> as(BUYER, () -> quotes.award(request.id(), new QuoteAwardInput(s2, null, terms(null)))), "REASON_REQUIRED");
        var order = as(BUYER, () -> quotes.award(request.id(), new QuoteAwardInput(s1, "Delivers in two weeks, supplier is on site", terms(null))));
        assertThat(order.poNo()).startsWith("PO-");
        assertThat(order.status()).isEqualTo("APPROVED");
        assertThat(order.vatRate()).isEqualByComparingTo("20");
        assertThat(order.total()).isEqualByComparingTo("14880.00");
        assertThat(order.lines()).first().satisfies(l -> {
            assertThat(l.unitPrice()).isEqualByComparingTo("3100");
            assertThat(l.receiveMethod()).isEqualTo("STORE");
        });
        assertThat(as(STAFF, () -> requisitions.get(one.id())).status()).isEqualTo("ORDERED");

        assertRule(() -> as(STAFF, () -> orders.issue(order.id())), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "0", null))), "WRONG_STATUS");
        var issued = as(BUYER, () -> orders.issue(order.id()));
        assertThat(issued.status()).isEqualTo("ISSUED");
        assertThat(issued.pdfReady()).isTrue();
        assertThat(new String(as(BUYER, () -> orders.pdf(order.id())).bytes(), 0, 4)).isEqualTo("%PDF");
        assertRule(() -> as(STORE, () -> orders.pdf(order.id())), "FORBIDDEN");
        assertRule(() -> as(STAFF, () -> orders.pdf(order.id())), "FORBIDDEN");
        assertThat(purchaseDocuments.status("PURCHASE_ORDER", order.id())).contains("ISSUED");
        assertThat(new String(as(FINANCE, () -> orders.pdf(order.id())).bytes(), 0, 4)).isEqualTo("%PDF");
        assertRule(() -> as(FINANCE, () -> orders.list(null, null)), "FORBIDDEN");
        assertRule(() -> as(FINANCE, () -> quotes.list(null, null)), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> orders.cancel(order.id(), new PurchaseNote("x"))), "TOO_SHORT");

        assertRule(() -> as(FINANCE, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "0", null))), "FORBIDDEN");
        assertRule(() -> as(STORE, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "0", null))), "FORBIDDEN");
        assertRule(() -> as(RAW, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "0", null))), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "1", null))), "REASON_REQUIRED");
        assertRule(() -> as(BUYER, () -> receiving.receive(order.id(), receipt("DN-1", order, "5", "0", null))), "OVER_ORDERED");
        var first = as(BUYER, () -> receiving.receive(order.id(), receipt("DN-1", order, "4", "1", "One cracked housing")));
        assertThat(first.status()).isEqualTo("PART_RECEIVED");
        assertThat(first.lines().get(0).accepted()).isEqualByComparingTo("3");
        assertThat(ledger.balance(bearing.id(), InventoryApi.STORES)).isEqualByComparingTo("3");
        assertRule(() -> as(BUYER, () -> receiving.receive(order.id(), receipt("DN-2", order, "2", "0", null))), "OVER_ORDERED");
        var second = as(BUYER, () -> receiving.receive(order.id(), receipt(null, order, "1", "0", null)));
        assertThat(second.status()).isEqualTo("RECEIVED");
        assertThat(as(BUYER, () -> receiving.view()).delivered()).extracting(PurchaseOrderView::id).contains(order.id());
        assertThat(as(BUYER, () -> receiving.view()).toDeliver()).extracting(PurchaseOrderView::id).doesNotContain(order.id());
        assertThat(ledger.balance(bearing.id(), InventoryApi.STORES)).isEqualByComparingTo("4");
        assertThat(as(STAFF, () -> requisitions.get(one.id())).status()).isEqualTo("DONE");

        var toInvoice = as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord().stream().filter(o -> o.orderId().equals(order.id())).findFirst().orElseThrow();
        assertThat(toInvoice.lines()).hasSize(2);
        UUID firstLine = toInvoice.lines().get(0).receiptLineId();
        UUID secondLine = toInvoice.lines().get(1).receiptLineId();
        assertRule(() -> as(BUYER, () -> invoices.record(order.id(), invoice("INV-" + tag, "11160.00", null, firstLine))), "FORBIDDEN");
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), new PurchaseInvoiceInput("INV-N", clock.today(), new BigDecimal("11160.00"), List.of(firstLine), null, null))),
                "DOCUMENT_REQUIRED");
        jdbc.sql("UPDATE payables.suppliers SET tin = NULL WHERE id = :id").param("id", s1).update();
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "11160.00", null, firstLine))), "NO_TIN");
        jdbc.sql("UPDATE payables.suppliers SET tin = 'C00112233' WHERE id = :id").param("id", s1).update();
        var held = as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "11160.00", "3200", firstLine)));
        assertThat(held.status()).isEqualTo("ON_HOLD");
        assertThat(held.billId()).isNull();
        assertThat(held.holdReasons()).contains("does not match");
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-X-" + tag, "11160.00", null, firstLine))), "BAD_DELIVERIES");
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "3720.00", null, secondLine))), "DUPLICATE_INVOICE");
        assertThat(as(BUYER, () -> invoices.list("ON_HOLD")).recorded()).extracting(PurchaseInvoiceView::id).contains(held.id());
        assertThat(as(FINANCE, () -> invoices.recheck(held.id())).status()).isEqualTo("ON_HOLD");
        assertRule(() -> as(BUYER, () -> invoices.reject(held.id(), new PurchaseNote("Supplier to send a corrected invoice"))), "FORBIDDEN");
        assertRule(() -> as(FINANCE, () -> invoices.reject(held.id(), new PurchaseNote("x"))), "TOO_SHORT");
        assertThat(as(FINANCE, () -> invoices.reject(held.id(), new PurchaseNote("Supplier to send a corrected invoice"))).status()).isEqualTo("REJECTED");
        assertRule(() -> as(FINANCE, () -> invoices.recheck(held.id())), "WRONG_STATUS");
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "11160.00", null, UUID.randomUUID()))), "BAD_DELIVERIES");
        var recorded = as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "11160.00", null, firstLine)));
        assertThat(recorded.billNo()).startsWith("SB-");
        assertThat(recorded.netTotal()).isEqualByComparingTo("9300.00");
        assertThat(recorded.vatTotal()).isEqualByComparingTo("1860.00");
        assertThat(recorded.billStatus()).isEqualTo("POSTED");
        assertThat(jdbc.sql("SELECT posted_entry_id IS NOT NULL AND approval_request_id IS NULL FROM payables.bills WHERE bill_no = :n").param("n", recorded.billNo())
                .query(Boolean.class).single()).isTrue();
        assertThat(recorded.billStatusWords()).isNotBlank();
        assertThat(recorded.matchNote()).contains(order.poNo());
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-" + tag, "3720.00", null, secondLine))), "DUPLICATE_INVOICE");
        assertThatThrownBy(() -> jdbc.sql("""
                INSERT INTO procurement.invoices (id, order_id, supplier_id, invoice_no, invoice_date, printed_total, net_total, vat_total, computed_total,
                    bill_id, bill_no, match_note, created_by, created_name)
                SELECT gen_random_uuid(), order_id, supplier_id, lower(invoice_no), invoice_date, printed_total, net_total, vat_total, computed_total,
                    bill_id, bill_no, match_note, created_by, created_name FROM procurement.invoices WHERE id = :id
                """).param("id", recorded.id()).update()).isInstanceOf(org.springframework.dao.DuplicateKeyException.class);
        assertRule(() -> as(FINANCE, () -> invoices.record(order.id(), invoice("INV-B-" + tag, "11160.00", null, firstLine))), "BAD_DELIVERIES");
        var held2 = as(FINANCE, () -> invoices.record(order.id(), invoice("INV-B-" + tag, "4200.00", null, secondLine)));
        assertThat(held2.status()).isEqualTo("ON_HOLD");
        var limits = settings.limits();
        as(GM, () -> settings.update(new PurchaseSettingsInput(limits.smallPurchaseLimit(), limits.quotesRequired(), limits.poTolerancePct(), new BigDecimal("20"))));
        PurchaseInvoiceView last;
        try {
            last = as(FINANCE, () -> invoices.recheck(held2.id()));
        } finally {
            as(GM, () -> settings.update(new PurchaseSettingsInput(limits.smallPurchaseLimit(), limits.quotesRequired(), limits.poTolerancePct(), limits.priceTolerancePct())));
        }
        assertThat(last.status()).isEqualTo("RECORDED");
        assertThat(last.billStatus()).isEqualTo("POSTED");
        assertThat(last.billId()).isNotEqualTo(recorded.billId());
        assertThat(as(BUYER, () -> invoices.list("RECORDED")).recorded()).extracting(PurchaseInvoiceView::billNo).contains(recorded.billNo(), last.billNo());
        assertThat(as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord()).noneMatch(o -> o.orderId().equals(order.id()));

        assertThat(as(GM, () -> orders.get(order.id())).invoices()).hasSize(2);
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE action LIKE 'procurement.%' AND entity_id = :id").param("id", order.id().toString())
                .query(Long.class).single()).isPositive();
    }

    @Test
    void anOrderOverTheEstimateNeedsTheGeneralManagerAndNobodyApprovesTheirOwn() {
        var req = approvedRequisition("MAINTENANCE", "CONSUMABLES", "NORMAL", null, "PIECE", "10", "100.00");
        assertRule(() -> as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(null)))), "PRICE_REQUIRED");
        var over = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "111.00")))));
        assertThat(over.status()).isEqualTo("AWAITING_APPROVAL");
        assertThat(as(STAFF, () -> requisitions.get(req.id())).status()).isEqualTo("APPROVED");
        assertRule(() -> as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "99.00"))))), "OPEN_WORK");
        assertRule(() -> as(BUYER, () -> orders.issue(over.id())), "WRONG_STATUS");
        assertRule(() -> as(BUYER, () -> orders.approve(over.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(FINANCE, () -> orders.approve(over.id(), null)), "NOT_APPROVER");
        assertRule(() -> as(GM, () -> orders.reject(over.id(), new PurchaseNote(" "))), "REQUIRED");
        assertThat(as(GM, () -> orders.list("TO_APPROVE", null))).extracting(PurchaseOrderView::id).contains(over.id());
        assertThat(as(GM, () -> dashboard.summary()).toApprove()).isPositive();
        var rejected = as(GM, () -> orders.reject(over.id(), new PurchaseNote("Too dear, ask for quotes")));
        assertThat(rejected.status()).isEqualTo("REJECTED");
        assertThat(as(STAFF, () -> requisitions.get(req.id())).status()).isEqualTo("APPROVED");

        var within = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "109.00")))));
        assertThat(within.status()).isEqualTo("APPROVED");
        assertThat(within.vatRate()).isEqualByComparingTo("0");
        as(BUYER, () -> orders.cancel(within.id(), new PurchaseNote("Supplier cannot deliver")));
        assertThat(purchaseDocuments.status("PURCHASE_ORDER", within.id())).contains("CANCELLED");
        assertThat(purchaseDocuments.status("PURCHASE_ORDER", over.id())).contains("REJECTED");
        assertThat(as(STAFF, () -> requisitions.get(req.id())).status()).isEqualTo("APPROVED");

        var own = as(BOTH, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "150.00")))));
        assertThat(own.status()).isEqualTo("AWAITING_APPROVAL");
        assertRule(() -> as(BOTH, () -> orders.approve(own.id(), null)), "OWN_REQUEST");
        assertThat(as(GM, () -> orders.approve(own.id(), new PurchaseNote("Market price rose"))).status()).isEqualTo("APPROVED");
        assertThat(as(STAFF, () -> requisitions.get(req.id())).status()).isEqualTo("ORDERED");
        assertRule(() -> as(BUYER, () -> orders.close(own.id(), new PurchaseNote("Not needed any more"))), "WRONG_STATUS");

        var mine = as(GM, () -> requisitions.create(requisition("MANAGEMENT", "CONSUMABLES", "NORMAL", line("Office kettle", "1", "PIECE", "80.00", null))));
        assertRule(() -> as(GM, () -> requisitions.approve(mine.id(), null)), "OWN_REQUEST");
        assertRule(() -> as(GM, () -> requisitions.reject(mine.id(), new PurchaseNote("Not for me to decide"))), "OWN_REQUEST");
        assertRule(() -> as(STAFF, () -> requisitions.cancel(mine.id(), new PurchaseNote("Not mine to cancel"))), "FORBIDDEN");
        assertThat(as(GM, () -> requisitions.cancel(mine.id(), new PurchaseNote("Changed my mind"))).status()).isEqualTo("CANCELLED");
    }

    @Test
    void aSmallOrAnUrgentPurchaseCanBeOrderedDirectlyAndAnUrgentOneEmailsTheGeneralManager() {
        var urgent = as(STAFF, () -> requisitions.create(requisition("PRODUCTION", "FUEL", "URGENT", line("Hydraulic oil", "200", "LITRE", "60.00", null))));
        assertThat(jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE related_id = :id AND recipient = 'gm@example.test'").param("id", urgent.id()).query(Long.class)
                .single()).isEqualTo(1);
        as(GM, () -> requisitions.approve(urgent.id(), null));
        assertThat(jdbc.sql("SELECT count(*) FROM notifications.outbox WHERE related_id = :id AND recipient = :to").param("id", urgent.id()).param("to", "x@example.test")
                .query(Long.class).single()).isZero();
        var order = as(BUYER, () -> orders.direct(urgent.id(), new PurchaseDirectInput(s2, null, terms(price(urgent, "60.00")))));
        assertThat(order.status()).isEqualTo("APPROVED");
        assertThat(order.directReason()).isNull();
        assertRule(() -> as(BUYER, () -> orders.direct(urgent.id(), new PurchaseDirectInput(s2, null, terms(price(urgent, "60.00"))))), "WRONG_STATUS");

        var big = approvedRequisition("MAINTENANCE", "CONSUMABLES", "NORMAL", null, "BOX", "100", "100.00");
        assertRule(() -> as(BUYER, () -> orders.direct(big.id(), new PurchaseDirectInput(s2, null, terms(price(big, "100.00"))))), "REASON_REQUIRED");
        var single = as(BUYER, () -> orders.direct(big.id(), new PurchaseDirectInput(s2, "Only Bravo holds the framework contract", terms(price(big, "100.00")))));
        assertThat(single.directReason()).isEqualTo("Only Bravo holds the framework contract");
        assertRule(() -> as(STAFF, () -> requisitions.cancel(big.id(), new PurchaseNote("Cancel now"))), "OPEN_WORK");
    }

    @Test
    void rawMaterialIsReceivedOverTheWeighbridgeWithTheLabsRejectionsAndClosedShort() {
        var gypsum = item("RAW_MATERIAL", "TONNE", "TPR");
        var req = approvedRequisition("WAREHOUSE", "RAW_MATERIALS", "NORMAL", gypsum, "TONNE", "30", "400.00");
        var order = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s1, "Single source quarry", terms(price(req, "400.00")))));
        assertThat(order.status()).isEqualTo("APPROVED");
        assertThat(order.lines().get(0).receiveMethod()).isEqualTo("WEIGHBRIDGE");
        as(BUYER, () -> orders.issue(order.id()));
        assertRule(() -> as(BUYER, () -> receiving.receive(order.id(), receipt("DN-9", order, "5", "0", null))), "BAD_LINES");

        UUID t1 = Ids.newId();
        UUID t2 = Ids.newId();
        UUID t3 = Ids.newId();
        new TransactionTemplate(transactions).executeWithoutResult(t -> publisher.publishEvent(new WeighbridgeEvents.MaterialReceived(t1, "TK1-" + tag, s1,
                gypsum.code(), "Gypsum", new BigDecimal("20.000"), clock.today(), null)));
        waitFor(() -> jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE order_id = :o").param("o", order.id()).query(Long.class).single() > 0);
        arrive(t1, "TK1-" + tag, s1, gypsum, "20.000");
        assertThat(arrive(Ids.newId(), "TKX-" + tag, s2, gypsum, "9.000")).isFalse();
        var afterFirst = as(BUYER, () -> orders.get(order.id()));
        assertThat(jdbc.sql("SELECT count(*) FROM procurement.receipts WHERE order_id = :o").param("o", order.id()).query(Long.class).single()).as("receipts").isEqualTo(1);
        assertThat(afterFirst.status()).isEqualTo("PART_RECEIVED");
        assertThat(afterFirst.receipts()).hasSize(1).first().satisfies(r -> assertThat(r.kind()).isEqualTo("WEIGHBRIDGE"));
        assertThat(afterFirst.lines().get(0).accepted()).isEqualByComparingTo("20");

        arrive(t2, "TK2-" + tag, s1, gypsum, "10.000");
        jdbc.sql("""
                INSERT INTO quality.samples (id, sample_no, stage, subject, ticket_id, ticket_no, sampled_at, status, decision, decision_note, decided_by, decided_name,
                    decided_at, created_by, created_name)
                VALUES (:id, :no, 'RAW_MATERIAL', 'Gypsum', :t, :tno, now(), 'COMPLETE', 'REJECTED', 'Moisture too high', 't-lab', 'Lab', now(), 't-lab', 'Lab')
                """).param("id", Ids.newId()).param("no", "LAB-TP-" + tag).param("t", t2).param("tno", "TK2-" + tag).update();
        var lab = as(BUYER, () -> orders.get(order.id()));
        assertThat(lab.lines().get(0).received()).isEqualByComparingTo("30");
        assertThat(lab.lines().get(0).rejected()).isEqualByComparingTo("10");
        assertThat(lab.lines().get(0).accepted()).isEqualByComparingTo("20");
        assertThat(lab.receipts()).anySatisfy(r -> assertThat(r.lines().get(0).labRejected()).isTrue());

        arrive(t3, "TK3-" + tag, s1, gypsum, "5.000");
        assertThat(as(BUYER, () -> orders.get(order.id())).lines().get(0).accepted()).isEqualByComparingTo("25");
        as(SYSTEM, () -> {
            receiving.voidTicket(t3, "Weighed twice");
            return null;
        });
        var voided = as(BUYER, () -> orders.get(order.id()));
        assertThat(voided.lines().get(0).accepted()).isEqualByComparingTo("20");
        assertThat(voided.receipts()).anySatisfy(r -> assertThat(r.voided()).isTrue());

        UUID t4 = ticketRow(s1, gypsum.id(), "TK4-" + tag);
        UUID t5 = ticketRow(s2, gypsum.id(), "TK5-" + tag);
        assertRule(() -> as(STAFF, () -> receiving.linkTicket(order.id(), new PurchaseTicketInput(t4))), "FORBIDDEN");
        assertRule(() -> as(RAW, () -> receiving.linkTicket(order.id(), new PurchaseTicketInput(t5))), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> receiving.linkTicket(order.id(), new PurchaseTicketInput(t5))), "WRONG_SUPPLIER");
        assertThat(as(BUYER, () -> receiving.view()).tickets()).extracting(PurchaseTicketView::ticketNo).contains("TK4-" + tag).doesNotContain("TK5-" + tag);
        assertThat(as(BUYER, () -> receiving.linkTicket(order.id(), new PurchaseTicketInput(t4))).lines().get(0).accepted()).isEqualByComparingTo("25");
        assertRule(() -> as(BUYER, () -> receiving.linkTicket(order.id(), new PurchaseTicketInput(t4))), "ALREADY_LINKED");

        assertRule(() -> as(STAFF, () -> orders.close(order.id(), new PurchaseNote("The quarry is empty"))), "FORBIDDEN");
        var closed = as(BUYER, () -> orders.close(order.id(), new PurchaseNote("The quarry is empty")));
        assertThat(closed.status()).isEqualTo("CLOSED");
        assertThat(as(STAFF, () -> requisitions.get(req.id())).status()).isEqualTo("DONE");

        var due = as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord().stream().filter(o -> o.orderId().equals(order.id())).findFirst().orElseThrow();
        assertThat(due.lines()).hasSize(2).allSatisfy(l -> assertThat(l.accepted()).isPositive());
        var billed = as(FINANCE, () -> invoices.record(order.id(), invoice("WB-" + tag, "12000.00", null, due.lines().get(0).receiptLineId(), due.lines().get(1).receiptLineId())));
        assertThat(billed.netTotal()).isEqualByComparingTo("10000.00");
        assertThat(billed.vatTotal()).isEqualByComparingTo("2000.00");
        assertThat(jdbc.sql("SELECT count(*) FROM payables.bill_lines WHERE bill_id = :b AND grn_no LIKE 'GRN-TK%'").param("b", billed.billId()).query(Long.class).single())
                .isEqualTo(2);
    }

    @Test
    void packagingIsCountedIntoStockAndPayablesAndBilledAgainstOurGoodsReceivedNote() {
        var sacks = item("PACKAGING", "PIECE", "TPK");
        var req = approvedRequisition("WAREHOUSE", "PACKAGING", "NORMAL", sacks, "PIECE", "1000", "2.00");
        var order = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "2.00")))));
        assertThat(order.vatRate()).isEqualByComparingTo("0");
        as(BUYER, () -> orders.issue(order.id()));
        var received = as(BUYER, () -> receiving.receive(order.id(), receipt("DN-P-" + tag, order, "1000", "0", null)));
        assertThat(received.status()).isEqualTo("RECEIVED");
        assertThat(ledger.balance(sacks.id(), InventoryApi.RAW_MATERIALS)).isEqualByComparingTo("1000");
        String grn = PurchaseRules.grnRef(received.receipts().get(0).grnNo(), 1);
        assertThat(jdbc.sql("SELECT count(*) FROM payables.goods_received WHERE grn_no = :g AND po_ref = :po AND posted_entry_id IS NOT NULL").param("g", grn).param("po", order.poNo())
                .query(Long.class).single()).isEqualTo(1);
        var line = as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord().stream().filter(o -> o.orderId().equals(order.id())).findFirst().orElseThrow().lines().get(0);
        var billed = as(FINANCE, () -> invoices.record(order.id(), invoice("PK-" + tag, "2000.00", null, line.receiptLineId())));
        assertThat(jdbc.sql("SELECT count(*) FROM payables.bill_lines WHERE bill_id = :b AND grn_no = :g").param("b", billed.billId()).param("g", grn).query(Long.class)
                .single()).isEqualTo(1);
        assertThat(jdbc.sql("""
                SELECT coalesce(sum(l.debit - l.credit), 0) FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'grni')
                  AND (e.source_id = (SELECT id FROM payables.goods_received WHERE grn_no = :g) OR e.source_id = :bill)
                """).param("g", grn).param("bill", billed.billId()).query(BigDecimal.class).single()).isEqualByComparingTo("0");
    }

    @Test
    void anInvoicePricedAboveOrBelowTheOrderLeavesNothingInGrni() {
        for (String[] c : new String[][]{{"2.02", "2020.00"}, {"1.98", "1980.00"}}) {
            var sacks = item("PACKAGING", "PIECE", "2.02".equals(c[0]) ? "TPG" : "TPH");
            var req = approvedRequisition("WAREHOUSE", "PACKAGING", "NORMAL", sacks, "PIECE", "1000", "2.00");
            var order = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "2.00")))));
            as(BUYER, () -> orders.issue(order.id()));
            var received = as(BUYER, () -> receiving.receive(order.id(), receipt(null, order, "1000", "0", null)));
            String grn = PurchaseRules.grnRef(received.receipts().get(0).grnNo(), 1);
            var line = as(FINANCE, () -> invoices.list("TO_RECORD")).toRecord().stream().filter(o -> o.orderId().equals(order.id())).findFirst().orElseThrow().lines().get(0);
            var billed = as(FINANCE, () -> invoices.record(order.id(), invoice("PD-" + c[0] + "-" + tag, c[1], c[0], line.receiptLineId())));
            assertThat(billed.status()).isEqualTo("RECORDED");
            assertThat(jdbc.sql("""
                    SELECT coalesce(sum(l.debit - l.credit), 0) FROM ledger.journal_lines l JOIN ledger.journal_entries e ON e.id = l.entry_id
                    WHERE l.account_code = (SELECT code FROM ledger.accounts WHERE purpose = 'grni')
                      AND e.source_id IN ((SELECT id FROM payables.goods_received WHERE grn_no = :g), :bill, :invoice)
                    """).param("g", grn).param("bill", billed.billId()).param("invoice", billed.id()).query(BigDecimal.class).single()).isEqualByComparingTo("0");
        }
    }

    @Test
    void filesAreCheckedByContentCappedAndOnlyForThePeopleConcerned() {
        var req = as(STAFF, () -> requisitions.create(requisition("ADMIN", "CONSUMABLES", "NORMAL", line("Printer toner", "2", "PIECE", "450.00", null))));
        var pdf = new MockMultipartFile("file", "../../quote.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes());
        var stored = as(STAFF, () -> files.upload("REQUISITION", req.id(), null, null, pdf));
        assertThat(stored.fileName()).isEqualTo("quote.pdf");
        assertRule(() -> as(STAFF, () -> files.upload("REQUISITION", req.id(), null, null, new MockMultipartFile("file", "x.pdf", "application/pdf", "not a pdf".getBytes()))),
                "FILE_TYPE");
        assertRule(() -> as(OTHER_STAFF, () -> files.upload("REQUISITION", req.id(), null, null, pdf)), "FORBIDDEN");
        assertRule(() -> as(STAFF, () -> files.upload("SUPPLIER", s1, "TIN", null, pdf)), "FORBIDDEN");
        assertRule(() -> as(STAFF, () -> files.upload("REQUISITION", req.id(), null, clock.today(), pdf)), "BAD_EXPIRY");
        assertRule(() -> as(OTHER_STAFF, () -> files.download(stored.id())), "FORBIDDEN");
        var download = as(BUYER, () -> files.download(stored.id()));
        assertThat(download.getHeaders().getFirst("Content-Disposition")).startsWith("attachment");
        assertThat(download.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");

        var doc = as(BUYER, () -> files.upload("SUPPLIER", s1, "VAT", clock.today().plusDays(10), pdf));
        assertThat(doc.expiring()).isTrue();
        assertThat(as(BUYER, () -> suppliers.get(s1)).expiringDocuments()).isEqualTo(1);
        assertThat(as(BUYER, () -> suppliers.list("Alpha", null, null))).extracting(SupplierRecordView::id).contains(s1);
        for (int i = 0; i < 9; i++) {
            as(BUYER, () -> files.upload("SUPPLIER", s1, "OTHER", null, pdf));
        }
        assertRule(() -> as(BUYER, () -> files.upload("SUPPLIER", s1, "OTHER", null, pdf)), "TOO_MANY_FILES");
    }

    @Test
    void readingAnOrderNeverWritesAndTheScheduledJobBringsTheDeliveryStatusUpToDate() {
        var gypsum = item("RAW_MATERIAL", "TONNE", "TJB");
        var req = approvedRequisition("WAREHOUSE", "RAW_MATERIALS", "NORMAL", gypsum, "TONNE", "20", "400.00");
        var order = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s1, "Single source quarry", terms(price(req, "400.00")))));
        as(BUYER, () -> orders.issue(order.id()));
        UUID ticket = Ids.newId();
        assertThat(arrive(ticket, "TJB-" + tag, s1, gypsum, "20.000")).isTrue();
        assertThat(as(BUYER, () -> orders.get(order.id())).status()).isEqualTo("RECEIVED");
        jdbc.sql("""
                INSERT INTO quality.samples (id, sample_no, stage, subject, ticket_id, ticket_no, sampled_at, status, decision, decision_note, decided_by, decided_name,
                    decided_at, created_by, created_name)
                VALUES (:id, :no, 'RAW_MATERIAL', 'Gypsum', :t, :tno, now(), 'COMPLETE', 'REJECTED', 'Too wet', 't-lab', 'Lab', now(), 't-lab', 'Lab')
                """).param("id", Ids.newId()).param("no", "LAB-JB-" + tag).param("t", ticket).param("tno", "TJB-" + tag).update();
        long audited = statusAudits(order.id());
        var read = as(BUYER, () -> orders.get(order.id()));
        assertThat(read.status()).as("a read leaves the stored status alone").isEqualTo("RECEIVED");
        assertThat(read.lines().get(0).accepted()).isEqualByComparingTo("0");
        assertThat(as(BUYER, () -> orders.list("ALL", null))).filteredOn(o -> o.id().equals(order.id())).extracting(PurchaseOrderView::status).containsExactly("RECEIVED");
        assertThat(statusAudits(order.id())).isEqualTo(audited);

        assertThat(jobs.refresh()).isPositive();
        assertThat(as(BUYER, () -> orders.get(order.id())).status()).isEqualTo("ISSUED");
        assertThat(statusAudits(order.id())).isEqualTo(audited + 1);
        assertThat(jdbc.sql("SELECT actor_id FROM platform.audit_log WHERE entity_id = :id AND action = 'procurement.order_delivery_status' ORDER BY id DESC LIMIT 1")
                .param("id", order.id().toString()).query(String.class).single()).isEqualTo("system");
        jobs.refresh();
        assertThat(statusAudits(order.id())).as("a second run changes nothing").isEqualTo(audited + 1);
    }

    @Test
    void aDecisionIsTakenOnceEvenWhenTwoPeopleDecideAtTheSameTime() throws Exception {
        var req = as(STAFF, () -> requisitions.create(requisition("ADMIN", "CONSUMABLES", "NORMAL", line("Filing cabinet", "1", "PIECE", "900.00", null))));
        var pool = java.util.concurrent.Executors.newFixedThreadPool(2);
        try {
            var results = pool.invokeAll(List.<java.util.concurrent.Callable<String>>of(
                    () -> decideRequisition(req.id(), true), () -> decideRequisition(req.id(), false)));
            List<String> outcomes = new java.util.ArrayList<>();
            for (var f : results) {
                outcomes.add(f.get());
            }
            assertThat(outcomes).containsOnlyOnce("done").contains("WRONG_STATUS");
        } finally {
            pool.shutdownNow();
        }
        assertThat(jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE entity_id = :id AND action IN ('procurement.requisition_approved','procurement.requisition_rejected')")
                .param("id", req.id().toString()).query(Long.class).single()).isEqualTo(1);
    }

    @Test
    void ordinaryStaffSeeOnlyTheirOwnRequisitionsAndNoPurchaseOrderPapers() {
        var req = approvedRequisition("ADMIN", "CONSUMABLES", "NORMAL", null, "PIECE", "2", "100.00");
        var order = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(s2, null, terms(price(req, "100.00")))));
        as(BUYER, () -> orders.issue(order.id()));
        assertThat(as(OTHER_STAFF, () -> requisitions.list(null, null))).extracting(RequisitionView::id).doesNotContain(req.id());
        assertRule(() -> as(OTHER_STAFF, () -> requisitions.list("ALL", null)), "FORBIDDEN");
        assertRule(() -> as(OTHER_STAFF, () -> requisitions.list("TO_BUY", null)), "FORBIDDEN");
        assertRule(() -> as(OTHER_STAFF, () -> requisitions.cancel(req.id(), new PurchaseNote("Not mine to cancel"))), "FORBIDDEN");
        assertRule(() -> as(OTHER_STAFF, () -> orders.get(order.id())), "FORBIDDEN");
        assertRule(() -> as(OTHER_STAFF, () -> orders.pdf(order.id())), "FORBIDDEN");
        assertRule(() -> as(STAFF, () -> orders.pdf(order.id())), "FORBIDDEN");
        assertThat(as(FINANCE, () -> orders.pdf(order.id())).name()).isEqualTo(order.poNo() + ".pdf");
        assertRule(() -> as(STAFF, () -> quotes.list(null, null)), "FORBIDDEN");
    }

    private long statusAudits(UUID orderId) {
        return jdbc.sql("SELECT count(*) FROM platform.audit_log WHERE entity_id = :id AND action = 'procurement.order_delivery_status'").param("id", orderId.toString())
                .query(Long.class).single();
    }

    private String decideRequisition(UUID id, boolean approve) {
        try {
            as(GM, () -> approve ? requisitions.approve(id, null) : requisitions.reject(id, new PurchaseNote("Not needed")));
            return "done";
        } catch (BusinessRuleException e) {
            return e.code();
        }
    }

    @Test
    @SuppressWarnings("unchecked")
    void suppliersSettingsAndTheRegisterAreGuardedByRole() {
        assertRule(() -> as(STAFF, () -> suppliers.list(null, null, null)), "FORBIDDEN");
        assertRule(() -> as(FINANCE, () -> suppliers.create(new SupplierCreateInput("Nope Ltd " + tag, "SPARES", null, null, null, null))), "FORBIDDEN");
        var added = as(BUYER, () -> suppliers.create(new SupplierCreateInput("Delta Spares " + tag, "SPARES", null, "0200000000", "delta" + tag + "@example.test", "Tema")));
        assertThat(added.category()).isEqualTo("SPARES");
        assertRule(() -> as(BUYER, () -> suppliers.create(new SupplierCreateInput("Bad Mail " + tag, "SPARES", null, null, "not-an-email", null))), "BAD_EMAIL");
        assertThat(as(BUYER, () -> suppliers.saveProfile(added.id(), new SupplierContactInput("Mr Delta", "Fast on bearings"))).contactPerson()).isEqualTo("Mr Delta");
        assertThat(as(BUYER, () -> suppliers.update(added.id(), new SupplierCreateInput(null, "ENERGY", null, null, null, null))).category()).isEqualTo("ENERGY");

        var req = approvedRequisition("MAINTENANCE", "CONSUMABLES", "NORMAL", null, "PIECE", "5", "100.00");
        var open = as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(added.id(), null, terms(price(req, "100.00")))));
        assertRule(() -> as(BUYER, () -> suppliers.setStatus(added.id(), new SupplierStatusInput("BLOCKED"))), "OPEN_ORDERS");
        as(BUYER, () -> orders.cancel(open.id(), new PurchaseNote("Changed supplier")));
        assertThat(as(BUYER, () -> suppliers.setStatus(added.id(), new SupplierStatusInput("BLOCKED"))).status()).isEqualTo("BLOCKED");
        assertRule(() -> as(BUYER, () -> orders.direct(req.id(), new PurchaseDirectInput(added.id(), null, terms(price(req, "100.00"))))), "SUPPLIER_BLOCKED");

        assertRule(() -> as(BUYER, () -> settings.update(new PurchaseSettingsInput(new BigDecimal("1"), 3, BigDecimal.TEN, BigDecimal.ONE))), "FORBIDDEN");
        assertRule(() -> as(GM, () -> settings.update(new PurchaseSettingsInput(new BigDecimal("1"), 11, BigDecimal.TEN, BigDecimal.ONE))), "BAD_NUMBER");
        assertRule(() -> as(GM, () -> settings.update(new PurchaseSettingsInput(new BigDecimal("1"), 3, BigDecimal.TEN, new BigDecimal("21")))), "BAD_NUMBER");
        assertRule(() -> as(BUYER, () -> settings.setBudget(new PurchaseBudgetInput("FINANCE", clock.today().getYear(), BigDecimal.TEN))), "FORBIDDEN");
        assertRule(() -> as(GM, () -> settings.setBudget(new PurchaseBudgetInput("NOWHERE", clock.today().getYear(), BigDecimal.TEN))), "BAD_CHOICE");
        assertRule(() -> as(GM, () -> settings.setAccount("SPARES", new PurchaseAccountInput("5500"))), "FORBIDDEN");
        assertRule(() -> as(FINANCE_MANAGER, () -> settings.setAccount("SPARES", new PurchaseAccountInput("99999999"))), "UNKNOWN_ACCOUNT");
        assertThat(as(FINANCE_MANAGER, () -> settings.setAccount("SPARES", new PurchaseAccountInput("5500"))).accounts())
                .anySatisfy(a -> assertThat(a.accountCode()).isEqualTo("5500"));
        assertThat(as(STAFF, () -> dashboard.options())).containsKeys("departments", "categories", "units");
        var wanted = item("SPARE", "PIECE", "TPW");
        var full = item("RAW_MATERIAL", "TONNE", "TPF");
        as(SUPERVISOR, () -> ledger.saveItem(wanted.id(), new ItemInput(wanted.code(), wanted.name(), "SPARE", "PIECE", null, null, new BigDecimal("1000000"), true, false)));
        as(SUPERVISOR, () -> ledger.saveItem(full.id(), new ItemInput(full.code(), full.name(), "RAW_MATERIAL", "TONNE", null, null, BigDecimal.ZERO, true, false)));
        assertThat(as(STAFF, () -> dashboard.options()).get("items")).asInstanceOf(org.assertj.core.api.InstanceOfAssertFactories.LIST)
                .anySatisfy(i -> assertThat(i).isEqualTo(java.util.Map.of("id", wanted.id(), "code", wanted.code(), "name", wanted.name(), "uom", "PIECE", "kind", "SPARE")));
        var overview = as(GM, () -> dashboard.overview());
        var toOrder = (List<java.util.Map<String, Object>>) overview.get("toOrder");
        assertThat(toOrder).hasSizeLessThanOrEqualTo(50).noneMatch(i -> i.get("id").equals(full.id()));
        var row = toOrder.stream().filter(i -> i.get("id").equals(wanted.id())).findFirst().orElseThrow();
        assertThat(row).containsOnlyKeys("id", "code", "name", "kind", "uom", "onHand", "reorderLevel").containsEntry("kind", "SPARE").containsEntry("uom", "PIECE");
        assertThat((BigDecimal) row.get("onHand")).isEqualByComparingTo("0");
        assertThat((BigDecimal) row.get("reorderLevel")).isEqualByComparingTo("1000000");
        var month = (java.util.Map<String, Object>) overview.get("spentThisMonth");
        assertThat(month).containsOnlyKeys("month", "totalGhs", "orders", "byDepartment");
        assertThat(month.get("month")).isEqualTo(clock.today().toString().substring(0, 7));
        assertThat((BigDecimal) month.get("totalGhs")).isGreaterThanOrEqualTo(BigDecimal.ZERO);
        assertThat(as(GM, () -> dashboard.overview())).containsKeys("tiles", "spentThisYear", "budgets");
        assertRule(() -> as(STAFF, () -> dashboard.overview()), "FORBIDDEN");

        new TransactionTemplate(transactions).executeWithoutResult(tx -> {
            UUID cement = Ids.newId();
            String sku = "CEM-ALLOC-50";
            jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit) VALUES (:id, :code, :name, 'FINISHED_GOOD', 'BAG', :sku, 50)")
                    .param("id", cement).param("code", "TPC" + tag).param("name", "Test cement " + tag).param("sku", sku).update();
            var stock = as(BUYER, () -> stockView.stock());
            assertThat(stock).extracting(PurchaseStockView::id).contains(full.id()).doesNotContain(cement, wanted.id());
            assertThat(stock).extracting(PurchaseStockView::kind).doesNotContain("FINISHED_GOOD", "SPARE");
            UUID boq = Ids.newId();
            UUID prod = Ids.newId();
            jdbc.sql("INSERT INTO production.boqs (id, product_sku, version, status, created_by, created_name) VALUES (:id, :sku, 1, 'DRAFT', 'x', 'x')")
                    .param("id", boq).param("sku", sku).update();
            jdbc.sql("""
                    INSERT INTO production.orders (id, prod_no, product_sku, item_id, boq_id, planned_tonnes, planned_for, created_by, created_name)
                    VALUES (:id, :no, :sku, :item, :boq, 100, :day, 'x', 'x')
                    """).param("id", prod).param("no", "PR-T" + tag).param("sku", sku).param("item", cement).param("boq", boq).param("day", clock.today().plusDays(2)).update();
            jdbc.sql("INSERT INTO production.order_materials (order_id, item_id, qty_per_tonne, allowance_pct, issued) VALUES (:o, :i, 0.5, 10, 5)")
                    .param("o", prod).param("i", full.id()).update();
            var plan = as(BUYER, () -> stockView.plan());
            assertThat(plan.plans()).anySatisfy(p -> {
                assertThat(p.prodNo()).isEqualTo("PR-T" + tag);
                assertThat(p.statusWords()).isEqualTo("Planned");
            });
            assertThat(plan.materials()).filteredOn(m -> m.itemId().equals(full.id())).singleElement().satisfies(m -> {
                assertThat(m.needed()).isEqualByComparingTo("50.000");
                assertThat(m.shortBy()).isEqualByComparingTo("50.000");
            });
            tx.setRollbackOnly();
        });
        assertRule(() -> as(FINANCE, () -> stockView.stock()), "FORBIDDEN");
        assertRule(() -> as(FINANCE, () -> stockView.plan()), "FORBIDDEN");

        String csv = as(BUYER, () -> dashboard.report(null, null, null));
        assertThat(csv).startsWith("Order,Ordered on,");
        assertThat(PurchaseDashboard.cell("=HYPERLINK(\"x\")")).startsWith("\"'=");
        assertThat(PurchaseDashboard.cell("+1")).startsWith("\"'+");
        assertThat(PurchaseDashboard.cell("-1")).startsWith("\"'-");
        assertThat(PurchaseDashboard.cell("@sum")).startsWith("\"'@");
        assertThat(PurchaseDashboard.cell("Plain, text")).isEqualTo("\"Plain, text\"");
        assertRule(() -> as(STAFF, () -> dashboard.report(null, null, null)), "FORBIDDEN");
        assertThat(as(BUYER, () -> dashboard.report("open", null, null))).startsWith("Order,Ordered on,Supplier,Deliver by");
        assertThat(as(BUYER, () -> dashboard.report("deliveries", null, null))).startsWith("Delivery,Delivered on,Order,Supplier,Delivery note,Weighbridge ticket");
        assertThat(as(BUYER, () -> dashboard.report("uninvoiced", null, null))).startsWith("Delivery,Delivered on,Order,Supplier,Item");
        assertThat(as(FINANCE, () -> dashboard.report("uninvoiced", null, null))).startsWith("Delivery,");
        assertThat(as(FINANCE, () -> dashboard.report("onhold", null, null))).startsWith("Invoice,Invoice date");
        assertRule(() -> as(FINANCE, () -> dashboard.report("open", null, null)), "FORBIDDEN");
        assertRule(() -> as(STAFF, () -> dashboard.report("onhold", null, null)), "FORBIDDEN");
        assertRule(() -> as(BUYER, () -> dashboard.report("nonsense", null, null)), "BAD_CHOICE");
        assertRule(() -> as(BUYER, () -> dashboard.report(null, clock.today(), clock.today().minusDays(1))), "BAD_DATE");
    }


    private UUID supplier(String name, String email) {
        return as(BUYER, () -> suppliers.create(new SupplierCreateInput(name + " " + tag, "SPARES", null, null, email, null))).id();
    }

    private StockLedger.StockItemView item(String kind, String uom, String prefix) {
        return as(SUPERVISOR, () -> ledger.saveItem(null, new ItemInput(prefix + tag, "Test item " + prefix + tag, kind, uom, null, null, null, true, false)));
    }

    private RequisitionView approvedRequisition(String department, String category, String urgency, StockLedger.StockItemView item, String unit, String qty, String price) {
        var req = as(STAFF, () -> requisitions.create(requisition(department, category, urgency, line("Test goods " + tag, qty, unit, price, item))));
        return as(GM, () -> requisitions.approve(req.id(), new PurchaseNote("Go ahead")));
    }

    private RequisitionInput requisition(String department, String category, String urgency, RequisitionLineInput... lines) {
        return new RequisitionInput("Test purchase " + tag, department, category, "Needed for the plant", clock.today().plusDays(10), urgency, null, null, List.of(lines));
    }

    private RequisitionLineInput line(String what, String qty, String unit, String price, StockLedger.StockItemView item) {
        return new RequisitionLineInput(what, new BigDecimal(qty), unit, new BigDecimal(price), item == null ? null : item.id());
    }

    private PurchaseTermsInput terms(List<PurchaseLineInput> lines) {
        return new PurchaseTermsInput("GHS", null, null, clock.today().plusDays(14), "DAP", null, null, "Delivery to the stores", lines);
    }

    private List<PurchaseLineInput> price(RequisitionView req, String price) {
        return price(req, price, null, null);
    }

    private List<PurchaseLineInput> price(RequisitionView req, String price, String ignored, String method) {
        return as(GM, () -> requisitions.get(req.id())).lines().stream()
                .map(l -> new PurchaseLineInput(l.id(), null, new BigDecimal(price), method)).toList();
    }

    private boolean arrive(UUID ticket, String no, UUID supplier, StockLedger.StockItemView item, String tonnes) {
        return as(SYSTEM, () -> receiving.attach(ticket, no, supplier, item.code(), new BigDecimal(tonnes), clock.today())).isPresent();
    }

    private static void waitFor(Supplier<Boolean> done) {
        for (int i = 0; i < 100 && !done.get(); i++) {
            try {
                Thread.sleep(150);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }

    private UUID ticketRow(UUID supplier, UUID item, String no) {
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO weighbridge.tickets (id, ticket_no, source, operation, weighed_at, vehicle_reg, item_id, material, supplier_id, supplier_name, gross_kg,
                    gross_at, tare_kg, tare_at, status, outcome)
                VALUES (:id, :no, 'SCALE', 'RECEIPT', :at, 'GT 1234-26', :item, 'Gypsum', :s, 'Test supplier', 20000, :at, 15000, :at, 'EXITED', 'RECEIVED')
                """).param("id", id).param("no", no).param("at", OffsetDateTime.now().minusHours(1)).param("item", item).param("s", supplier).update();
        return id;
    }

    private QuoteRecordInput quote(String price, UUID line, int days) {
        return new QuoteRecordInput(false, "GHS", days == 0 ? 400 : days, "30 days", clock.today().plusDays(30), null, List.of(new QuotePriceInput(line, new BigDecimal(price))));
    }

    private PurchaseReceiptInput receipt(String note, PurchaseOrderView order, String received, String rejected, String reason) {
        return new PurchaseReceiptInput(note, clock.today(), null, List.of(new PurchaseReceiptLineInput(order.lines().get(0).id(), new BigDecimal(received),
                new BigDecimal(rejected), reason)));
    }

    private PurchaseInvoiceInput invoice(String no, String printed, String price, UUID... receiptLines) {
        UUID id = Ids.newId();
        files.upload("INVOICE", id, null, null, new MockMultipartFile("file", "invoice.pdf", "application/pdf", "%PDF-1.4\n%test\n".getBytes()));
        return new PurchaseInvoiceInput(no, clock.today(), new BigDecimal(printed), List.of(receiptLines), price == null ? null
                : List.of(new PurchaseInvoicePriceInput(orderLineOf(receiptLines[0]), new BigDecimal(price))), id);
    }

    private UUID orderLineOf(UUID receiptLine) {
        return jdbc.sql("SELECT order_line_id FROM procurement.receipt_lines WHERE id = :id").param("id", receiptLine).query(UUID.class).optional().orElse(UUID.randomUUID());
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    static CurrentUser both() {
        Set<Permission> p = new HashSet<>(RoleGrants.permissionsFor(Set.of(Roles.PROCUREMENT_OFFICER)));
        p.addAll(EnumSet.of(Permission.PROCUREMENT_APPROVE));
        return new CurrentUser("t-pc-both", "t-pc-both", "Both Hats", null, Set.of(Roles.PROCUREMENT_OFFICER), p, Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class).satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
