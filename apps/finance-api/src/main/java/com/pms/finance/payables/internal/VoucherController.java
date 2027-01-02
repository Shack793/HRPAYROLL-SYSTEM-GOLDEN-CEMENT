package com.pms.finance.payables.internal;

import com.pms.finance.payables.VouchersApi;
import com.pms.finance.platform.error.BusinessRuleException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Payment vouchers wherever a payment is handled: the register of every voucher, each supplier's voucher in a run
 * (from the moment the run is prepared), all of a run at once, a filing pack, an advance's voucher, and the vouchers
 * that pay a bill.
 */
@Tag(name = "Payables")
@RestController
@RequestMapping("/api/v1/payables")
@PreAuthorize("hasAuthority('PERM_FINANCE_VIEW')")
class VoucherController {

    private final VouchersApi vouchers;
    private final PaymentVouchers numbering;
    private final JdbcClient jdbc;

    VoucherController(VouchersApi vouchers, PaymentVouchers numbering, JdbcClient jdbc) {
        this.vouchers = vouchers;
        this.numbering = numbering;
        this.jdbc = jdbc;
    }

    private static final String ROW = """
            SELECT st.voucher_id AS id, st.voucher_no, st.status, st.run_id, st.advance_id, st.supplier_id, s.name AS supplier, s.code AS supplier_code,
                   st.source_no, st.pay_on, st.currency, st.gross, st.wht, st.net, st.paid_net, st.items AS bills, st.paid_items, st.bank_items,
                   st.matched_items, st.paid_at, st.reference, st.created_at, v.printed_at
            FROM payables.payment_voucher_status st JOIN payables.payment_vouchers v ON v.id = st.voucher_id
            JOIN payables.suppliers s ON s.id = st.supplier_id
            """;

    @Operation(summary = "Every payment voucher, newest first, with counts by status; status takes one or several, comma-separated")
    @GetMapping("/vouchers")
    Map<String, Object> register(@RequestParam(required = false) String status, @RequestParam(required = false) String q,
                                 @RequestParam(required = false) UUID supplier, @RequestParam(required = false) LocalDate from,
                                 @RequestParam(required = false) LocalDate to, @RequestParam(defaultValue = "0") int page,
                                 @RequestParam(defaultValue = "25") int size) {
        int per = Math.max(1, Math.min(size, 200));
        String where = """
                WHERE (CAST(:q AS text) IS NULL OR st.voucher_no ILIKE :q OR s.name ILIKE :q OR s.code ILIKE :q OR st.source_no ILIKE :q
                       OR coalesce(st.reference, '') ILIKE :q)
                  AND (CAST(:sup AS uuid) IS NULL OR st.supplier_id = :sup)
                  AND (CAST(:f AS date) IS NULL OR (st.created_at AT TIME ZONE 'Africa/Accra')::date >= :f)
                  AND (CAST(:t AS date) IS NULL OR (st.created_at AT TIME ZONE 'Africa/Accra')::date <= :t)
                """;
        String like = q == null || q.isBlank() ? null : "%" + q.trim() + "%";
        List<Map<String, Object>> counts = jdbc.sql("SELECT st.status, count(*) AS n, coalesce(sum(st.net), 0) AS net FROM payables.payment_voucher_status st "
                + "JOIN payables.suppliers s ON s.id = st.supplier_id " + where + " GROUP BY st.status")
                .param("q", like).param("sup", supplier).param("f", from).param("t", to).query().listOfRows();
        List<String> statuses = status == null ? List.of() : java.util.Arrays.stream(status.split(",")).map(String::trim)
                .filter(x -> !x.isEmpty()).map(x -> x.toUpperCase(java.util.Locale.ROOT)).distinct().toList();
        String filtered = where + (statuses.isEmpty() ? "" : " AND st.status IN (:st)");
        long total = jdbc.sql("SELECT count(*) FROM payables.payment_voucher_status st JOIN payables.suppliers s ON s.id = st.supplier_id " + filtered)
                .param("q", like).param("sup", supplier).param("f", from).param("t", to).param("st", statuses.isEmpty() ? List.of("-") : statuses)
                .query(Long.class).single();
        List<Map<String, Object>> rows = jdbc.sql(ROW + filtered + " ORDER BY st.created_at DESC, st.voucher_no DESC LIMIT :lim OFFSET :off")
                .param("q", like).param("sup", supplier).param("f", from).param("t", to).param("st", statuses.isEmpty() ? List.of("-") : statuses)
                .param("lim", per).param("off", Math.max(0, page) * per).query().listOfRows().stream().map(VoucherController::labelled).toList();
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("rows", rows);
        out.put("total", total);
        out.put("page", Math.max(0, page));
        out.put("size", per);
        out.put("counts", counts);
        return out;
    }

    @Operation(summary = "Each supplier in a payment run with its voucher, numbered when the run was prepared")
    @GetMapping("/runs/{id}/vouchers")
    List<Map<String, Object>> forRun(@PathVariable UUID id) {
        numbering.open(id);
        return jdbc.sql(ROW + " WHERE st.run_id = :r ORDER BY s.name").param("r", id).query().listOfRows().stream()
                .map(VoucherController::labelled).toList();
    }

    @Operation(summary = "The voucher that pays an advance, numbered when the advance was requested")
    @GetMapping("/advances/{id}/voucher")
    Map<String, Object> forAdvance(@PathVariable UUID id) {
        numbering.openAdvance(id);
        return jdbc.sql(ROW + " WHERE st.advance_id = :a").param("a", id).query().listOfRows().stream()
                .map(VoucherController::labelled).findFirst().orElseThrow();
    }

    @Operation(summary = "The vouchers that pay a bill: one per payment run it was put in, newest first")
    @GetMapping("/bills/{id}/vouchers")
    List<Map<String, Object>> forBill(@PathVariable UUID id) {
        jdbc.sql("SELECT DISTINCT run_id FROM payables.payment_run_items WHERE bill_id = :b").param("b", id).query(UUID.class).list()
                .forEach(numbering::open);
        return jdbc.sql(ROW + """
                 WHERE st.run_id IN (SELECT run_id FROM payables.payment_run_items WHERE bill_id = :b)
                   AND st.supplier_id = (SELECT supplier_id FROM payables.bills WHERE id = :b)
                 ORDER BY st.created_at DESC
                """).param("b", id).query().listOfRows().stream().map(VoucherController::labelled).toList();
    }

    private static Map<String, Object> labelled(Map<String, Object> r) {
        Map<String, Object> m = new LinkedHashMap<>(r);
        String st = (String) r.get("status");
        m.put("status_label", VouchersApi.label(st));
        m.put("status_tone", VouchersApi.tone(st));
        m.put("authority", List.of("APPROVED", "PARTIALLY_PAID", "PAID", "RECONCILED").contains(st));
        return m;
    }

    @Operation(summary = "A supplier's payment voucher in a run; with pack=true, the supplier invoices and purchase orders follow it")
    @GetMapping("/runs/{id}/vouchers/{supplierId}.pdf")
    ResponseEntity<byte[]> runVoucher(@PathVariable UUID id, @PathVariable UUID supplierId,
                                      @RequestParam(defaultValue = "false") boolean pack, @RequestParam(defaultValue = "false") boolean download) {
        VouchersApi.Voucher v = vouchers.forRun(id, supplierId);
        byte[] pdf = pack ? vouchers.pack(v) : vouchers.pdf(v);
        return pdf(pdf, v.voucherNo() + (pack ? " pack" : ""), download);
    }

    @Operation(summary = "Every supplier's voucher in a run, one after the other")
    @GetMapping("/runs/{id}/vouchers.pdf")
    ResponseEntity<byte[]> allVouchers(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean download) {
        List<byte[]> parts = new ArrayList<>();
        for (UUID s : jdbc.sql("SELECT DISTINCT i.supplier_id FROM payables.payment_run_items i JOIN payables.suppliers s ON s.id = i.supplier_id WHERE i.run_id = :r")
                .param("r", id).query(UUID.class).list()) {
            parts.add(vouchers.pdf(vouchers.forRun(id, s)));
        }
        if (parts.isEmpty()) {
            throw new BusinessRuleException("EMPTY_RUN", "This payment run has no suppliers.");
        }
        String runNo = jdbc.sql("SELECT run_no FROM payables.payment_runs WHERE id = :r").param("r", id).query(String.class).single();
        return pdf(VoucherPacks.merge(parts), "Payment vouchers " + runNo, download);
    }

    @Operation(summary = "An advance's payment voucher; with pack=true, its purchase order follows it")
    @GetMapping("/advances/{id}/voucher.pdf")
    ResponseEntity<byte[]> advanceVoucher(@PathVariable UUID id, @RequestParam(defaultValue = "false") boolean pack,
                                          @RequestParam(defaultValue = "false") boolean download) {
        VouchersApi.Voucher v = vouchers.forAdvance(id);
        return pdf(pack ? vouchers.pack(v) : vouchers.pdf(v), v.voucherNo() + (pack ? " pack" : ""), download);
    }

    private static ResponseEntity<byte[]> pdf(byte[] pdf, String name, boolean download) {
        String file = name.replaceAll("[^A-Za-z0-9 ._-]", "_") + ".pdf";
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_PDF)
                .header(HttpHeaders.CONTENT_DISPOSITION, (download ? ContentDisposition.attachment() : ContentDisposition.inline())
                        .filename(file).build().toString())
                .header(HttpHeaders.CACHE_CONTROL, "no-store").body(pdf);
    }
}
