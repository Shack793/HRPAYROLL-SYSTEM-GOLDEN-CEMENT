package com.pms.finance.payables.internal;

import com.pms.finance.documents.DocumentsApi;
import com.pms.finance.payables.PayablesApi.PayoutRequested;
import com.pms.finance.payables.PayablesApi.SupplierPaymentMade;
import com.pms.finance.payables.VouchersApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.SeedFlag;
import com.pms.finance.platform.error.NotFoundException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Payment vouchers, one per supplier in a payment run and one per supplier advance, numbered once when the payment is
 * prepared (GCGL-PV-2027-000001). The voucher goes through the payment: draft, pending approval, approved (the
 * authority to pay; or rejected or cancelled), partially paid, paid and reconciled against the bank statement. Its
 * status is read from {@code payables.payment_voucher_status}, so it always agrees with the run, the payments and the
 * bank matches. Each time the status changes the PDF is printed again, same number and check code, so the latest copy
 * carries the bank references, who confirmed the payment and the statement lines that match it. It posts nothing.
 */
@Service
public class PaymentVouchers implements VouchersApi, DocumentsApi.StatusSource {

    static final String TYPE = "PAYMENT_VOUCHER";
    private static final Logger log = LoggerFactory.getLogger(PaymentVouchers.class);
    private static final String COLUMNS = """
            v.id, v.voucher_no, v.run_id, v.supplier_id, v.advance_id, v.stage, v.document_id, v.printed_at, s.status
            FROM payables.payment_vouchers v JOIN payables.payment_voucher_status s ON s.voucher_id = v.id
            """;

    private final JdbcClient jdbc;
    private final DocumentsApi documents;
    private final NumberSeries numbers;
    private final FinanceClock clock;

    PaymentVouchers(JdbcClient jdbc, DocumentsApi documents, NumberSeries numbers, FinanceClock clock) {
        this.jdbc = jdbc;
        this.documents = documents;
        this.numbers = numbers;
        this.clock = clock;
    }

    /* ------------------------------------------------------------------ numbered when prepared */

    /** A payment run was prepared: each supplier in it gets its voucher number now, as a draft. */
    @Transactional
    public void open(UUID runId) {
        for (UUID s : jdbc.sql("SELECT DISTINCT supplier_id FROM payables.payment_run_items WHERE run_id = :r ORDER BY supplier_id")
                .param("r", runId).query(UUID.class).list()) {
            ensureRun(runId, s);
        }
    }

    /** An advance was requested: its voucher is numbered now, pending approval. */
    @Transactional
    public void openAdvance(UUID advanceId) {
        ensureAdvance(advanceId);
    }

    /**
     * Payment runs and advances made before vouchers were numbered at preparation get theirs once, oldest first, when
     * the system starts, so the register lists every payment. Those that have one are left alone.
     */
    @org.springframework.context.event.EventListener(org.springframework.boot.context.event.ApplicationReadyEvent.class)
    @Transactional
    public void openMissing() {
        List<UUID> runs = jdbc.sql("""
                SELECT r.id FROM payables.payment_runs r
                WHERE EXISTS (SELECT 1 FROM payables.payment_run_items i WHERE i.run_id = r.id
                              AND NOT EXISTS (SELECT 1 FROM payables.payment_vouchers v WHERE v.run_id = r.id AND v.supplier_id = i.supplier_id))
                ORDER BY r.created_at
                """).query(UUID.class).list();
        List<UUID> advances = jdbc.sql("""
                SELECT a.id FROM payables.advances a
                WHERE NOT EXISTS (SELECT 1 FROM payables.payment_vouchers v WHERE v.advance_id = a.id) ORDER BY a.created_at
                """).query(UUID.class).list();
        runs.forEach(this::open);
        advances.forEach(this::ensureAdvance);
        if (!runs.isEmpty() || !advances.isEmpty()) {
            log.info("Payment vouchers numbered for {} earlier payment run(s) and {} advance(s)", runs.size(), advances.size());
        }
    }

    /** Numbered once: a voucher that already exists keeps its number, and no number is drawn for it again. */
    private void ensureRun(UUID runId, UUID supplierId) {
        boolean exists = jdbc.sql("SELECT count(*) FROM payables.payment_vouchers WHERE run_id = :r AND supplier_id = :s")
                .param("r", runId).param("s", supplierId).query(Long.class).single() > 0;
        if (!exists) {
            jdbc.sql("""
                    INSERT INTO payables.payment_vouchers (id, voucher_no, run_id, supplier_id, verify_token) VALUES (:id, :no, :r, :s, :t)
                    ON CONFLICT DO NOTHING
                    """).param("id", Ids.newId()).param("no", NumberSeries.COMPANY_PREFIX + numbers.next("PV", clock.today().getYear()))
                    .param("r", runId).param("s", supplierId).param("t", Ids.newToken()).update();
        }
    }

    private void ensureAdvance(UUID advanceId) {
        UUID supplier = jdbc.sql("SELECT supplier_id FROM payables.advances WHERE id = :a").param("a", advanceId).query(UUID.class)
                .optional().orElseThrow(() -> NotFoundException.of("Advance", advanceId));
        boolean exists = jdbc.sql("SELECT count(*) FROM payables.payment_vouchers WHERE advance_id = :a").param("a", advanceId)
                .query(Long.class).single() > 0;
        if (!exists) {
            jdbc.sql("""
                    INSERT INTO payables.payment_vouchers (id, voucher_no, advance_id, supplier_id, verify_token) VALUES (:id, :no, :a, :s, :t)
                    ON CONFLICT DO NOTHING
                    """).param("id", Ids.newId()).param("no", NumberSeries.COMPANY_PREFIX + numbers.next("PV", clock.today().getYear()))
                    .param("a", advanceId).param("s", supplier).param("t", Ids.newToken()).update();
        }
    }

    /* ------------------------------------------------------------------ printed again as it moves */

    /** The run was approved: each supplier's voucher is printed as the authority to pay. */
    @ApplicationModuleListener
    void on(PayoutRequested e) {
        if (SeedFlag.active()) {
            return;
        }
        try {
            runItem(e.runItemId()).ifPresent(i -> forRun(i.runId(), i.supplierId()));
        } catch (RuntimeException ex) {
            log.warn("Payment voucher for run item {} not printed: {}", e.runItemId(), ex.getMessage());
        }
    }

    /** Money went out: the voucher is printed again with the bank reference and who confirmed it. */
    @ApplicationModuleListener
    void on(SupplierPaymentMade e) {
        if (SeedFlag.active()) {
            return;
        }
        try {
            if ("ADVANCE".equals(e.kind())) {
                forAdvance(e.id());
            } else {
                runItem(e.id()).ifPresent(i -> forRun(i.runId(), i.supplierId()));
            }
        } catch (RuntimeException ex) {
            log.warn("Payment voucher for {} {} not printed: {}", e.kind(), e.id(), ex.getMessage());
        }
    }

    private record Item(UUID runId, UUID supplierId) {
    }

    private Optional<Item> runItem(UUID itemId) {
        return jdbc.sql("SELECT run_id, supplier_id FROM payables.payment_run_items WHERE id = :i").param("i", itemId)
                .query((rs, n) -> new Item(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).optional();
    }

    /* ------------------------------------------------------------------ reading */

    @Override
    @Transactional
    public Voucher forRun(UUID runId, UUID supplierId) {
        if (jdbc.sql("SELECT count(*) FROM payables.payment_runs WHERE id = :r").param("r", runId).query(Long.class).single() == 0) {
            throw NotFoundException.of("Payment run", runId);
        }
        long items = jdbc.sql("SELECT count(*) FROM payables.payment_run_items WHERE run_id = :r AND supplier_id = :s")
                .param("r", runId).param("s", supplierId).query(Long.class).single();
        if (items == 0) {
            throw NotFoundException.of("Supplier in payment run", supplierId);
        }
        ensureRun(runId, supplierId);
        Map<String, Object> v = jdbc.sql("SELECT * FROM payables.payment_vouchers WHERE run_id = :r AND supplier_id = :s FOR UPDATE")
                .param("r", runId).param("s", supplierId).query().singleRow();
        return print(v, runModel(v, state((UUID) v.get("id")), runId, supplierId));
    }

    @Override
    @Transactional
    public Voucher forAdvance(UUID advanceId) {
        ensureAdvance(advanceId);
        Map<String, Object> v = jdbc.sql("SELECT * FROM payables.payment_vouchers WHERE advance_id = :a FOR UPDATE")
                .param("a", advanceId).query().singleRow();
        return print(v, advanceModel(v, state((UUID) v.get("id")), advanceId));
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<Voucher> find(UUID runId, UUID supplierId, UUID advanceId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                WHERE (CAST(:a AS uuid) IS NOT NULL AND v.advance_id = :a) OR (CAST(:a AS uuid) IS NULL AND v.run_id = :r AND v.supplier_id = :s)
                """).param("a", advanceId).param("r", runId).param("s", supplierId).query(Voucher.class).optional();
    }

    @Override
    public byte[] pdf(Voucher v) {
        return documents.content(v.documentId());
    }

    /** Where the voucher stands: its status, totals, payments made and bank matches. */
    private Map<String, Object> state(UUID voucherId) {
        return jdbc.sql("SELECT * FROM payables.payment_voucher_status WHERE voucher_id = :id").param("id", voucherId)
                .query().singleRow();
    }

    /* ------------------------------------------------------------------ printing */

    private record Model(Map<String, Object> model, String stage, LocalDate date, String party, BigDecimal net, String currency) {
    }

    private Voucher print(Map<String, Object> v, Model m) {
        UUID id = (UUID) v.get("id");
        String voucherNo = (String) v.get("voucher_no");
        boolean printed = v.get("document_id") != null;
        if (!printed || !m.stage().equals(v.get("stage"))) {
            m.model().put("title", "Payment voucher");
            DocumentsApi.StoredDocument doc = documents.render(new DocumentsApi.RenderRequest(TYPE, id, voucherNo, "payment-voucher", m.model(),
                    (String) v.get("verify_token"), null,
                    new DocumentsApi.Verification(TYPE, voucherNo, m.date(), m.party(), m.net(), m.currency()), printed));
            jdbc.sql("UPDATE payables.payment_vouchers SET document_id = :d, stage = :st, printed_at = now() WHERE id = :id")
                    .param("d", doc.id()).param("st", m.stage()).param("id", id).update();
        }
        return jdbc.sql("SELECT " + COLUMNS + " WHERE v.id = :id").param("id", id).query(Voucher.class).single();
    }

    /** What a voucher at this stage may be used for, printed across it when it isn't an authority to pay. */
    private static String watermark(String status) {
        return switch (status) {
            case "DRAFT" -> "Draft · not an authority to pay";
            case "PENDING_APPROVAL" -> "Awaiting approval · not an authority to pay";
            case "REJECTED" -> "Rejected · do not pay";
            case "CANCELLED" -> "Cancelled · do not pay";
            default -> null;
        };
    }

    private Model runModel(Map<String, Object> v, Map<String, Object> st, UUID runId, UUID supplierId) {
        String status = (String) st.get("status");
        Map<String, Object> run = jdbc.sql("SELECT * FROM payables.payment_runs WHERE id = :r").param("r", runId).query().singleRow();
        Map<String, Object> supplier = supplier(supplierId);
        List<Map<String, Object>> items = jdbc.sql("""
                SELECT i.id, i.amount, i.wht_amount, i.net_amount, i.currency, i.status, i.payout_ref, i.paid_at, i.paid_name,
                       b.id AS bill_id, b.bill_no, b.supplier_invoice_no, b.po_ref, b.wht_rate, b.advance_applied, b.approved_name, b.approved_at,
                       b.total - b.paid_total - b.credited_total AS balance_now,
                       (SELECT string_agg(DISTINCT l.grn_no, ', ') FROM payables.bill_lines l WHERE l.bill_id = b.id AND l.grn_no IS NOT NULL) AS grns,
                       (SELECT string_agg(l.description, '; ' ORDER BY l.line_no) FROM payables.bill_lines l WHERE l.bill_id = b.id) AS description,
                       (SELECT count(*) FROM payables.bill_files f WHERE f.bill_id = b.id) AS files,
                       sl.line_date AS bank_date, sl.reference AS bank_reference, sl.decided_name AS reconciled_name, sl.decided_at AS reconciled_at
                FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                LEFT JOIN LATERAL (SELECT l.line_date, l.reference, l.decided_name, l.decided_at FROM banking.payment_matches m
                                   JOIN banking.statement_lines l ON l.id = m.line_id
                                   WHERE m.kind = 'PAYMENT' AND m.payment_id = i.id AND m.matched LIMIT 1) sl ON true
                WHERE i.run_id = :r AND i.supplier_id = :s ORDER BY b.bill_no
                """).param("r", runId).param("s", supplierId).query().listOfRows();
        String currency = (String) items.getFirst().get("currency");
        List<Map<String, Object>> lines = new ArrayList<>();
        List<Map<String, Object>> payments = new ArrayList<>();
        BigDecimal gross = Amounts.ZERO;
        BigDecimal wht = Amounts.ZERO;
        BigDecimal net = Amounts.ZERO;
        BigDecimal owedBefore = Amounts.ZERO;
        BigDecimal owedAfter = Amounts.ZERO;
        BigDecimal unpaid = Amounts.ZERO;
        Set<String> rates = new LinkedHashSet<>();
        Set<String> refs = new LinkedHashSet<>();
        Set<String> payers = new LinkedHashSet<>();
        OffsetDateTime paidAt = null;
        OffsetDateTime reconciledAt = null;
        Set<String> reconcilers = new LinkedHashSet<>();
        Set<String> attached = new LinkedHashSet<>();
        for (Map<String, Object> i : items) {
            BigDecimal amount = (BigDecimal) i.get("amount");
            BigDecimal balanceNow = (BigDecimal) i.get("balance_now");
            boolean isPaid = "PAID".equals(i.get("status"));
            BigDecimal before = isPaid ? balanceNow.add(amount) : balanceNow;
            BigDecimal after = isPaid ? balanceNow : balanceNow.subtract(amount).max(Amounts.ZERO);
            Map<String, Object> l = new LinkedHashMap<>();
            l.put("ref", i.get("bill_no"));
            l.put("their", i.get("supplier_invoice_no"));
            l.put("po", join(i.get("po_ref"), i.get("grns")));
            l.put("description", i.get("description") == null ? "" : i.get("description"));
            l.put("gross", amount);
            l.put("wht", i.get("wht_amount"));
            l.put("net", i.get("net_amount"));
            lines.add(l);
            gross = gross.add(amount);
            wht = wht.add((BigDecimal) i.get("wht_amount"));
            net = net.add((BigDecimal) i.get("net_amount"));
            owedBefore = owedBefore.add(before);
            owedAfter = owedAfter.add(after);
            if (!isPaid) {
                unpaid = unpaid.add(amount);
            }
            if (((BigDecimal) i.get("wht_amount")).signum() > 0 && i.get("wht_rate") instanceof BigDecimal r) {
                rates.add(r.stripTrailingZeros().toPlainString() + "%");
            }
            if (isPaid) {
                if (i.get("payout_ref") != null) {
                    refs.add((String) i.get("payout_ref"));
                }
                if (i.get("paid_name") != null) {
                    payers.add((String) i.get("paid_name"));
                }
                OffsetDateTime at = ts(i.get("paid_at"));
                if (at != null && (paidAt == null || at.isAfter(paidAt))) {
                    paidAt = at;
                }
                OffsetDateTime rec = ts(i.get("reconciled_at"));
                if (rec != null && (reconciledAt == null || rec.isAfter(reconciledAt))) {
                    reconciledAt = rec;
                }
                if (i.get("reconciled_name") != null) {
                    reconcilers.add((String) i.get("reconciled_name"));
                }
                payments.add(payment(i.get("bill_no"), at, i.get("payout_ref"), i.get("net_amount"), i.get("paid_name"),
                        day(i.get("bank_date")), i.get("bank_reference")));
            }
            if (((Number) i.get("files")).longValue() > 0) {
                attached.add("Supplier invoice " + (i.get("supplier_invoice_no") != null ? i.get("supplier_invoice_no") : i.get("bill_no")));
            }
            if (i.get("po_ref") != null) {
                attached.add("Purchase order " + i.get("po_ref"));
            }
            if (i.get("grns") != null) {
                attached.add("Goods received " + i.get("grns"));
            }
        }
        if (wht.signum() > 0) {
            attached.add("Withholding tax credit certificate");
        }
        Map<String, Object> model = base(supplier, currency);
        Map<String, Object> vm = voucher(v, status);
        vm.put("date", day(run.get("run_date")) != null ? day(run.get("run_date")) : clock.today());
        vm.put("preparedOn", ts(v.get("created_at")) == null ? null : ts(v.get("created_at")).atZoneSameInstant(clock.zone()).toLocalDate());
        vm.put("advance", false);
        vm.put("source", run.get("run_no"));
        vm.put("sourceLabel", "Payment run");
        vm.put("method", method(supplier));
        vm.put("reference", refs.isEmpty() ? null : String.join(", ", refs));
        vm.put("paidOn", paidAt == null ? null : paidAt.atZoneSameInstant(clock.zone()).toLocalDate());
        vm.put("paidFrom", paidFrom(currency));
        vm.put("currency", currency);
        vm.put("gross", gross);
        vm.put("wht", wht);
        vm.put("whtRates", rates.isEmpty() ? null : String.join(", ", rates));
        vm.put("advanceApplied", Amounts.ZERO);
        vm.put("net", net);
        vm.put("paidNet", st.get("paid_net"));
        vm.put("words", words(net, currency));
        vm.put("owedBefore", owedBefore);
        vm.put("owedAfter", owedAfter);
        vm.put("supplierAfter", supplierOpen(supplierId, currency).subtract(unpaid).max(Amounts.ZERO));
        model.put("v", vm);
        model.put("lines", lines);
        model.put("payments", payments);
        model.put("accounts", jdbc.sql("""
                SELECT l.account_code AS code, coalesce(a.name, '') AS name, sum(l.net_amount) AS amount
                FROM payables.bill_lines l LEFT JOIN ledger.accounts a ON a.code = l.account_code
                WHERE l.bill_id IN (SELECT bill_id FROM payables.payment_run_items WHERE run_id = :r AND supplier_id = :s) AND l.account_code IS NOT NULL
                GROUP BY l.account_code, a.name ORDER BY l.account_code
                """).param("r", runId).param("s", supplierId).query().listOfRows());
        List<Map<String, Object>> approvals = new ArrayList<>();
        approvals.add(approval("Prepared by", run.get("created_name"), run.get("created_at"), "done"));
        for (Map<String, Object> i : items) {
            approvals.add(approval("Bill " + i.get("bill_no") + " checked and posted by", i.get("approved_name"), i.get("approved_at"), "done"));
        }
        approvals.add(approval("Approved to pay by", run.get("approved_name"), run.get("approved_at"),
                "REJECTED".equals(status) ? "Rejected" : "CANCELLED".equals(status) ? "Cancelled" : null));
        approvals.add(approval("Payment confirmed by", payers.isEmpty() ? null : String.join(", ", payers), paidAt, null));
        approvals.add(approval("Reconciled to the bank statement by", reconcilers.isEmpty() ? null : String.join(", ", reconcilers),
                "RECONCILED".equals(status) ? reconciledAt : null, null));
        model.put("approvals", approvals);
        model.put("attached", new ArrayList<>(attached));
        String stage = status + ":" + String.join(",", refs) + ":" + st.get("matched_items") + ":" + bankStage(supplier);
        return new Model(model, stage, (LocalDate) vm.get("date"), (String) supplier.get("name"), net, currency);
    }

    private Model advanceModel(Map<String, Object> v, Map<String, Object> st, UUID advanceId) {
        String status = (String) st.get("status");
        Map<String, Object> a = jdbc.sql("""
                SELECT a.*, sl.line_date AS bank_date, sl.reference AS bank_reference, sl.decided_name AS reconciled_name, sl.decided_at AS reconciled_at
                FROM payables.advances a
                LEFT JOIN LATERAL (SELECT l.line_date, l.reference, l.decided_name, l.decided_at FROM banking.payment_matches m
                                   JOIN banking.statement_lines l ON l.id = m.line_id
                                   WHERE m.kind = 'ADVANCE' AND m.payment_id = a.id AND m.matched LIMIT 1) sl ON true
                WHERE a.id = :a
                """).param("a", advanceId).query().singleRow();
        Map<String, Object> supplier = supplier((UUID) a.get("supplier_id"));
        String currency = (String) a.get("currency");
        BigDecimal amount = (BigDecimal) a.get("amount");
        boolean paid = a.get("paid_at") != null;
        Map<String, Object> model = base(supplier, currency);
        Map<String, Object> vm = voucher(v, status);
        OffsetDateTime approvedAt = ts(a.get("approved_at"));
        vm.put("date", approvedAt != null ? approvedAt.atZoneSameInstant(clock.zone()).toLocalDate() : clock.today());
        vm.put("preparedOn", ts(a.get("created_at")) == null ? null : ts(a.get("created_at")).atZoneSameInstant(clock.zone()).toLocalDate());
        vm.put("advance", true);
        vm.put("source", a.get("advance_no"));
        vm.put("sourceLabel", "Advance");
        vm.put("method", method(supplier));
        vm.put("reference", a.get("paid_ref"));
        vm.put("paidOn", paid ? ts(a.get("paid_at")).atZoneSameInstant(clock.zone()).toLocalDate() : null);
        vm.put("paidFrom", paidFrom(currency));
        vm.put("currency", currency);
        vm.put("gross", amount);
        vm.put("wht", Amounts.ZERO);
        vm.put("whtRates", null);
        vm.put("advanceApplied", Amounts.ZERO);
        vm.put("net", amount);
        vm.put("paidNet", paid ? amount : Amounts.ZERO);
        vm.put("words", words(amount, currency));
        vm.put("owedBefore", null);
        vm.put("owedAfter", null);
        vm.put("supplierAfter", null);
        model.put("v", vm);
        Map<String, Object> l = new LinkedHashMap<>();
        l.put("ref", a.get("advance_no"));
        l.put("their", null);
        l.put("po", a.get("po_ref"));
        l.put("description", a.get("purpose") == null ? "Advance payment" : "Advance: " + a.get("purpose"));
        l.put("gross", amount);
        l.put("wht", Amounts.ZERO);
        l.put("net", amount);
        model.put("lines", List.of(l));
        model.put("payments", paid ? List.of(payment(a.get("advance_no"), ts(a.get("paid_at")), a.get("paid_ref"), amount, a.get("paid_name"),
                day(a.get("bank_date")), a.get("bank_reference"))) : List.of());
        model.put("accounts", List.of());
        model.put("approvals", List.of(approval("Requested by", a.get("created_name"), a.get("created_at"), "done"),
                approval("Approved to pay by", a.get("approved_name"), a.get("approved_at"), "REJECTED".equals(status) ? "Rejected" : null),
                approval("Payment confirmed by", a.get("paid_name"), a.get("paid_at"), null),
                approval("Reconciled to the bank statement by", a.get("reconciled_name"), "RECONCILED".equals(status) ? a.get("reconciled_at") : null, null)));
        model.put("attached", a.get("po_ref") != null ? List.of("Purchase order " + a.get("po_ref")) : List.of());
        String stage = status + ":" + a.get("paid_ref") + ":" + st.get("matched_items") + ":" + bankStage(supplier);
        return new Model(model, stage, (LocalDate) vm.get("date"), (String) supplier.get("name"), amount, currency);
    }

    private Map<String, Object> supplier(UUID id) {
        Map<String, Object> s = new LinkedHashMap<>(jdbc.sql("""
                SELECT id, code, name, tin, bank_name, bank_account, momo_number, bank_checked_name, bank_checked_at, created_at
                FROM payables.suppliers WHERE id = :s
                """).param("s", id).query().singleRow());
        OffsetDateTime checked = ts(s.get("bank_checked_at"));
        s.put("bank_checked_on", checked == null ? null : checked.atZoneSameInstant(clock.zone()).toLocalDate());
        s.put("bank_change_waiting", jdbc.sql("SELECT count(*) FROM payables.supplier_bank_changes WHERE supplier_id = :s AND status = 'PENDING'")
                .param("s", id).query(Long.class).single() > 0);
        return s;
    }

    /** What changes the bank details line on the voucher: a check, or a change waiting. */
    private static String bankStage(Map<String, Object> supplier) {
        return supplier.get("bank_checked_at") + "/" + supplier.get("bank_change_waiting");
    }

    /** What the supplier is owed on its open bills in this currency, before anything in this voucher is paid out. */
    private BigDecimal supplierOpen(UUID supplierId, String currency) {
        return jdbc.sql("""
                SELECT coalesce(sum(total - paid_total - credited_total), 0) FROM payables.bills
                WHERE supplier_id = :s AND currency = :c AND status IN ('POSTED', 'PART_PAID')
                """).param("s", supplierId).param("c", currency).query(BigDecimal.class).single();
    }

    private static Map<String, Object> base(Map<String, Object> supplier, String currency) {
        Map<String, Object> model = new LinkedHashMap<>();
        model.put("supplier", supplier);
        model.put("currency", currency);
        return model;
    }

    private static Map<String, Object> voucher(Map<String, Object> v, String status) {
        Map<String, Object> vm = new LinkedHashMap<>();
        vm.put("voucherNo", v.get("voucher_no"));
        vm.put("status", status);
        vm.put("badge", VouchersApi.label(status));
        String tone = VouchersApi.tone(status);
        vm.put("badgeTone", "info".equals(tone) || "neutral".equals(tone) ? "" : tone);
        vm.put("watermark", watermark(status));
        vm.put("authority", watermark(status) == null);
        return vm;
    }

    private Map<String, Object> payment(Object ref, OffsetDateTime at, Object reference, Object amount, Object by, LocalDate bankDate,
                                        Object bankReference) {
        Map<String, Object> p = new LinkedHashMap<>();
        p.put("ref", ref);
        p.put("at", at == null ? null : at.atZoneSameInstant(clock.zone()).toLocalDateTime());
        p.put("reference", reference);
        p.put("amount", amount);
        p.put("by", by);
        p.put("bankDate", bankDate);
        p.put("bankReference", bankReference);
        return p;
    }

    /** {@code otherwise}: what to show when there is no time: "done" shows nothing, else the word given, else "Waiting". */
    private Map<String, Object> approval(String role, Object name, Object at, String otherwise) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("role", role);
        m.put("name", name);
        OffsetDateTime when = ts(at);
        m.put("at", when == null ? null : when.atZoneSameInstant(clock.zone()).toLocalDateTime());
        m.put("otherwise", otherwise == null ? "Waiting" : "done".equals(otherwise) ? "" : otherwise);
        return m;
    }

    private OffsetDateTime ts(Object o) {
        if (o instanceof java.sql.Timestamp t) {
            return t.toInstant().atZone(clock.zone()).toOffsetDateTime();
        }
        return o instanceof OffsetDateTime d ? d : null;
    }

    private static LocalDate day(Object o) {
        if (o instanceof java.sql.Date d) {
            return d.toLocalDate();
        }
        return o instanceof LocalDate d ? d : null;
    }

    private static String method(Map<String, Object> supplier) {
        if (supplier.get("bank_account") != null) {
            return "Bank transfer";
        }
        return supplier.get("momo_number") != null ? "Mobile money" : "Cheque";
    }

    private String paidFrom(String currency) {
        return jdbc.sql("""
                SELECT concat_ws(' · ', nullif(b.name, ''), nullif(b.bank_name, ''), nullif(b.account_number, '')) FROM banking.bank_accounts b
                WHERE b.active AND b.currency = :c ORDER BY b.kind = 'OPERATING' DESC, b.name LIMIT 1
                """).param("c", currency).query(String.class).optional()
                .or(() -> jdbc.sql("SELECT code || ' ' || name FROM ledger.accounts WHERE purpose = :p")
                        .param("p", "GHS".equals(currency) ? "bank" : "bank_usd").query(String.class).optional())
                .orElse(null);
    }

    private String words(BigDecimal amount, String currency) {
        return "GHS".equals(currency) ? null : Amounts.moneyText(amount) + " " + currency;
    }

    private static String join(Object a, Object b) {
        String s = java.util.stream.Stream.of(a, b).filter(x -> x != null && !String.valueOf(x).isBlank()).map(String::valueOf)
                .collect(Collectors.joining(" · "));
        return s.isEmpty() ? null : s;
    }

    /* ------------------------------------------------------------------ the check page */

    @Override
    public byte[] pack(Voucher v) {
        List<UUID> bills = v.runId() == null ? List.of() : jdbc.sql("""
                SELECT bill_id FROM payables.payment_run_items WHERE run_id = :r AND supplier_id = :s ORDER BY bill_id
                """).param("r", v.runId()).param("s", v.supplierId()).query(UUID.class).list();
        List<byte[]> parts = new ArrayList<>();
        parts.add(pdf(v));
        Set<String> pos = new LinkedHashSet<>();
        for (UUID b : bills) {
            for (Map<String, Object> f : jdbc.sql("SELECT content_type, content FROM payables.bill_files WHERE bill_id = :b ORDER BY uploaded_at")
                    .param("b", b).query().listOfRows()) {
                byte[] page = VoucherPacks.asPdf((String) f.get("content_type"), (byte[]) f.get("content"));
                if (page != null) {
                    parts.add(page);
                }
            }
            for (Map<String, Object> f : jdbc.sql("""
                    SELECT f.content_type, f.data FROM procurement.files f JOIN procurement.invoices i ON i.id = f.subject_id
                    WHERE f.subject_type = 'INVOICE' AND i.bill_id = :b ORDER BY f.uploaded_at
                    """).param("b", b).query().listOfRows()) {
                byte[] page = VoucherPacks.asPdf((String) f.get("content_type"), (byte[]) f.get("data"));
                if (page != null) {
                    parts.add(page);
                }
            }
            jdbc.sql("SELECT po_ref FROM payables.bills WHERE id = :b AND po_ref IS NOT NULL").param("b", b).query(String.class).optional().ifPresent(pos::add);
        }
        if (v.advanceId() != null) {
            jdbc.sql("SELECT po_ref FROM payables.advances WHERE id = :a AND po_ref IS NOT NULL").param("a", v.advanceId()).query(String.class)
                    .optional().ifPresent(pos::add);
        }
        for (String po : pos) {
            jdbc.sql("SELECT id FROM documents.documents WHERE doc_type = 'PURCHASE_ORDER' AND doc_no = :n ORDER BY version DESC LIMIT 1")
                    .param("n", po).query(UUID.class).optional().ifPresent(d -> parts.add(documents.content(d)));
        }
        return VoucherPacks.merge(parts);
    }

    @Override
    public boolean supports(String docType) {
        return TYPE.equals(docType);
    }

    @Override
    public Optional<String> status(String docType, UUID subjectId) {
        return jdbc.sql("SELECT status FROM payables.payment_voucher_status WHERE voucher_id = :id").param("id", subjectId)
                .query(String.class).optional().map(VouchersApi::label);
    }
}
