package com.pms.finance.payables.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.ledger.internal.LedgerAdminService;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.reporting.internal.ReportsService;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.YearMonth;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * The accounts payable controls: bills held for a match difference and the three ways out, the cumulative quantity
 * check, purchase price variance and the exchange difference since receipt, withholding tax rules, supplier credit
 * notes and advances, goods returned before the invoice, landed cost, the second signature on payment runs, and the
 * payables tie-out.
 */
@SpringBootTest
@ActiveProfiles("test")
class PayablesControlsIntegrationTest {

    static final CurrentUser OFFICER = person("t-ap-officer", "Test Payables Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-ap-manager", "Test Finance Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser EXECUTIVE = person("t-ap-executive", "Test Executive", Roles.EXECUTIVE);
    static final CurrentUser EXECUTIVE_TWO = person("t-ap-executive2", "Second Executive", Roles.EXECUTIVE);
    static final CurrentUser STORES = person("t-ap-stores", "Test Stores", Roles.FINANCE_OFFICER);

    @Autowired JdbcClient jdbc;
    @Autowired PayablesService payables;
    @Autowired SupplierCredits credits;
    @Autowired PayablesAccruals accruals;
    @Autowired ApprovalService approvals;
    @Autowired LedgerApi ledger;
    @Autowired LedgerAdminService ledgerAdmin;
    @Autowired ReportsService reports;
    @Autowired FinanceClock clock;
    @Autowired com.pms.finance.banking.internal.BankingService banking;
    @Autowired com.pms.finance.banking.internal.SupplierPaymentMatching bankMatches;
    @Autowired com.pms.finance.inventory.InventoryApi inventory;
    @Autowired com.pms.finance.reporting.internal.TaxReconciliation taxReconciliation;

    /* ================================================================ held bills */

    @Test
    void aPriceDifferenceHoldsTheBillUntilACreditNoteAVoidOrAPoAmendment() {
        UUID s = supplier("GOODS", true, false);
        LocalDate today = clock.today();
        String g1 = receive(s, "GHS", today, "CLINKER", "100", "TONNE", "50.00");

        UUID held = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g1, "CLINKER", "100", "52.00"))));
        Map<String, Object> b = payables.bill(held);
        assertThat(b.get("status")).isEqualTo("ON_HOLD");
        assertThat((String) b.get("hold_reason")).contains("price 52.00 differs from the received cost 50.00");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.submitBill(held)))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("on hold");

        // 1. the supplier's credit note: the bill goes back to draft, the note posts with it
        as(OFFICER, () -> payables.releaseWithCreditNote(held, new SupplierCredits.CreditInput("CN-" + tag(), new BigDecimal("200.00"),
                "Price back to the order", null)));
        assertThat(payables.bill(held).get("status")).isEqualTo("DRAFT");
        BigDecimal ppvBefore = ledger.balance(AccountPurpose.PPV, null, null, null);
        BigDecimal grniBefore = ledger.balance(AccountPurpose.GRNI, null, null, null);
        approve(as(OFFICER, () -> payables.submitBill(held)).id(), MANAGER);
        Map<String, Object> posted = payables.bill(held);
        assertThat(posted.get("status")).isEqualTo("POSTED");
        assertThat((BigDecimal) posted.get("credited_total")).isEqualByComparingTo("200.00");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> notes = (List<Map<String, Object>>) posted.get("debit_notes");
        assertThat(notes).singleElement().satisfies(n -> assertThat(n.get("status")).isEqualTo("POSTED"));
        // the bill cleared 5,000 from goods received not invoiced and put 200 on price variance; the credit note took it off again
        assertThat(grniBefore.subtract(ledger.balance(AccountPurpose.GRNI, null, null, null))).isEqualByComparingTo("5000.00");
        assertThat(ledger.balance(AccountPurpose.PPV, null, null, null)).isEqualByComparingTo(ppvBefore);

        // 2. a corrected invoice: the held bill is voided and the same invoice number entered again
        String g2 = receive(s, "GHS", today, "CLINKER", "40", "TONNE", "50.00");
        String invoice = "INV-" + tag();
        UUID wrong = as(OFFICER, () -> payables.createBill(bill(s, invoice, "GHS", null, line(g2, "CLINKER", "40", "55.00"))));
        assertThat(payables.bill(wrong).get("status")).isEqualTo("ON_HOLD");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.voidBill(wrong, "")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Say why");
        as(OFFICER, () -> payables.voidBill(wrong, "Corrected invoice to follow"));
        assertThat(payables.bill(wrong).get("status")).isEqualTo("VOID");
        UUID corrected = as(OFFICER, () -> payables.createBill(bill(s, invoice, "GHS", null, line(g2, "CLINKER", "40", "50.00"))));
        assertThat(payables.bill(corrected)).containsEntry("status", "DRAFT").containsEntry("match_status", "MATCHED");

        // 3. the finance manager accepts the difference against a PO amendment
        String g3 = receive(s, "GHS", today, "CLINKER", "10", "TONNE", "50.00");
        UUID amended = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g3, "CLINKER", "10", "51.00"))));
        assertThatThrownBy(() -> as(MANAGER, () -> payables.releaseHold(amended, new PayablesService.ReleaseInput(" ", "Agreed"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("PO amendment");
        as(MANAGER, () -> payables.releaseHold(amended, new PayablesService.ReleaseInput("PO-AMD-7", "New price agreed for the quarter")));
        assertThat(payables.bill(amended)).containsEntry("status", "DRAFT").containsEntry("release_kind", "PO_AMENDMENT")
                .containsEntry("release_ref", "PO-AMD-7").containsEntry("released_name", "Test Finance Manager");
    }

    @Test
    void theQuantityCheckCountsEarlierBillsAndReturns() {
        UUID s = supplier("GOODS", true, false);
        String g = receive(s, "GHS", clock.today(), "GYPSUM", "100", "TONNE", "40.00");
        UUID first = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "GYPSUM", "60", "40.00"))));
        assertThat(payables.bill(first).get("status")).isEqualTo("DRAFT");
        UUID second = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "GYPSUM", "50", "40.00"))));
        assertThat(payables.bill(second).get("status")).isEqualTo("ON_HOLD");
        assertThat((String) payables.bill(second).get("hold_reason")).contains("billed 50 on top of 60 on earlier bills but received 100");

        // a return is limited to what is neither billed nor returned
        assertThatThrownBy(() -> as(STORES, () -> accruals.returnGoods(g, new PayablesAccruals.ReturnInput("GYPSUM", new BigDecimal("30"), "Wet"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("neither billed nor returned");
        as(OFFICER, () -> payables.voidBill(second, "Billed twice by mistake"));
        BigDecimal grniBefore = ledger.balance(AccountPurpose.GRNI, null, null, null);
        Map<String, Object> ret = as(STORES, () -> accruals.returnGoods(g, new PayablesAccruals.ReturnInput("GYPSUM", new BigDecimal("30"), "Wet on arrival")));
        assertThat((BigDecimal) ret.get("value")).isEqualByComparingTo("1200.00");
        assertThat(grniBefore.subtract(ledger.balance(AccountPurpose.GRNI, null, null, null))).isEqualByComparingTo("1200.00");

        UUID third = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "GYPSUM", "15", "40.00"))));
        assertThat((String) payables.bill(third).get("hold_reason")).contains("less 30 returned");
        UUID fourth = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "GYPSUM", "10", "40.00"))));
        // the held third bill counts too until it is voided
        assertThat(payables.bill(fourth).get("status")).isEqualTo("ON_HOLD");
        as(OFFICER, () -> payables.voidBill(third, "Over-billed"));
        as(OFFICER, () -> payables.voidBill(fourth, "Re-entered"));
        UUID fifth = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "GYPSUM", "10", "40.00"))));
        assertThat(payables.bill(fifth).get("status")).isEqualTo("DRAFT");
    }

    /* ================================================================ price variance and exchange difference */

    @Test
    void aForeignBillSplitsTheReceivedCostTheExchangeDifferenceAndThePriceVariance() {
        LocalDate received = clock.today().minusDays(2);
        as(MANAGER, () -> ledgerAdmin.saveRate("USD", received, new BigDecimal("12.00"), "test"));
        UUID s = supplier("GOODS", false, false);
        String g = receive(s, "USD", received, "CLINKER", "1000", "TONNE", "50.00");
        List<PayablesApi.SubLedgerTie> tieBefore = accruals.tieOut(clock.today());

        UUID b = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "USD", new BigDecimal("12.50"), line(g, "CLINKER", "1000", "50.40"))));
        Map<String, Object> draft = payables.bill(b);
        assertThat(draft).containsEntry("status", "DRAFT").containsEntry("match_status", "MATCHED");
        assertThat((BigDecimal) draft.get("wht_amount")).as("imported goods from a non-resident: no withholding").isEqualByComparingTo("0");
        @SuppressWarnings("unchecked")
        Map<String, Object> l = ((List<Map<String, Object>>) draft.get("lines")).getFirst();
        assertThat((BigDecimal) l.get("grn_cost")).isEqualByComparingTo("600000.00");
        assertThat((BigDecimal) l.get("fx_difference")).isEqualByComparingTo("25000.00");
        assertThat((BigDecimal) l.get("ppv")).isEqualByComparingTo("5000.00");

        BigDecimal ppv = ledger.balance(AccountPurpose.PPV, null, null, null);
        BigDecimal fxLoss = ledger.balance(AccountPurpose.FX_LOSS, null, null, null);
        BigDecimal ap = ledger.balance(AccountPurpose.PAYABLES, null, s, null);
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        assertThat(ledger.balance(AccountPurpose.PPV, null, null, null).subtract(ppv)).isEqualByComparingTo("5000.00");
        assertThat(ledger.balance(AccountPurpose.FX_LOSS, null, null, null).subtract(fxLoss)).isEqualByComparingTo("25000.00");
        assertThat(ledger.balance(AccountPurpose.PAYABLES, null, s, null).subtract(ap).abs()).isEqualByComparingTo("630000.00");
        assertTieOutUnchanged(tieBefore);

        // month end: the variance goes to cost of sales, a quarter of it kept in stock
        YearMonth month = YearMonth.from(clock.today());
        Map<String, Object> closed = as(MANAGER, () -> accruals.closePpv(new PayablesAccruals.PpvCloseInput(month.toString(), new BigDecimal("25"))));
        assertThat((BigDecimal) closed.get("open")).isEqualByComparingTo("0");
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> closes = (List<Map<String, Object>>) closed.get("closes");
        Map<String, Object> last = closes.getLast();
        BigDecimal total = (BigDecimal) last.get("ppv_total");
        assertThat(((BigDecimal) last.get("to_inventory")).add((BigDecimal) last.get("to_cost_of_sales"))).isEqualByComparingTo(total);
        assertThatThrownBy(() -> as(MANAGER, () -> accruals.closePpv(new PayablesAccruals.PpvCloseInput(month.toString(), BigDecimal.ZERO))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("no purchase price variance left");
    }

    /* ================================================================ withholding tax */

    @Test
    void withholdingFollowsResidenceTheLinesAndTheExemptionCertificate() {
        UUID consultant = supplier("SERVICES", false, false);
        UUID b = as(OFFICER, () -> payables.createBill(bill(consultant, "INV-" + tag(), "GHS", null,
                new PayablesService.BillLine("Technical audit", "6300", null, null, BigDecimal.ONE, new BigDecimal("1000.00"), "EXEMPT", true, null, null),
                new PayablesService.BillLine("Import duty passed on at cost", "6300", null, null, BigDecimal.ONE, new BigDecimal("500.00"), "EXEMPT", false, null, null))));
        assertThat((BigDecimal) payables.bill(b).get("wht_rate")).isEqualByComparingTo("20.00");
        assertThat((BigDecimal) payables.bill(b).get("wht_amount")).as("20% on the service, none on the duty").isEqualByComparingTo("200.00");

        // only the finance manager sets the tax profile
        UUID s = supplier("SERVICES", true, false);
        assertThatThrownBy(() -> as(OFFICER, () -> payables.saveSupplier(s, exemption(true, "GRA/EX/1", clock.today().plusDays(10)))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the finance manager");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.saveSupplier(s, profile("WORKS", null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the finance manager");
        as(OFFICER, () -> payables.saveSupplier(s, profile(null, "accounts@consult.example")));
        assertThatThrownBy(() -> as(MANAGER, () -> payables.saveSupplier(s, exemption(true, "GRA/EX/0", clock.today().minusDays(1)))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already expired");
        assertThatThrownBy(() -> as(MANAGER, () -> payables.saveSupplier(s, exemption(true, " ", clock.today().plusDays(10)))))
                .as("an exemption needs the certificate's number").isInstanceOf(BusinessRuleException.class).hasMessageContaining("certificate's number and expiry");
        assertThatThrownBy(() -> as(MANAGER, () -> payables.saveSupplier(s, exemption(true, "GRA/EX/9", null))))
                .as("and its expiry").isInstanceOf(BusinessRuleException.class).hasMessageContaining("certificate's number and expiry");
        LocalDate expires = clock.today().plusDays(10);
        as(MANAGER, () -> payables.saveSupplier(s, exemption(true, "GRA/EX/2", expires)));
        Map<String, Object> withCert = as(MANAGER, () -> payables.addWhtCertificate(s, "exemption.pdf",
                "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII)));
        assertThat(withCert.get("wht_certificate")).isNotNull();
        assertThat((BigDecimal) withCert.get("wht_rate_now")).isEqualByComparingTo("0");

        UUID covered = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, expense("1000.00"))));
        assertThat((BigDecimal) payables.bill(covered).get("wht_amount")).isEqualByComparingTo("0");
        // a bill dated after the certificate expires is withheld again, by itself
        UUID after = as(OFFICER, () -> payables.createBill(new PayablesService.BillInput(s, "INV-" + tag(), expires.plusDays(1), null, "GHS", null,
                null, null, List.of(expense("1000.00")))));
        assertThat((BigDecimal) payables.bill(after).get("wht_amount")).isEqualByComparingTo("75.00");
    }

    /* ================================================================ credit notes, advances, two signatures */

    @Test
    void creditNotesAndAdvancesReduceWhatIsPaidAndTheRunNeedsTwoSignatures() {
        UUID s = supplier("GOODS", true, false);
        List<PayablesApi.SubLedgerTie> tieBefore = accruals.tieOut(clock.today());
        UUID b = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, expense("10000.00"))));
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        assertThat((BigDecimal) payables.bill(b).get("wht_amount")).isEqualByComparingTo("300.00");

        // the supplier's credit note, approved by the finance manager
        Map<String, Object> note = as(OFFICER, () -> credits.createDebitNote(b, new SupplierCredits.CreditInput("SCN-" + tag(),
                new BigDecimal("1000.00"), "Short delivery", null)));
        assertThat(note.get("status")).isEqualTo("PENDING_APPROVAL");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(b)))))
                .as("a bill with a credit note waiting is left out of runs").isInstanceOf(BusinessRuleException.class);
        approve((UUID) note.get("approval_request_id"), MANAGER);
        Map<String, Object> credited = payables.bill(b);
        assertThat((BigDecimal) credited.get("credited_total")).isEqualByComparingTo("1000.00");
        assertThat((BigDecimal) credited.get("wht_amount")).as("withholding follows the lower amount").isEqualByComparingTo("270.00");

        // an advance, approved, paid and applied, stopping short of the tax still to withhold
        Map<String, Object> adv = as(OFFICER, () -> credits.createAdvance(new SupplierCredits.AdvanceInput(s, "GHS", new BigDecimal("9000.00"),
                "PO-ADV-1", "Deposit on the sacks order")));
        approve((UUID) adv.get("approval_request_id"), MANAGER);
        UUID advId = (UUID) adv.get("id");
        BigDecimal advancesBefore = ledger.balance(AccountPurpose.SUPPLIER_ADVANCES, null, null, null);
        as(OFFICER, () -> credits.markAdvancePaid(advId, "TRF-" + tag()));
        assertThat(ledger.balance(AccountPurpose.SUPPLIER_ADVANCES, null, null, null).subtract(advancesBefore)).isEqualByComparingTo("9000.00");
        assertThatThrownBy(() -> as(OFFICER, () -> credits.applyAdvance(b, advId, new BigDecimal("8800.00"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("withholds the 270.00");
        Map<String, Object> applied = as(OFFICER, () -> credits.applyAdvance(b, advId, new BigDecimal("5000.00")));
        assertThat(applied.get("status")).isEqualTo("PAID");
        assertThat(payables.bill(b)).containsEntry("status", "PART_PAID");

        // the run pays the rest, net of withholding, after the finance manager and the executive both sign
        UUID run = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(b))));
        Map<String, Object> item = jdbc.sql("SELECT * FROM payables.payment_run_items WHERE run_id = :r").param("r", run).query().singleRow();
        assertThat((BigDecimal) item.get("amount")).isEqualByComparingTo("4000.00");
        assertThat((BigDecimal) item.get("wht_amount")).isEqualByComparingTo("270.00");
        UUID request = as(OFFICER, () -> payables.submitRun(run)).id();
        ApprovalService.RequestView first = as(MANAGER, () -> approvals.decide(request, true, "Cash checked"));
        assertThat(first.status()).isEqualTo("PENDING");
        assertThat(first.signatureCount()).isEqualTo(1);
        assertThatThrownBy(() -> as(MANAGER, () -> approvals.decide(request, true, "Again")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already signed");
        assertThatThrownBy(() -> as(OFFICER, () -> approvals.decide(request, true, null))).isInstanceOf(BusinessRuleException.class);
        assertThat(as(EXECUTIVE, () -> approvals.decide(request, true, "Second signature")).status()).isEqualTo("APPROVED");
        assertThat(jdbc.sql("SELECT approved_name FROM payables.payment_runs WHERE id = :r").param("r", run).query(String.class).single())
                .isEqualTo("Test Finance Manager and Test Executive");
        jdbc.sql("UPDATE payables.suppliers SET email = 'accounts@supplier.example', bank_name = 'GCB Bank', bank_account = '1021130009876' WHERE id = :s")
                .param("s", s).update();
        as(OFFICER, () -> {
            payables.confirmPayout((UUID) item.get("id"), "PAY-" + tag(), null);
            return null;
        });
        Map<String, Object> paid = payables.bill(b);
        assertThat(paid.get("status")).isEqualTo("PAID");
        assertThat((BigDecimal) paid.get("wht_withheld")).isEqualByComparingTo("270.00");
        // The supplier is e-mailed a remittance advice: what was paid, the tax kept back, and the account only by its last digits.
        Map<String, Object> remit = awaitRow("SELECT recipient, subject, template, html, body FROM notifications.outbox"
                + " WHERE related_type = 'supplier_payment' AND related_id = :i", (UUID) item.get("id"));
        assertThat(remit.get("recipient")).isEqualTo("accounts@supplier.example");
        assertThat(remit.get("template")).isEqualTo("remit");
        assertThat((String) remit.get("subject")).startsWith("Remittance advice: GH₵ ");
        assertThat((String) remit.get("html")).contains("Withholding tax kept back for GRA").contains("••••9876").doesNotContain("1021130009876");
        assertThat((String) remit.get("body")).contains("Withholding tax kept back for GRA: GH₵ 270.00");
        assertTieOutUnchanged(tieBefore);

        // a co-signer alone cannot finish a run: an approver signs too
        UUID b2 = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, expense("500.00"))));
        approve(as(OFFICER, () -> payables.submitBill(b2)).id(), MANAGER);
        UUID run2 = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(b2))));
        UUID request2 = as(OFFICER, () -> payables.submitRun(run2)).id();
        as(EXECUTIVE, () -> approvals.decide(request2, true, "First"));
        assertThatThrownBy(() -> as(EXECUTIVE_TWO, () -> approvals.decide(request2, true, "Second")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("signs this request too");
        assertThat(as(MANAGER, () -> approvals.decide(request2, true, "Approver")).status()).isEqualTo("APPROVED");
    }

    /* ================================================================ landed cost, journals, reports */

    @Test
    void landedCostIsSpreadOverTheReceiptsItBroughtIn() {
        UUID goods = supplier("GOODS", true, false);
        UUID haulier = supplier("SERVICES", true, false);
        LocalDate today = clock.today();
        // A material of its own, all of it still in store, so the whole haulage goes to stock whatever else the plant used.
        String sku = "MAT-" + tag();
        UUID item = Ids.newId();
        jdbc.sql("INSERT INTO inventory.items(id, code, name, kind, uom) VALUES (:id, :s, :s, 'RAW_MATERIAL', 'TONNE')").param("id", item).param("s", sku).update();
        String g1 = receive(goods, "GHS", today, sku, "100", "TONNE", "100.00");
        String g2 = receive(goods, "GHS", today, sku, "300", "TONNE", "100.00");
        as(STORES, () -> {
            inventory.receive(Ids.newId(), g1, item, new BigDecimal("100"), clock.now(), "All still in store");
            inventory.receive(Ids.newId(), g2, item, new BigDecimal("300"), clock.now(), "All still in store");
            return null;
        });
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createBill(bill(haulier, "INV-" + tag(), "GHS", null,
                new PayablesService.BillLine("Haulage", null, g1, null, BigDecimal.ONE, new BigDecimal("4000.00"), "EXEMPT", true, "VALUE", List.of(g1, g2))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("spread over the receipts");

        UUID b = as(OFFICER, () -> payables.createBill(bill(haulier, "INV-" + tag(), "GHS", null,
                new PayablesService.BillLine("Haulage, port to plant", null, null, null, BigDecimal.ONE, new BigDecimal("4000.00"), "EXEMPT", true, "WEIGHT", List.of(g1, g2)),
                new PayablesService.BillLine("Demurrage, vessel waited 2 days", "6410", null, null, BigDecimal.ONE, new BigDecimal("600.00"), "EXEMPT", true, null, null))));
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> landed = (List<Map<String, Object>>) payables.bill(b).get("landed");
        assertThat(landed).extracting(a -> ((BigDecimal) a.get("base_amount")).toPlainString()).containsExactlyInAnyOrder("1000.00", "3000.00");
        BigDecimal stock = ledger.balance(AccountPurpose.INVENTORY_RAW, null, null, null);
        BigDecimal demurrage = ledger.balance(AccountPurpose.DEMURRAGE, null, null, null);
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        assertThat(ledger.balance(AccountPurpose.INVENTORY_RAW, null, null, null).subtract(stock)).isEqualByComparingTo("4000.00");
        assertThat(ledger.balance(AccountPurpose.DEMURRAGE, null, null, null).subtract(demurrage)).isEqualByComparingTo("600.00");
        assertThat((BigDecimal) payables.bill(b).get("wht_amount")).isEqualByComparingTo("345.00");
    }

    @Test
    void aSupplierCreditNoteTakesItsTaxOffTheVatReturnsInputTax() {
        UUID s = supplier("GOODS", true, true);
        LocalDate today = clock.today();
        BigDecimal before = inputTax(today);
        UUID b = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null,
                new PayablesService.BillLine("Spares", "6300", null, null, BigDecimal.ONE, new BigDecimal("10000.00"), "STD"))));
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        BigDecimal billTax = (BigDecimal) payables.bill(b).get("tax_total");
        assertThat(billTax).isPositive();
        assertThat(inputTax(today).subtract(before)).isEqualByComparingTo(billTax);
        Map<String, Object> note = as(OFFICER, () -> credits.createDebitNote(b, new SupplierCredits.CreditInput("SCN-" + tag(),
                new BigDecimal("1000.00"), "Two units returned", null)));
        approve((UUID) note.get("approval_request_id"), MANAGER);
        BigDecimal noteTax = (BigDecimal) credits.note((UUID) note.get("id")).get("tax_amount");
        assertThat(noteTax).isPositive();
        assertThat(inputTax(today).subtract(before)).isEqualByComparingTo(billTax.subtract(noteTax));
    }

    private BigDecimal inputTax(LocalDate day) {
        return reports.run("vat-return", day, day, day, null).rows().stream().filter(r -> r.get("input") != null)
                .map(r -> new BigDecimal(String.valueOf(r.get("input")))).reduce(BigDecimal.ZERO, BigDecimal::add);
    }

    @Test
    void manualJournalsCannotTouchTradePayables() {
        String code = jdbc.sql("SELECT code FROM ledger.accounts WHERE purpose = 'payables'").query(String.class).single();
        UUID s = supplier("GOODS", true, false);
        assertThatThrownBy(() -> as(OFFICER, () -> ledgerAdmin.requestManualJournal(new LedgerAdminService.ManualJournalInput(clock.today(),
                "Clear an old balance", List.of(
                        new LedgerAdminService.ManualLine(code, new BigDecimal("100.00"), null, null, s, null, null),
                        new LedgerAdminService.ManualLine("6300", null, new BigDecimal("100.00"), null, null, null, null))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("supplier bills");
    }

    @Test
    void manualJournalsCannotTouchTradeReceivablesOrFinishedCement() {
        UUID customer = jdbc.sql("SELECT id FROM customers.customers ORDER BY created_at LIMIT 1").query(UUID.class).single();
        assertThatThrownBy(() -> as(OFFICER, () -> ledgerAdmin.requestManualJournal(new LedgerAdminService.ManualJournalInput(clock.today(),
                "Clear a customer balance", List.of(
                        new LedgerAdminService.ManualLine("1100", null, new BigDecimal("100.00"), customer, null, null, null),
                        new LedgerAdminService.ManualLine("6300", new BigDecimal("100.00"), null, null, null, null, null))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("invoices, receipts, credit notes");
        assertThatThrownBy(() -> as(OFFICER, () -> ledgerAdmin.requestManualJournal(new LedgerAdminService.ManualJournalInput(clock.today(),
                "Write stock up", List.of(
                        new LedgerAdminService.ManualLine("1220", new BigDecimal("100.00"), null, null, null, null, null),
                        new LedgerAdminService.ManualLine("6300", null, new BigDecimal("100.00"), null, null, null, null))))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("production, dispatches");
    }

    @Test
    void thePayablesReportsRun() {
        UUID s = supplier("GOODS", true, false);
        String g = receive(s, "GHS", clock.today(), "SACK-50", "1000", "EACH", "2.00");
        as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", null, line(g, "SACK-50", "1000", "2.20"))));
        LocalDate from = clock.today().minusDays(40);
        LocalDate to = clock.today();
        for (String key : List.of("grni-ageing", "bills-on-hold", "ppv", "landed-cost", "supplier-advances", "wht-withheld", "wht-exemptions",
                "payables-tie-out", "payables-ageing")) {
            ReportsService.Report r = reports.run(key, from, to, to, null);
            assertThat(r.columns()).as(key).isNotEmpty();
        }
        assertThat(reports.run("grni-ageing", from, to, to, null).rows()).anySatisfy(r -> assertThat(r.get("grn_no")).isEqualTo(g));
        assertThat(reports.run("payables-ageing", from, to, to, null).columns()).extracting(c -> c.label())
                .contains("Not yet due", "1–30 days", "31–60 days", "61–90 days", "Over 90 days");
        assertThat(reports.run("bills-on-hold", from, to, to, null).rows()).anySatisfy(r -> assertThat(r.get("state")).isEqualTo("On hold"));
        assertThatThrownBy(() -> reports.run("supplier-statement", from, to, to, null)).isInstanceOf(BusinessRuleException.class);
        UUID paidTo = supplier("GOODS", true, false);
        UUID b = as(OFFICER, () -> payables.createBill(bill(paidTo, "INV-" + tag(), "GHS", null, expense("1000.00"))));
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        ReportsService.Report statement = reports.run("supplier-statement", from, to, to, paidTo);
        assertThat(statement.rows()).singleElement().satisfies(r -> {
            assertThat(r.get("kind")).isEqualTo("Bill");
            assertThat((BigDecimal) r.get("balance")).isEqualByComparingTo("1000.00");
        });
    }

    @Test
    void receiptReservationsCannotBeBypassedByOmittingTheMaterialCode() {
        UUID supplier = supplier("GOODS", true, false);
        String grn = receive(supplier, "GHS", clock.today(), "GYPSUM", "100", "TONNE", "40.00");
        as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, line(grn, null, "60", "40.00"))));
        UUID excess = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, line(grn, "GYPSUM", "50", "40.00"))));
        assertThat(payables.bill(excess).get("status")).isEqualTo("ON_HOLD");
        as(OFFICER, () -> payables.voidBill(excess, "Duplicate quantity"));
        as(STORES, () -> accruals.returnGoods(grn, new PayablesAccruals.ReturnInput(null, new BigDecimal("30"), "Damaged goods")));
        assertThatThrownBy(() -> as(STORES, () -> accruals.returnGoods(grn,
                new PayablesAccruals.ReturnInput("GYPSUM", new BigDecimal("20"), "More damaged goods"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("neither billed nor returned");
        UUID otherSupplier = supplier("GOODS", true, false);
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createBill(bill(otherSupplier, "INV-" + tag(), "GHS", null,
                line(grn, "GYPSUM", "1", "40.00")))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("different supplier");
    }

    @Test
    void multiMaterialReceiptsRequireASelectedMaterialForBillsAndReturns() {
        UUID supplier = supplier("GOODS", true, false);
        String grn = "GRN-T-" + tag();
        String code = jdbc.sql("SELECT code FROM payables.suppliers WHERE id = :id").param("id", supplier).query(String.class).single();
        as(STORES, () -> payables.receiveGoods(new PayablesApi.GoodsReceived(grn, null, code, clock.today(), "GHS", "RAW", List.of(
                new PayablesApi.GoodsReceived.ReceivedLine("GYPSUM", "Gypsum", new BigDecimal("100"), "TONNE", new BigDecimal("40")),
                new PayablesApi.GoodsReceived.ReceivedLine("CLINKER", "Clinker", new BigDecimal("200"), "TONNE", new BigDecimal("50"))))));
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null,
                line(grn, null, "10", "40.00")))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("material code");
        assertThatThrownBy(() -> as(STORES, () -> accruals.returnGoods(grn,
                new PayablesAccruals.ReturnInput(null, BigDecimal.TEN, "Damaged goods"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("material code");
        Map<String, Object> returned = as(STORES, () -> accruals.returnGoods(grn,
                new PayablesAccruals.ReturnInput("CLINKER", BigDecimal.TEN, "Damaged clinker")));
        assertThat((BigDecimal) returned.get("value")).isEqualByComparingTo("500.00");
    }

    @Test
    void aSecondFinanceManagerCannotReplaceTheRequiredExecutiveCoSigner() {
        UUID supplier = supplier("GOODS", true, false);
        UUID bill = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, expense("1000.00"))));
        approve(as(OFFICER, () -> payables.submitBill(bill)).id(), MANAGER);
        UUID run = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(bill))));
        UUID request = as(OFFICER, () -> payables.submitRun(run)).id();
        approve(request, MANAGER);
        CurrentUser otherManager = person("t-ap-manager2", "Other manager", Roles.FINANCE_MANAGER);
        assertThatThrownBy(() -> approve(request, otherManager))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("co-signature");
        assertThat(approvals.get(request).status()).isEqualTo("PENDING");
        approve(request, EXECUTIVE);
        assertThat(approvals.get(request).status()).isEqualTo("APPROVED");
    }

    @Test
    void billDocumentsFollowTheBillAndLockAfterSubmission() {
        UUID supplier = supplier("GOODS", true, false);
        UUID bill = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, expense("1000"))));
        byte[] pdf = "%PDF-1.4\n1 0 obj<<>>endobj\ntrailer<<>>\n%%EOF".getBytes(StandardCharsets.US_ASCII);
        Map<String, Object> file = as(OFFICER, () -> payables.addBillFile(bill, "INVOICE", "invoice.pdf", pdf));
        UUID fileId = (UUID) file.get("id");
        assertThat(payables.billFile(bill, fileId).get("content")).isEqualTo(pdf);
        UUID other = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, expense("1000"))));
        assertThatThrownBy(() -> payables.billFile(other,fileId)).isInstanceOf(RuntimeException.class);
        as(OFFICER, () -> { payables.removeBillFile(bill,fileId); return null; });
        as(OFFICER, () -> payables.addBillFile(bill, "WAYBILL", "waybill.pdf", pdf));
        UUID kept = (UUID) as(OFFICER, () -> payables.addBillFile(bill, "INVOICE", "invoice.pdf", pdf)).get("id");
        UUID request = as(OFFICER, () -> payables.submitBill(bill)).id();
        assertThat(approvals.get(request).summary()).contains("Invoice copy attached");
        assertThatThrownBy(() -> as(OFFICER, () -> { payables.removeBillFile(bill,kept); return null; }))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("once it is submitted");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.addBillFile(bill,"INVOICE","fake.pdf","not pdf".getBytes(StandardCharsets.UTF_8))))
                .isInstanceOf(BusinessRuleException.class);
    }

    @Test
    void supplierWarningsAndUnappliedAdvancesStayVisibleToTheApprover() {
        UUID supplier = supplier("GOODS", true, false);
        assertThat(PayablesService.supplierChecks(payables.supplier(supplier),clock.today()))
                .extracting(w -> w.get("code")).contains("NO_TIN","NO_BANK");
        as(MANAGER, () -> payables.saveSupplier(supplier,exemption(true,"CERT-"+tag(),clock.today().plusDays(10))));
        assertThat(PayablesService.supplierChecks(payables.supplier(supplier),clock.today()))
                .extracting(w -> w.get("code")).contains("EXEMPTION_EXPIRING");
        Map<String,Object> advance = paidAdvance(supplier,"500");
        UUID bill = as(OFFICER, () -> payables.createBill(bill(supplier,"INV-"+tag(),"GHS",null,expense("1000"))));
        approve(as(OFFICER, () -> payables.submitBill(bill)).id(),MANAGER);
        UUID run = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null,null,List.of(bill))));
        assertThat(payables.runWarnings(run)).singleElement().satisfies(w -> assertThat(w.get("amount")).isEqualTo(new BigDecimal("500.00")));
        UUID request = as(OFFICER, () -> payables.submitRun(run)).id();
        assertThat(approvals.get(request).summary()).contains("paid advances still to apply");
    }

    @Test
    void bankMoneyOutMatchesPaymentsAndAdvancesOnceWithoutPostingTwice() {
        UUID supplier = supplier("GOODS",true,false);
        Map<String,Object> advance = paidAdvance(supplier,"700");
        UUID id=(UUID)advance.get("id");
        String reference=(String)advance.get("paid_ref");
        BigDecimal bankBefore=ledger.balance(AccountPurpose.BANK,null,null,null);
        UUID account=jdbc.sql("SELECT id FROM banking.bank_accounts WHERE ledger_account=(SELECT code FROM ledger.accounts WHERE purpose='bank') LIMIT 1").query(UUID.class).single();
        String csv="date,description,reference,amount\n"+clock.today()+",Supplier transfer,"+reference+",-700.00\n";
        Map<String,Object> imp=as(OFFICER,()->banking.importStatement(account,"out-"+tag()+".csv",csv.getBytes(StandardCharsets.UTF_8),Map.of()));
        UUID line=jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id=:i").param("i",imp.get("importId")).query(UUID.class).single();
        assertThat(jdbc.sql("SELECT status FROM banking.statement_lines WHERE id=:id").param("id",line).query(String.class).single()).isEqualTo("SUGGESTED");
        as(OFFICER,()->banking.confirm(line,null,null));
        assertThat(ledger.balance(AccountPurpose.BANK,null,null,null)).isEqualByComparingTo(bankBefore);
        assertThatThrownBy(()->as(OFFICER,()->banking.confirm(line,null,null))).isInstanceOf(BusinessRuleException.class);
        String csv2="date,description,reference,amount\n"+clock.today()+",Repeated transfer,"+reference+",-700.00\n";
        Map<String,Object> imp2=as(OFFICER,()->banking.importStatement(account,"out-"+tag()+".csv",csv2.getBytes(StandardCharsets.UTF_8),Map.of()));
        UUID line2=jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id=:i").param("i",imp2.get("importId")).query(UUID.class).single();
        assertThatThrownBy(()->as(OFFICER,()->bankMatches.confirm(line2,List.of(new com.pms.finance.banking.internal.SupplierPaymentMatching.PaymentRef("ADVANCE",id)))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already matched");
        assertThat(reports.run("outstanding-supplier-payments",null,null,clock.today()).rows()).noneSatisfy(r->assertThat(r.get("payout_ref")).isEqualTo(reference));
    }

    @Test
    void landedCostsSplitTheMappedMaterialPoolBetweenStockAndConsumedGoods() {
        String sku="MAT-"+tag();
        UUID item=Ids.newId();
        jdbc.sql("INSERT INTO inventory.items(id,code,name,kind,uom) VALUES(:id,:s,:s,'RAW_MATERIAL','TONNE')").param("id",item).param("s",sku).update();
        UUID supplier=supplier("GOODS",true,false);
        String grn=receive(supplier,"GHS",clock.today(),sku,"100","TONNE","10");
        as(STORES,()-> { inventory.receive(Ids.newId(),grn,item,new BigDecimal("40"),clock.now(),"Remaining stock for allocation test"); return null; });
        UUID haulier=supplier("SERVICES",true,false);
        UUID bill=as(OFFICER,()->payables.createBill(bill(haulier,"INV-"+tag(),"GHS",null,
                new PayablesService.BillLine("Freight",null,null,null,BigDecimal.ONE,new BigDecimal("1000"),"EXEMPT",true,"QUANTITY",List.of(grn)))));
        BigDecimal stock=ledger.balance(AccountPurpose.INVENTORY_RAW,null,null,null);
        BigDecimal cost=ledger.balance(AccountPurpose.COST_OF_SALES,null,null,null);
        approve(as(OFFICER,()->payables.submitBill(bill)).id(),MANAGER);
        assertThat(ledger.balance(AccountPurpose.INVENTORY_RAW,null,null,null).subtract(stock)).isEqualByComparingTo("400");
        assertThat(ledger.balance(AccountPurpose.COST_OF_SALES,null,null,null).subtract(cost)).isEqualByComparingTo("600");
        Map<String,Object> a=jdbc.sql("SELECT * FROM payables.landed_cost_allocations WHERE bill_id=:b").param("b",bill).query().singleRow();
        assertThat((BigDecimal)a.get("on_hand_share")).isEqualByComparingTo("0.4");
        assertThat((BigDecimal)a.get("to_stock")).isEqualByComparingTo("400");
    }

    @Test
    @org.springframework.transaction.annotation.Transactional
    void taxReconciliationFlagsAnUnscheduledControlAccountMovement() {
        LocalDate day=clock.today();
        String code=jdbc.sql("SELECT code FROM ledger.accounts WHERE purpose='vat_input'").query(String.class).single();
        BigDecimal before=taxReconciliation.rows(day.withDayOfMonth(1),day).stream().filter(r->code.equals(r.get("account"))).map(r->(BigDecimal)r.get("difference")).findFirst().orElseThrow();
        as(MANAGER,()->ledger.post(com.pms.finance.ledger.JournalRequest.on(day).source("tax_reconciliation_test",Ids.newId(),"TEST-"+tag())
                .debit(AccountPurpose.VAT_INPUT,new BigDecimal("25")).credit(AccountPurpose.BANK,new BigDecimal("25")).build()));
        Map<String,Object> row=taxReconciliation.rows(day.withDayOfMonth(1),day).stream().filter(r->code.equals(r.get("account"))).findFirst().orElseThrow();
        assertThat(((BigDecimal)row.get("difference")).subtract(before)).isEqualByComparingTo("25");
        assertThat(taxReconciliation.check(java.time.YearMonth.from(day).toString(),day.withDayOfMonth(1),day)).isNotEmpty();
        assertThat(reports.run("tax-reconciliation",day.withDayOfMonth(1),day,day).rows()).isNotEmpty();
    }

    @Test
    void supplierPaymentsMatchOnlyTheCorrectCurrencyAndPreservePaymentDayWithholding() {
        UUID supplier=supplier("SERVICES",false,false);
        as(MANAGER,()->ledgerAdmin.saveRate("USD",clock.today(),new BigDecimal("13"),"payment test"));
        UUID bill=as(OFFICER,()->payables.createBill(bill(supplier,"INV-"+tag(),"USD",new BigDecimal("12"),expense("1000"))));
        approve(as(OFFICER,()->payables.submitBill(bill)).id(),MANAGER);
        UUID run=as(OFFICER,()->payables.createRun(new PayablesService.RunInput(null,null,List.of(bill))));
        UUID request=as(OFFICER,()->payables.submitRun(run)).id();approve(request,MANAGER);approve(request,EXECUTIVE);
        UUID payment=jdbc.sql("SELECT id FROM payables.payment_run_items WHERE run_id=:r").param("r",run).query(UUID.class).single();
        String ref="WIRE-"+tag();
        as(OFFICER,()->{payables.confirmPayout(payment,ref,clock.now());return null;});
        Map<String,Object> withheld=reports.run("wht-withheld",clock.today(),clock.today(),clock.today()).rows().stream()
                .filter(r->payables.bill(bill).get("bill_no").equals(r.get("bill_no"))).findFirst().orElseThrow();
        assertThat((BigDecimal)withheld.get("wht")).isEqualByComparingTo("2600");
        UUID ghs=jdbc.sql("SELECT id FROM banking.bank_accounts WHERE currency='GHS' AND kind='BANK' LIMIT 1").query(UUID.class).single();
        UUID usd=jdbc.sql("SELECT id FROM banking.bank_accounts WHERE currency='USD' AND kind='BANK' LIMIT 1").query(UUID.class).single();
        String csv="date,description,reference,debit\n"+clock.today()+",Supplier payment,"+ref+",800.00\n";
        Map<String,Object> wrong=as(OFFICER,()->banking.importStatement(ghs,"wrong-"+tag()+".csv",csv.getBytes(StandardCharsets.UTF_8),Map.of()));
        UUID wrongLine=jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id=:i").param("i",wrong.get("importId")).query(UUID.class).single();
        var paymentRef=new com.pms.finance.banking.internal.SupplierPaymentMatching.PaymentRef("PAYMENT",payment);
        assertThatThrownBy(()->as(OFFICER,()->bankMatches.confirm(wrongLine,List.of(paymentRef)))).isInstanceOf(BusinessRuleException.class);
        String rightCsv=csv.replace("Supplier payment","Foreign supplier payment");
        Map<String,Object> right=as(OFFICER,()->banking.importStatement(usd,"right-"+tag()+".csv",rightCsv.getBytes(StandardCharsets.UTF_8),Map.of()));
        UUID rightLine=jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id=:i").param("i",right.get("importId")).query(UUID.class).single();
        assertThat(bankMatches.candidates(rightLine)).anySatisfy(c->assertThat(c.id()).isEqualTo(payment));
        as(OFFICER,()->bankMatches.confirm(rightLine,List.of(paymentRef)));
        assertThat(jdbc.sql("SELECT matched FROM banking.payment_matches WHERE line_id=:l").param("l",rightLine).query(Boolean.class).single()).isTrue();
    }

    @Test
    void aPaymentMadeAfterItsStatementCameInIsSuggestedOnThatLineAndShownAsNotYetOnTheBankUntilMatched() {
        UUID supplier=supplier("SERVICES",true,false);
        UUID bill=as(OFFICER,()->payables.createBill(bill(supplier,"INV-"+tag(),"GHS",null,expense("1000"))));
        approve(as(OFFICER,()->payables.submitBill(bill)).id(),MANAGER);
        UUID run=as(OFFICER,()->payables.createRun(new PayablesService.RunInput(null,null,List.of(bill))));
        UUID request=as(OFFICER,()->payables.submitRun(run)).id();approve(request,MANAGER);approve(request,EXECUTIVE);
        UUID payment=jdbc.sql("SELECT id FROM payables.payment_run_items WHERE run_id=:r").param("r",run).query(UUID.class).single();
        BigDecimal net=jdbc.sql("SELECT net_amount FROM payables.payment_run_items WHERE id=:i").param("i",payment).query(BigDecimal.class).single();
        UUID ghs=jdbc.sql("SELECT id FROM banking.bank_accounts WHERE currency='GHS' AND kind='BANK' LIMIT 1").query(UUID.class).single();
        String ref="FT"+tag();
        // The bank statement comes in first: nothing has been paid yet, so its line stays unmatched.
        String csv="date,description,reference,debit\n"+clock.today()+",TRF TO SUPPLIER,"+ref+","+net.toPlainString()+"\n";
        Map<String,Object> imp=as(OFFICER,()->banking.importStatement(ghs,"late-"+tag()+".csv",csv.getBytes(StandardCharsets.UTF_8),Map.of()));
        UUID line=jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id=:i").param("i",imp.get("importId")).query(UUID.class).single();
        assertThat(jdbc.sql("SELECT status FROM banking.statement_lines WHERE id=:id").param("id",line).query(String.class).single()).isEqualTo("UNMATCHED");
        // Marked paid with that bank reference: the line is suggested at once, and the payment shows as waiting on it.
        as(OFFICER,()->{payables.confirmPayout(payment,ref,clock.now());return null;});
        Map<String,Object> suggested=jdbc.sql("SELECT status, confidence FROM banking.statement_lines WHERE id=:id").param("id",line).query().singleRow();
        assertThat(suggested.get("status")).isEqualTo("SUGGESTED");
        assertThat(((Number)suggested.get("confidence")).intValue()).isEqualTo(98);
        assertThat(bankMatches.unpresented(ghs)).filteredOn(r->payment.equals(r.get("id"))).singleElement()
                .satisfies(r->assertThat(r.get("suggestedOn")).isNotNull());
        as(OFFICER,()->banking.confirm(line,null,null));
        assertThat(bankMatches.unpresented(ghs)).noneMatch(r->payment.equals(r.get("id")));
        assertThat(payables.bill(bill).get("status")).isEqualTo("PAID");
    }

    @Test
    void aSuppliersNameInTheNarrationFindsItsPaymentOfTheExactAmount() {
        assertThat(com.pms.finance.banking.internal.SupplierPaymentMatching.named("TRF TO ACCRA POWER COMPRESSOR 22/12", "Accra Power & Compressor Services Ltd")).isTrue();
        assertThat(com.pms.finance.banking.internal.SupplierPaymentMatching.named("TRF TO ACCRA READY MIX", "Accra Power & Compressor Services Ltd")).isFalse();
    }

    @Test
    void scheduledInputTaxesAgreeWithTheLedgerInTheirOwnPeriod() {
        LocalDate date=clock.today().plusYears(8).withDayOfMonth(15);
        UUID supplier=supplier("GOODS",true,true);
        UUID bill=as(OFFICER,()->payables.createBill(new PayablesService.BillInput(supplier,"INV-"+tag(),date,null,"GHS",null,null,null,
                List.of(new PayablesService.BillLine("Taxable purchase","6300",null,null,BigDecimal.ONE,new BigDecimal("1000"),"STD")))));
        approve(as(OFFICER,()->payables.submitBill(bill)).id(),MANAGER);
        assertThat(taxReconciliation.rows(date,date).stream().filter(r->String.valueOf(r.get("basis")).startsWith("Return input")).toList())
                .isNotEmpty().allSatisfy(r->assertThat((BigDecimal)r.get("difference")).isEqualByComparingTo("0"));
    }

    private Map<String,Object> paidAdvance(UUID supplier,String amount) {
        Map<String,Object> a=as(OFFICER,()->credits.createAdvance(new SupplierCredits.AdvanceInput(supplier,"GHS",new BigDecimal(amount),null,"Deposit for order")));
        approve((UUID)a.get("approval_request_id"),MANAGER);
        return as(OFFICER,()->credits.markAdvancePaid((UUID)a.get("id"),"TRF-"+tag()));
    }

    @Test
    void aDraftRunCanReleaseItsBillsAndExplicitSelectionsNeverSilentlyShrink() {
        UUID supplier = supplier("GOODS", true, false);
        UUID first = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, expense("1000"))));
        UUID second = as(OFFICER, () -> payables.createBill(bill(supplier, "INV-" + tag(), "GHS", null, expense("2000"))));
        approve(as(OFFICER, () -> payables.submitBill(first)).id(), MANAGER);
        approve(as(OFFICER, () -> payables.submitBill(second)).id(), MANAGER);
        UUID draft = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(first))));
        assertThat(payables.bill(first).get("in_open_run")).isEqualTo(true);
        assertThat(payables.bills(null, supplier, null)).anySatisfy(b -> {
            assertThat(b.get("id")).isEqualTo(first); assertThat(b.get("in_open_run")).isEqualTo(true);
        });
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(first, second)))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Some selected bills");
        assertThat(payables.bill(second).get("in_open_run")).isEqualTo(false);
        assertThatThrownBy(() -> as(OFFICER, () -> payables.cancelDraftRun(draft, " "))).isInstanceOf(BusinessRuleException.class);
        assertThat(as(OFFICER, () -> payables.cancelDraftRun(draft, "Correct the batch selection")).get("status")).isEqualTo("CANCELLED");
        assertThat(payables.bill(first).get("in_open_run")).isEqualTo(false);
        UUID next = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(first, second))));
        as(OFFICER, () -> payables.submitRun(next));
        assertThatThrownBy(() -> as(OFFICER, () -> payables.cancelDraftRun(next, "Cannot cancel a pending approval")))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only a draft");
    }

    /* ================================================================ helpers */

    @Test
    void aSuppliersOwnWithholdingRateIsSetByTheManagerAndGivesWayToAValidExemption() {
        UUID s = supplier("SERVICES", true, false);
        BigDecimal typeRate = payables.whtRateFor(payables.supplier(s), clock.today());
        assertThatThrownBy(() -> as(OFFICER, () -> payables.saveSupplier(s, ownRate(new BigDecimal("5"), null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Only the finance manager");
        assertThatThrownBy(() -> as(MANAGER, () -> payables.saveSupplier(s, ownRate(new BigDecimal("31"), null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("0% to 30%");

        as(MANAGER, () -> payables.saveSupplier(s, ownRate(new BigDecimal("5"), null)));
        UUID own = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", BigDecimal.ONE, expense("1000.00"))));
        assertThat((BigDecimal) payables.bill(own).get("wht_rate")).isEqualByComparingTo("5");
        assertThat((BigDecimal) payables.bill(own).get("wht_amount")).isEqualByComparingTo("50.00");
        assertThat(PayablesService.supplierChecks(payables.supplier(s), clock.today())).extracting(c -> c.get("code")).contains("OWN_WHT_RATE");

        as(MANAGER, () -> payables.saveSupplier(s, exemption(true, "GRA-EX-" + tag(), clock.today().plusDays(90))));
        UUID exempt = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", BigDecimal.ONE, expense("1000.00"))));
        assertThat((BigDecimal) payables.bill(exempt).get("wht_amount")).as("a valid exemption still means nothing is withheld").isEqualByComparingTo("0");

        as(MANAGER, () -> payables.saveSupplier(s, exemption(false, null, null)));
        as(MANAGER, () -> payables.saveSupplier(s, ownRate(null, true)));
        assertThat(payables.supplier(s).get("wht_rate_override")).isNull();
        UUID back = as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", BigDecimal.ONE, expense("1000.00"))));
        assertThat((BigDecimal) payables.bill(back).get("wht_rate")).as("cleared: the type's rate again").isEqualByComparingTo(typeRate);
    }

    @Test
    void importReliefLinesCarryNoTaxAndKeepTheirLicenceOnTheBillAndTheVatReturn() {
        UUID s = supplier("GOODS", false, false);
        String g = receive(s, "GHS", clock.today(), "CLINKER", "100", "TONNE", "500.00");
        PayablesService.BillLine relieved = new PayablesService.BillLine("Imported clinker", null, g, "CLINKER", new BigDecimal("100"), new BigDecimal("500.00"), "RELIEF");
        assertThatThrownBy(() -> as(OFFICER, () -> payables.createBill(bill(s, "INV-" + tag(), "GHS", BigDecimal.ONE, relieved))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("relief licence");

        String licence = "GRA-RL-" + tag();
        UUID b = as(OFFICER, () -> payables.createBill(new PayablesService.BillInput(s, "INV-" + tag(), null, null, "GHS", BigDecimal.ONE, null, null,
                List.of(relieved), licence)));
        Map<String, Object> bill = payables.bill(b);
        assertThat(bill).containsEntry("relief_licence_no", licence);
        assertThat((BigDecimal) bill.get("tax_total")).isEqualByComparingTo("0");
        approve(as(OFFICER, () -> payables.submitBill(b)).id(), MANAGER);
        assertThat(reports.run("vat-return", clock.today(), clock.today(), clock.today(), null).rows())
                .anySatisfy(r -> assertThat(String.valueOf(r.get("line"))).startsWith("Memo: imports under GRA relief").contains(licence));

        // A bill with no relief line keeps no licence.
        UUID plain = as(OFFICER, () -> payables.createBill(new PayablesService.BillInput(s, "INV-" + tag(), null, null, "GHS", BigDecimal.ONE, null, null,
                List.of(expense("100.00")), "GRA-RL-UNUSED")));
        assertThat(payables.bill(plain).get("relief_licence_no")).isNull();
    }

    private void assertTieOutUnchanged(List<PayablesApi.SubLedgerTie> before) {
        List<PayablesApi.SubLedgerTie> after = accruals.tieOut(clock.today());
        for (int i = 0; i < before.size(); i++) {
            assertThat(after.get(i).difference()).as(after.get(i).area()).isEqualByComparingTo(before.get(i).difference());
        }
    }

    /** A row written by a background listener, waited for up to 15 seconds. */
    private Map<String, Object> awaitRow(String sql, UUID id) {
        long until = System.currentTimeMillis() + 15_000;
        while (true) {
            List<Map<String, Object>> rows = jdbc.sql(sql).param("i", id).query().listOfRows();
            if (!rows.isEmpty()) {
                return rows.getFirst();
            }
            if (System.currentTimeMillis() > until) {
                throw new AssertionError("no row within 15 s: " + sql);
            }
            try {
                Thread.sleep(100);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    private void approve(UUID requestId, CurrentUser by) {
        as(by, () -> approvals.decide(requestId, true, "ok"));
    }

    private UUID supplier(String whtType, boolean resident, boolean vat) {
        return as(MANAGER, () -> (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Supplier " + tag(), null, "RAW_MATERIAL",
                resident ? "GHS" : "USD", 30, whtType, vat, null, null, null, null, null, null, "6300", resident, null)).get("id"));
    }

    private String receive(UUID supplier, String currency, LocalDate on, String sku, String qty, String uom, String cost) {
        String grn = "GRN-T-" + tag();
        String code = jdbc.sql("SELECT code FROM payables.suppliers WHERE id = :id").param("id", supplier).query(String.class).single();
        as(STORES, () -> payables.receiveGoods(new PayablesApi.GoodsReceived(grn, "PO-" + grn, code, on, currency, "RAW",
                List.of(new PayablesApi.GoodsReceived.ReceivedLine(sku, sku, new BigDecimal(qty), uom, new BigDecimal(cost))))));
        return grn;
    }

    private static PayablesService.BillInput bill(UUID supplier, String invoice, String currency, BigDecimal rate, PayablesService.BillLine... lines) {
        return new PayablesService.BillInput(supplier, invoice, null, null, currency, rate, null, null, List.of(lines));
    }

    private static PayablesService.BillLine line(String grn, String sku, String qty, String price) {
        return new PayablesService.BillLine(sku == null ? "Goods" : sku, null, grn, sku, new BigDecimal(qty), new BigDecimal(price), "EXEMPT");
    }

    private static PayablesService.BillLine expense(String amount) {
        return new PayablesService.BillLine("Services", "6300", null, null, BigDecimal.ONE, new BigDecimal(amount), "EXEMPT");
    }

    private static PayablesService.SupplierInput profile(String whtType, String email) {
        return new PayablesService.SupplierInput(null, null, null, null, null, whtType, null, email, null, null, null, null, null, null, null, null);
    }

    private static PayablesService.SupplierInput exemption(boolean exempt, String cert, LocalDate expires) {
        return new PayablesService.SupplierInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                exempt, cert, expires);
    }

    private static PayablesService.SupplierInput ownRate(BigDecimal rate, Boolean typeRate) {
        return new PayablesService.SupplierInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, null,
                null, null, null, rate, typeRate);
    }

    private static String tag() {
        return Ids.newToken().substring(0, 8).toUpperCase();
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }
}
