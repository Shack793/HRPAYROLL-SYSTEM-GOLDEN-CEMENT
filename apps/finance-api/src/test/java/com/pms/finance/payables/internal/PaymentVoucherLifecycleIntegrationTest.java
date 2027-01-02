package com.pms.finance.payables.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.approvals.internal.ApprovalService;
import com.pms.finance.payables.VouchersApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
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
 * The payment voucher as the voucher guide describes it: prepared and numbered with the payment run or advance, not an
 * authority to pay until approved, updated with the payment and who confirmed it, and reconciled once the bank statement
 * shows the money leaving. Supplier bank details change only through maker-checker.
 */
@SpringBootTest
@ActiveProfiles("test")
class PaymentVoucherLifecycleIntegrationTest {

    static final CurrentUser OFFICER = person("t-pv-officer", "Voucher Officer", Roles.FINANCE_OFFICER);
    static final CurrentUser MANAGER = person("t-pv-manager", "Voucher Manager", Roles.FINANCE_MANAGER);
    static final CurrentUser EXECUTIVE = person("t-pv-executive", "Voucher Executive", Roles.EXECUTIVE);
    static final CurrentUser GM = person("t-pv-gm", "Voucher General Manager", Roles.GENERAL_MANAGER);

    @Autowired JdbcClient jdbc;
    @Autowired PayablesService payables;
    @Autowired SupplierCredits credits;
    @Autowired ApprovalService approvals;
    @Autowired VouchersApi vouchers;
    @Autowired FinanceClock clock;
    @Autowired com.pms.finance.banking.internal.BankingService banking;

    @Test
    void aRunsVoucherIsNumberedWhenPreparedAndFollowsTheRunToTheBankStatement() {
        UUID s = supplier("GCB Bank", "1021130004444");
        UUID b = postedBill(s, "2000.00");

        UUID run = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(b))));
        Map<String, Object> v = voucher(run, s);
        assertThat((String) v.get("voucher_no")).as("numbered as soon as the run is prepared").matches("GCGL-PV-\\d{4}-\\d{6}");
        assertThat(v.get("status")).isEqualTo("DRAFT");
        String number = (String) v.get("voucher_no");

        // Printing again, or asking for it through the API, never draws a second number.
        VouchersApi.Voucher first = vouchers.forRun(run, s);
        assertThat(new String(vouchers.pdf(first), 0, 5, StandardCharsets.ISO_8859_1)).isEqualTo("%PDF-");
        assertThat(vouchers.forRun(run, s).voucherNo()).isEqualTo(number);
        assertThat(jdbc.sql("SELECT count(*) FROM payables.payment_vouchers WHERE run_id = :r").param("r", run).query(Long.class).single()).isEqualTo(1L);
        assertThat(first.status()).isEqualTo("DRAFT");

        UUID request = as(OFFICER, () -> payables.submitRun(run)).id();
        assertThat(voucher(run, s).get("status")).isEqualTo("PENDING_APPROVAL");
        as(MANAGER, () -> approvals.decide(request, true, "Checked"));
        assertThat(voucher(run, s).get("status")).as("one of two signatures").isEqualTo("PENDING_APPROVAL");
        as(EXECUTIVE, () -> approvals.decide(request, true, "Second signature"));
        assertThat(voucher(run, s).get("status")).as("approved: the authority to pay").isEqualTo("APPROVED");

        Map<String, Object> item = jdbc.sql("SELECT * FROM payables.payment_run_items WHERE run_id = :r").param("r", run).query().singleRow();
        String reference = "PV-PAY-" + tag();
        as(OFFICER, () -> {
            payables.confirmPayout((UUID) item.get("id"), reference, null);
            return null;
        });
        Map<String, Object> paid = jdbc.sql("SELECT paid_by, paid_name, payout_ref FROM payables.payment_run_items WHERE id = :i")
                .param("i", item.get("id")).query().singleRow();
        assertThat(paid).containsEntry("paid_by", OFFICER.id()).containsEntry("paid_name", "Voucher Officer").containsEntry("payout_ref", reference);
        Map<String, Object> afterPay = voucher(run, s);
        assertThat(afterPay.get("status")).isEqualTo("PAID");
        assertThat(afterPay.get("reference")).isEqualTo(reference);
        assertThat(afterPay.get("voucher_no")).as("the same voucher, updated with the payment").isEqualTo(number);

        // The bank statement shows the money leaving: the voucher is reconciled.
        BigDecimal net = (BigDecimal) item.get("net_amount");
        UUID account = jdbc.sql("SELECT id FROM banking.bank_accounts WHERE ledger_account = (SELECT code FROM ledger.accounts WHERE purpose = 'bank') LIMIT 1")
                .query(UUID.class).single();
        String csv = "date,description,reference,amount\n" + clock.today() + ",Supplier transfer," + reference + ",-" + net.toPlainString() + "\n";
        Map<String, Object> imp = as(OFFICER, () -> banking.importStatement(account, "pv-" + tag() + ".csv", csv.getBytes(StandardCharsets.UTF_8), Map.of()));
        UUID line = jdbc.sql("SELECT id FROM banking.statement_lines WHERE import_id = :i").param("i", imp.get("importId")).query(UUID.class).single();
        as(OFFICER, () -> banking.confirm(line, null, null));
        assertThat(voucher(run, s).get("status")).isEqualTo("RECONCILED");
        assertThat(vouchers.forRun(run, s).status()).isEqualTo("RECONCILED");
    }

    @Test
    void aCancelledRunKeepsItsVoucherNumberAndAnAdvanceHasItsVoucherFromTheRequest() {
        UUID s = supplier(null, null);
        UUID b = postedBill(s, "800.00");
        UUID run = as(OFFICER, () -> payables.createRun(new PayablesService.RunInput(null, null, List.of(b))));
        String number = (String) voucher(run, s).get("voucher_no");
        as(OFFICER, () -> payables.cancelDraftRun(run, "Wrong pay date"));
        Map<String, Object> cancelled = voucher(run, s);
        assertThat(cancelled.get("status")).isEqualTo("CANCELLED");
        assertThat(cancelled.get("voucher_no")).as("no gap in the numbers").isEqualTo(number);

        Map<String, Object> adv = as(OFFICER, () -> credits.createAdvance(new SupplierCredits.AdvanceInput(s, "GHS", new BigDecimal("500.00"),
                "PO-PV-1", "Deposit on cement bags")));
        UUID advId = (UUID) adv.get("id");
        assertThat(advanceVoucher(advId)).containsEntry("status", "PENDING_APPROVAL");
        assertThat((String) advanceVoucher(advId).get("voucher_no")).matches("GCGL-PV-\\d{4}-\\d{6}");
        as(MANAGER, () -> approvals.decide((UUID) adv.get("approval_request_id"), true, "ok"));
        assertThat(advanceVoucher(advId)).containsEntry("status", "APPROVED");
        as(OFFICER, () -> credits.markAdvancePaid(advId, "ADV-" + tag()));
        assertThat(advanceVoucher(advId)).containsEntry("status", "PAID");
    }

    @Test
    void bankDetailsChangeOnlyWhenSomeoneElseApprovesAndPaymentsUseTheOldDetailsUntilThen() {
        UUID s = supplier("Ecobank", "1441000111111");
        // No reason, no change.
        assertThatThrownBy(() -> as(MANAGER, () -> payables.saveSupplier(s, bank("Ecobank", "1441000999999", null))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("Say why");

        as(MANAGER, () -> payables.saveSupplier(s, bank("Ecobank", "1441000999999", "Supplier's signed letter of 2 Jan, confirmed by phone")));
        Map<String, Object> now = jdbc.sql("SELECT bank_account FROM payables.suppliers WHERE id = :s").param("s", s).query().singleRow();
        assertThat(now).as("the old account stays until approved").containsEntry("bank_account", "1441000111111");
        Map<String, Object> change = jdbc.sql("SELECT * FROM payables.supplier_bank_changes WHERE supplier_id = :s").param("s", s).query().singleRow();
        assertThat(change).containsEntry("status", "PENDING").containsEntry("new_bank_account", "1441000999999");
        UUID request = (UUID) change.get("approval_request_id");

        // A second change waits for the first; the person who asked cannot approve it.
        assertThatThrownBy(() -> as(OFFICER, () -> payables.saveSupplier(s, bank("Ecobank", "1441000222222", "Another letter"))))
                .isInstanceOf(BusinessRuleException.class).hasMessageContaining("already waiting");
        assertThatThrownBy(() -> as(MANAGER, () -> approvals.decide(request, true, "Mine")))
                .isInstanceOf(BusinessRuleException.class);
        Map<String, Object> req = jdbc.sql("SELECT before_state, after_state FROM approvals.requests WHERE id = :r").param("r", request).query().singleRow();
        assertThat(String.valueOf(req.get("before_state"))).contains("1441000111111");
        assertThat(String.valueOf(req.get("after_state"))).contains("1441000999999");

        // The general manager approves: the new account is on file, with who checked it.
        as(GM, () -> approvals.decide(request, true, "Called the supplier on the number on file"));
        Map<String, Object> after = jdbc.sql("SELECT bank_account, bank_checked_name, bank_checked_at FROM payables.suppliers WHERE id = :s")
                .param("s", s).query().singleRow();
        assertThat(after).containsEntry("bank_account", "1441000999999").containsEntry("bank_checked_name", "Voucher General Manager");
        assertThat(after.get("bank_checked_at")).isNotNull();
        assertThat(jdbc.sql("SELECT status FROM payables.supplier_bank_changes WHERE id = :c").param("c", change.get("id")).query(String.class).single())
                .isEqualTo("APPROVED");

        // A change of anything else on the supplier needs no reason.
        as(OFFICER, () -> payables.saveSupplier(s, new PayablesService.SupplierInput(null, null, null, null, 45, null, null, null, null, null,
                null, null, null, null, null, null)));
        assertThat(jdbc.sql("SELECT terms_days FROM payables.suppliers WHERE id = :s").param("s", s).query(Integer.class).single()).isEqualTo(45);
    }

    /* ================================================================ helpers */

    private Map<String, Object> voucher(UUID run, UUID supplier) {
        return jdbc.sql("SELECT * FROM payables.payment_voucher_status WHERE run_id = :r AND supplier_id = :s")
                .param("r", run).param("s", supplier).query().singleRow();
    }

    private Map<String, Object> advanceVoucher(UUID advance) {
        return jdbc.sql("SELECT * FROM payables.payment_voucher_status WHERE advance_id = :a").param("a", advance).query().singleRow();
    }

    private UUID supplier(String bankName, String account) {
        return as(MANAGER, () -> (UUID) payables.saveSupplier(null, new PayablesService.SupplierInput("Voucher Supplier " + tag(), null, "RAW_MATERIAL",
                "GHS", 30, "GOODS", false, null, null, null, bankName, account, null, "6300", true, null)).get("id"));
    }

    private static PayablesService.SupplierInput bank(String bankName, String account, String reason) {
        return new PayablesService.SupplierInput(null, null, null, null, null, null, null, null, null, null, bankName, account, null, null, null, null,
                null, null, null, null, null, reason);
    }

    private UUID postedBill(UUID supplier, String amount) {
        UUID b = as(OFFICER, () -> payables.createBill(new PayablesService.BillInput(supplier, "INV-" + tag(), null, null, "GHS", null, null, null,
                List.of(new PayablesService.BillLine("Services", "6300", null, null, BigDecimal.ONE, new BigDecimal(amount), "EXEMPT")))));
        UUID request = as(OFFICER, () -> payables.submitBill(b)).id();
        as(MANAGER, () -> approvals.decide(request, true, "ok"));
        return b;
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
