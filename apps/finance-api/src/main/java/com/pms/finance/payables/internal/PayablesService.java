package com.pms.finance.payables.internal;

import com.pms.finance.approvals.ActionTypes;
import com.pms.finance.approvals.ApprovalHandler;
import com.pms.finance.approvals.ApprovalsApi;
import com.pms.finance.ledger.AccountPurpose;
import com.pms.finance.ledger.JournalRequest;
import com.pms.finance.ledger.LedgerApi;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.Amounts;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.files.FileGuard;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.settings.SettingKey;
import com.pms.finance.platform.settings.SettingsService;
import com.pms.finance.pricing.PricingApi;
import com.pms.finance.pricing.PricingApi.TaxLine;
import com.pms.finance.pricing.PricingApi.TaxResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class PayablesService implements PayablesApi {

    private final JdbcClient jdbc;
    private final LedgerApi ledger;
    private final PricingApi pricing;
    private final ApprovalsApi approvals;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final SettingsService settings;
    private final FinanceClock clock;
    private final FinanceProperties properties;
    private final Json json;
    private final ApplicationEventPublisher events;
    private final SupplierCredits credits;
    private final PayablesAccruals accruals;
    private final LandedCostPosting landedPosting;
    private final SupplierBankChanges bankChanges;
    private final PaymentVouchers vouchers;
    /** Lazy: the booking service lives with Procurement, which itself bills through payables. */
    private final org.springframework.beans.factory.ObjectProvider<com.pms.finance.operations.SupplierDeliveryApi> deliveries;

    static final long MAX_CERTIFICATE_BYTES = 3L * 1024 * 1024;

    public PayablesService(JdbcClient jdbc, LedgerApi ledger, PricingApi pricing, ApprovalsApi approvals, NumberSeries numbers,
                           AuditService audit, SettingsService settings, FinanceClock clock, FinanceProperties properties,
                           Json json, ApplicationEventPublisher events, SupplierCredits credits, PayablesAccruals accruals, LandedCostPosting landedPosting,
                           SupplierBankChanges bankChanges, PaymentVouchers vouchers,
                           org.springframework.beans.factory.ObjectProvider<com.pms.finance.operations.SupplierDeliveryApi> deliveries) {
        this.bankChanges = bankChanges;
        this.vouchers = vouchers;
        this.jdbc = jdbc;
        this.ledger = ledger;
        this.pricing = pricing;
        this.approvals = approvals;
        this.numbers = numbers;
        this.audit = audit;
        this.settings = settings;
        this.clock = clock;
        this.properties = properties;
        this.json = json;
        this.events = events;
        this.credits = credits;
        this.accruals = accruals;
        this.landedPosting = landedPosting;
        this.deliveries = deliveries;
    }

    /* ================================================================ every truck in before payment */

    /**
     * Why a bill on a purchase order must wait: a truck on the order is still at the plant, not offloaded and
     * confirmed, or the order isn't fully delivered (or closed short). Empty when nothing stops Finance acting on it.
     */
    Optional<String> waitingForTrucks(String poRef) {
        if (poRef == null || poRef.isBlank()) {
            return Optional.empty();
        }
        var api = deliveries.getIfAvailable();
        return api == null ? Optional.empty() : api.trucks(poRef).filter(t -> !t.ready()).map(com.pms.finance.operations.SupplierDeliveryApi.OrderTrucks::message);
    }

    /** Keeps the bill's "waiting for trucks" note current; true when it must still wait. */
    private boolean noteTrucks(UUID billId, String poRef) {
        Optional<String> waiting = waitingForTrucks(poRef);
        jdbc.sql("UPDATE payables.bills SET waiting_for_trucks = :w WHERE id = :id AND waiting_for_trucks IS DISTINCT FROM :w")
                .param("w", waiting.orElse(null)).param("id", billId).update();
        return waiting.isPresent();
    }

    private void parkForTrucks(UUID billId, String why) {
        int parked = jdbc.sql("UPDATE payables.bills SET waiting_for_trucks = :w, waiting_since = now() WHERE id = :id AND waiting_since IS NULL")
                .param("w", why).param("id", billId).update();
        jdbc.sql("UPDATE payables.bills SET waiting_for_trucks = :w WHERE id = :id").param("w", why).param("id", billId).update();
        if (parked > 0) {
            audit.record("bill.waiting_for_trucks", "bill", billId, null, Map.of("reason", why));
        }
    }

    /** Open bills on a purchase order whose trucks may have come in since: parked drafts, and every bill still to approve or pay. */
    @Transactional(readOnly = true)
    public List<UUID> billsAwaitingTrucks() {
        return jdbc.sql("""
                SELECT id FROM payables.bills
                WHERE po_ref IS NOT NULL AND (status IN ('PENDING_APPROVAL','POSTED','PART_PAID') OR (status = 'DRAFT' AND waiting_since IS NOT NULL))
                ORDER BY created_at LIMIT 500
                """).query(UUID.class).list();
    }

    /**
     * The hand-off: a bill parked until its trucks were in goes to the finance manager as soon as they are. Any other
     * open bill keeps its note current, so Supplier bills shows why it waits. True when the bill went for approval.
     */
    @Transactional
    public boolean recheckTrucks(UUID id) {
        Map<String, Object> b = lockBill(id);
        boolean waiting = noteTrucks(id, (String) b.get("po_ref"));
        if (waiting || !"DRAFT".equals(b.get("status")) || b.get("waiting_since") == null) {
            return false;
        }
        submitBill(id);
        audit.record("bill.trucks_in", "bill", id, Map.of("status", "DRAFT"), Map.of("status", "PENDING_APPROVAL"));
        return true;
    }

    /* ================================================================ suppliers */

    public List<Map<String, Object>> suppliers(String q) {
        return jdbc.sql("""
                WITH bal AS (SELECT supplier_id, sum(round((total - paid_total - credited_total) * fx_rate, 2)) AS open_base,
                                    sum(round((total - paid_total - credited_total) * fx_rate, 2)) FILTER (WHERE due_date < :today) AS overdue_base
                             FROM payables.bills WHERE status IN ('POSTED','PART_PAID') GROUP BY supplier_id),
                     adv AS (SELECT supplier_id, sum(round((amount - applied_total) * fx_rate, 2)) AS open_base
                             FROM payables.advances WHERE status = 'PAID' GROUP BY supplier_id)
                SELECT s.*, coalesce(bal.open_base, 0) AS balance, coalesce(bal.overdue_base, 0) AS overdue,
                       coalesce(adv.open_base, 0) AS advances,
                       (s.wht_exempt AND s.wht_exempt_expires_on < :today) AS wht_exemption_expired
                FROM payables.suppliers s LEFT JOIN bal ON bal.supplier_id = s.id LEFT JOIN adv ON adv.supplier_id = s.id
                WHERE (CAST(:q AS text) IS NULL OR s.name ILIKE :q OR s.code ILIKE :q OR coalesce(s.tin,'') ILIKE :q)
                ORDER BY s.name
                """).param("today", clock.today()).param("q", q == null || q.isBlank() ? null : "%" + q.trim() + "%")
                .query().listOfRows().stream().map(r -> {
                    Map<String, Object> m = new LinkedHashMap<>(r);
                    m.put("checks", supplierChecks(r, clock.today()));
                    return m;
                }).toList();
    }

    public Map<String, Object> supplier(UUID id) {
        return jdbc.sql("SELECT * FROM payables.suppliers WHERE id = :id").param("id", id).query().listOfRows().stream()
                .findFirst().orElseThrow(() -> NotFoundException.of("Supplier", id));
    }

    /** The supplier with what finance needs to see: the withholding rate that applies today and the exemption certificate on file. */
    public Map<String, Object> supplierProfile(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>(supplier(id));
        LocalDate today = clock.today();
        out.put("wht_rate_now", whtRateFor(out, today));
        out.put("wht_exemption_expired", Boolean.TRUE.equals(out.get("wht_exempt")) && out.get("wht_exempt_expires_on") != null
                && ((java.sql.Date) out.get("wht_exempt_expires_on")).toLocalDate().isBefore(today));
        out.put("wht_certificate", jdbc.sql("""
                SELECT id, file_name, content_type, uploaded_name, uploaded_at FROM payables.supplier_files
                WHERE supplier_id = :s AND kind = 'WHT_EXEMPTION' ORDER BY uploaded_at DESC LIMIT 1
                """).param("s", id).query().listOfRows().stream().findFirst().orElse(null));
        out.put("advances_open", jdbc.sql("""
                SELECT coalesce(sum(amount - applied_total), 0) FROM payables.advances WHERE supplier_id = :s AND status = 'PAID'
                """).param("s", id).query(BigDecimal.class).single());
        out.put("checks", supplierChecks(out, today));
        out.putAll(bankChanges.summary(id));
        return out;
    }

    @Transactional
    public Map<String, Object> saveSupplier(UUID id, SupplierInput raw) {
        SupplierInput in = raw.normalised();
        if (id == null && (in.name() == null || in.name().isBlank())) {
            throw new BusinessRuleException("NAME_REQUIRED", "Enter the supplier's name.");
        }
        UUID key = id != null ? id : Ids.newId();
        Map<String, Object> before = id == null ? null : supplier(id);
        guardTaxProfile(before, in);
        if (Boolean.TRUE.equals(in.whtExempt())) {
            String cert = blank(in.whtExemptCertNo()) != null ? blank(in.whtExemptCertNo()) : before == null ? null : (String) before.get("wht_exempt_cert_no");
            Object expiry = in.whtExemptExpiresOn() != null ? in.whtExemptExpiresOn() : before == null ? null : before.get("wht_exempt_expires_on");
            if (cert == null || expiry == null) {
                throw new BusinessRuleException("EXEMPTION_DETAILS", "Enter the GRA exemption certificate's number and expiry date.");
            }
        }
        if (in.whtExemptExpiresOn() != null && Boolean.TRUE.equals(in.whtExempt()) && in.whtExemptExpiresOn().isBefore(clock.today())) {
            throw new BusinessRuleException("EXEMPTION_EXPIRED", "That exemption certificate has already expired.");
        }
        BigDecimal whtRate = Boolean.TRUE.equals(in.whtRateDefault()) ? null : in.whtRate();
        if (whtRate != null && (whtRate.signum() < 0 || whtRate.compareTo(new BigDecimal("30")) > 0 || whtRate.stripTrailingZeros().scale() > 2)) {
            throw new BusinessRuleException("WHT_RATE", "Enter a withholding rate from 0% to 30%, with at most two decimals.");
        }
        if (id == null) {
            jdbc.sql("""
                    INSERT INTO payables.suppliers (id, code, name, tin, category, currency, terms_days, wht_type, vat_registered,
                        email, phone, address, bank_name, bank_account, momo_number, default_expense_account, resident, status,
                        wht_exempt, wht_exempt_cert_no, wht_exempt_expires_on, wht_rate_override)
                    VALUES (:id, :code, :name, :tin, :cat, :cur, :terms, :wht, :vat, :email, :phone, :addr, :bank, :acct, :momo,
                        :exp, :res, 'ACTIVE', :exempt, :cert, :expires, :whtRate)
                    """).param("id", key).param("code", numbers.nextPlain("SUP")).param("name", in.name().trim())
                    .param("tin", in.tin()).param("cat", in.category() == null ? "OTHER" : in.category())
                    .param("cur", in.currency() == null ? "GHS" : in.currency().toUpperCase())
                    .param("terms", in.termsDays() == null ? 30 : in.termsDays())
                    .param("wht", in.whtType() == null ? "GOODS" : in.whtType()).param("vat", Boolean.TRUE.equals(in.vatRegistered()))
                    .param("email", in.email()).param("phone", in.phone()).param("addr", in.address())
                    .param("bank", in.bankName()).param("acct", in.bankAccount()).param("momo", in.momoNumber())
                    .param("exp", in.defaultExpenseAccount()).param("res", in.resident() == null || in.resident())
                    .param("exempt", Boolean.TRUE.equals(in.whtExempt())).param("cert", blank(in.whtExemptCertNo()))
                    .param("expires", in.whtExemptExpiresOn()).param("whtRate", whtRate).update();
        } else {
            // Bank details already on file change only when someone else approves (maker-checker).
            bankChanges.requestIfChanged(before, in.bankName(), in.bankAccount(), in.momoNumber(), in.bankChangeReason());
            jdbc.sql("""
                    UPDATE payables.suppliers SET name = coalesce(:name, name), tin = coalesce(:tin, tin),
                      category = coalesce(:cat, category), terms_days = coalesce(:terms, terms_days), wht_type = coalesce(:wht, wht_type),
                      vat_registered = coalesce(:vat, vat_registered), email = coalesce(:email, email), phone = coalesce(:phone, phone),
                      address = coalesce(:addr, address), bank_name = coalesce(:bank, bank_name), bank_account = coalesce(:acct, bank_account),
                      momo_number = coalesce(:momo, momo_number), default_expense_account = coalesce(:exp, default_expense_account),
                      resident = coalesce(:res, resident), status = coalesce(:status, status), wht_exempt = coalesce(:exempt, wht_exempt),
                      wht_exempt_cert_no = coalesce(:cert, wht_exempt_cert_no), wht_exempt_expires_on = coalesce(:expires, wht_exempt_expires_on),
                      wht_rate_override = CASE WHEN :whtDefault THEN NULL ELSE coalesce(CAST(:whtRate AS numeric), wht_rate_override) END
                    WHERE id = :id
                    """).param("name", in.name()).param("tin", in.tin()).param("cat", in.category()).param("terms", in.termsDays())
                    .param("wht", in.whtType()).param("vat", in.vatRegistered()).param("email", in.email()).param("phone", in.phone())
                    .param("addr", in.address()).param("bank", null).param("acct", null)
                    .param("momo", null).param("exp", in.defaultExpenseAccount()).param("res", in.resident())
                    .param("status", in.status()).param("exempt", in.whtExempt()).param("cert", blank(in.whtExemptCertNo()))
                    .param("expires", in.whtExemptExpiresOn()).param("whtDefault", Boolean.TRUE.equals(in.whtRateDefault()))
                    .param("whtRate", whtRate).param("id", key).update();
        }
        Map<String, Object> after = supplier(key);
        audit.record(id == null ? "supplier.created" : "supplier.updated", "supplier", key, before, after);
        Map<String, Object> out = new LinkedHashMap<>(after);
        out.putAll(bankChanges.summary(key));
        return out;
    }

    /**
     * A supplier's tax profile (withholding type, residence, VAT registration and exemption) decides what is withheld from
     * every payment: only the finance manager sets or changes it. Accounts payable enter new suppliers with the defaults.
     */
    private void guardTaxProfile(Map<String, Object> before, SupplierInput in) {
        if (CurrentUserProvider.current().has(Permission.PAYABLES_MANAGE)) {
            return;
        }
        boolean changes;
        if (before == null) {
            changes = Boolean.TRUE.equals(in.whtExempt()) || blank(in.whtExemptCertNo()) != null || in.whtExemptExpiresOn() != null
                    || in.whtRate() != null;
        } else {
            changes = differs(in.whtType(), before.get("wht_type")) || differs(in.resident(), before.get("resident"))
                    || differs(in.vatRegistered(), before.get("vat_registered")) || differs(in.whtExempt(), before.get("wht_exempt"))
                    || differs(blank(in.whtExemptCertNo()), before.get("wht_exempt_cert_no"))
                    || (in.whtExemptExpiresOn() != null && !in.whtExemptExpiresOn().equals(before.get("wht_exempt_expires_on") == null ? null
                    : ((java.sql.Date) before.get("wht_exempt_expires_on")).toLocalDate()))
                    || (in.whtRate() != null && !Boolean.TRUE.equals(in.whtRateDefault())
                        && (before.get("wht_rate_override") == null || in.whtRate().compareTo((BigDecimal) before.get("wht_rate_override")) != 0))
                    || (Boolean.TRUE.equals(in.whtRateDefault()) && before.get("wht_rate_override") != null);
        }
        if (changes) {
            throw new BusinessRuleException("TAX_PROFILE_MANAGER_ONLY",
                    "Only the finance manager changes a supplier's tax profile: withholding type and rate, residence, VAT registration and exemption.");
        }
    }

    private static boolean differs(Object wanted, Object current) {
        return wanted != null && !wanted.equals(current);
    }

    private static String blank(String s) {
        return s == null || s.isBlank() ? null : s.trim();
    }

    /** The exemption certificate (PDF or photo, up to 3 MB). The latest one is the one on file. */
    @Transactional
    public Map<String, Object> addWhtCertificate(UUID supplierId, String fileName, byte[] bytes) {
        supplier(supplierId);
        FileGuard.check(fileName, bytes, Set.of("application/pdf", "image/jpeg", "image/png"), MAX_CERTIFICATE_BYTES);
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.supplier_files (id, supplier_id, kind, file_name, content_type, content, uploaded_by, uploaded_name)
                VALUES (:id, :s, 'WHT_EXEMPTION', :name, :type, :bytes, :by, :byName)
                """).param("id", id).param("s", supplierId).param("name", fileName == null ? "certificate" : fileName.replaceAll("[^A-Za-z0-9._ -]", "_"))
                .param("type", FileGuard.detect(bytes)).param("bytes", bytes).param("by", u.id()).param("byName", u.label()).update();
        audit.record("supplier.wht_certificate", "supplier", supplierId, null, Map.of("fileId", id));
        return supplierProfile(supplierId);
    }

    public Map<String, Object> whtCertificate(UUID supplierId, UUID fileId) {
        return jdbc.sql("SELECT file_name, content_type, content FROM payables.supplier_files WHERE supplier_id = :s AND id = :f")
                .param("s", supplierId).param("f", fileId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Certificate", fileId));
    }

    /* ---------------------------------------------------------------- the supplier's documents behind a bill */

    static final List<String> BILL_FILE_KINDS = List.of("INVOICE", "WAYBILL", "WEIGHBRIDGE_TICKET", "OTHER");

    /** The scanned invoice, waybill or weighbridge ticket (PDF or photo, up to 3 MB). Not on a voided or rejected bill. */
    @Transactional
    public Map<String, Object> addBillFile(UUID billId, String kind, String fileName, byte[] bytes) {
        Map<String, Object> b = lockBill(billId);
        if (List.of("VOID", "REJECTED").contains(b.get("status"))) {
            throw new BusinessRuleException("BILL_CLOSED", "This bill was " + String.valueOf(b.get("status")).toLowerCase() + ": attach the documents to the bill that replaced it.");
        }
        String k = kind == null || kind.isBlank() ? "INVOICE" : kind.trim().toUpperCase();
        if (!BILL_FILE_KINDS.contains(k)) {
            throw new BusinessRuleException("FILE_KIND", "Attach an invoice, a waybill, a weighbridge ticket or another document.");
        }
        FileGuard.check(fileName, bytes, Set.of("application/pdf", "image/jpeg", "image/png"), MAX_CERTIFICATE_BYTES);
        UUID id = Ids.newId();
        CurrentUser u = CurrentUserProvider.current();
        String name = fileName == null || fileName.isBlank() ? k.toLowerCase() : fileName.replaceAll("[^A-Za-z0-9._ -]", "_");
        jdbc.sql("""
                INSERT INTO payables.bill_files (id, bill_id, kind, file_name, content_type, size_bytes, content, uploaded_by, uploaded_name)
                VALUES (:id, :b, :k, :name, :type, :size, :bytes, :by, :byName)
                """).param("id", id).param("b", billId).param("k", k).param("name", name).param("type", FileGuard.detect(bytes))
                .param("size", bytes.length).param("bytes", bytes).param("by", u.id()).param("byName", u.label()).update();
        audit.record("bill.file_attached", "bill", billId, null, Map.of("fileId", id, "kind", k, "file", name));
        return billFiles(billId).stream().filter(f -> f.get("id").equals(id)).findFirst().orElseThrow();
    }

    List<Map<String, Object>> billFiles(UUID billId) {
        return jdbc.sql("""
                SELECT id, kind, file_name, content_type, size_bytes, uploaded_name, uploaded_at FROM payables.bill_files
                WHERE bill_id = :b ORDER BY uploaded_at, id
                """).param("b", billId).query().listOfRows();
    }

    public Map<String, Object> billFile(UUID billId, UUID fileId) {
        return jdbc.sql("SELECT file_name, content_type, content FROM payables.bill_files WHERE bill_id = :b AND id = :f")
                .param("b", billId).param("f", fileId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Document", fileId));
    }

    /** A document attached by mistake comes off only while the bill is a draft or on hold; after that it is part of the record. */
    @Transactional
    public void removeBillFile(UUID billId, UUID fileId) {
        Map<String, Object> b = lockBill(billId);
        if (!List.of("DRAFT", "ON_HOLD").contains(b.get("status"))) {
            throw new BusinessRuleException("FILE_LOCKED", "Documents stay with a bill once it is submitted.");
        }
        Map<String, Object> f = jdbc.sql("SELECT kind, file_name FROM payables.bill_files WHERE bill_id = :b AND id = :f")
                .param("b", billId).param("f", fileId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Document", fileId));
        jdbc.sql("DELETE FROM payables.bill_files WHERE id = :f").param("f", fileId).update();
        audit.record("bill.file_removed", "bill", billId, Map.of("fileId", fileId, "file", String.valueOf(f.get("file_name"))), null);
    }

    /* ---------------------------------------------------------------- what finance should know before billing a supplier */

    /**
     * Warnings about a supplier at a date: no TIN (needed on the withholding certificate), nowhere to pay them, and a
     * withholding exemption that has run out or runs out within 30 days. {@code code}, {@code level} (warning or info), {@code message}.
     */
    static List<Map<String, Object>> supplierChecks(Map<String, Object> s, LocalDate on) {
        List<Map<String, Object>> out = new ArrayList<>();
        if (blank((String) s.get("tin")) == null) {
            out.add(check("NO_TIN", "warning", "No TIN on file: GRA needs it on the withholding certificate."));
        }
        if (blank((String) s.get("bank_account")) == null && blank((String) s.get("momo_number")) == null) {
            out.add(check("NO_BANK", "warning", "No bank account or mobile money number on file: confirm payment details before transferring."));
        }
        if (Boolean.TRUE.equals(s.get("wht_exempt"))) {
            Object exp = s.get("wht_exempt_expires_on");
            LocalDate expires = exp instanceof java.sql.Date d ? d.toLocalDate() : exp instanceof LocalDate l ? l : null;
            if (expires == null) {
                out.add(check("EXEMPTION_NO_EXPIRY", "warning", "Withholding exemption has no expiry date on file."));
            } else if (expires.isBefore(on)) {
                out.add(check("EXEMPTION_EXPIRED", "warning", "Withholding exemption expired on " + expires + ": tax is withheld again."));
            } else if (!expires.isAfter(on.plusDays(30))) {
                long days = java.time.temporal.ChronoUnit.DAYS.between(on, expires);
                out.add(check("EXEMPTION_EXPIRING", "warning", "Withholding exemption expires on " + expires
                        + (days == 0 ? " (today)" : " (in " + days + (days == 1 ? " day)" : " days)")) + ": ask for the new certificate."));
            }
        }
        if (s.get("wht_rate_override") instanceof BigDecimal own && !Boolean.TRUE.equals(s.get("wht_exempt"))) {
            out.add(check("OWN_WHT_RATE", "info", "Withholding at " + own.stripTrailingZeros().toPlainString() + "% for this supplier, set by the finance manager."));
        }
        if (Boolean.FALSE.equals(s.get("resident"))) {
            out.add(check("NON_RESIDENT", "info", "GOODS".equals(s.get("wht_type")) ? "Non-resident goods supplier: no withholding on physical imports." : "Non-resident services or works: the configured non-resident withholding rate applies."));
        }
        return out;
    }

    private static Map<String, Object> check(String code, String level, String message) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("code", code);
        m.put("level", level);
        m.put("message", message);
        return m;
    }

    Optional<Map<String, Object>> supplierByRef(String ref) {
        if (ref == null || ref.isBlank()) {
            return Optional.empty();
        }
        try {
            return jdbc.sql("SELECT * FROM payables.suppliers WHERE id = :id").param("id", UUID.fromString(ref)).query().listOfRows()
                    .stream().findFirst();
        } catch (IllegalArgumentException e) {
            return jdbc.sql("SELECT * FROM payables.suppliers WHERE code = :r OR upper(coalesce(tin,'')) = upper(:r) LIMIT 1")
                    .param("r", ref.trim()).query().listOfRows().stream().findFirst();
        }
    }

    /* ================================================================ goods received */

    @Override
    @Transactional
    public UUID receiveGoods(GoodsReceived g) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(:g))").param("g", "finance.grn." + g.grnNo()).query().listOfRows();
        Optional<UUID> existing = jdbc.sql("SELECT id FROM payables.goods_received WHERE grn_no = :n").param("n", g.grnNo())
                .query(UUID.class).optional();
        if (existing.isPresent()) {
            valueWeighed(existing.get(), g);
            return existing.get();
        }
        Map<String, Object> s = supplierByRef(g.supplierRef()).orElseThrow(() -> new BusinessRuleException("UNKNOWN_SUPPLIER",
                "Finance has no supplier " + g.supplierRef() + "."));
        UUID supplierId = (UUID) s.get("id");
        String currency = g.currency() == null ? properties.baseCurrency() : g.currency().toUpperCase();
        LocalDate date = g.receivedOn() != null ? g.receivedOn() : clock.today();
        BigDecimal rate = ledger.fxRate(currency, date);
        BigDecimal txnTotal = Amounts.sum(g.lines(), l -> Amounts.extend(l.quantity(), l.unitCost()));
        BigDecimal baseTotal = Amounts.money(txnTotal.multiply(rate));
        String inventory = g.inventory() != null && g.inventory().matches("[0-9]{3,8}") ? g.inventory()
                : "PACKAGING".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_PACKAGING
                : "FINISHED".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_FINISHED : AccountPurpose.INVENTORY_RAW;
        UUID id = Ids.newId();
        // Goods received without a price (weighed in at the weighbridge) are valued by the supplier's bill: nothing to post yet.
        UUID entry = baseTotal.signum() == 0 ? null : ledger.post(JournalRequest.on(date).source("goods_received", id, g.grnNo())
                .memo("Goods received " + g.grnNo() + " · " + s.get("name"))
                .debit(inventory, baseTotal).foreign(currency, txnTotal, rate)
                .credit(AccountPurpose.GRNI, baseTotal).supplier(supplierId).foreign(currency, txnTotal, rate)
                .build()).id();
        jdbc.sql("""
                INSERT INTO payables.goods_received (id, grn_no, po_ref, supplier_id, received_on, currency, fx_rate, txn_total,
                    base_total, inventory_account, lines, posted_entry_id, received_by, ticket_no)
                VALUES (:id, :no, :po, :s, :d, :cur, :rate, :txn, :base, :inv, CAST(:lines AS jsonb), :e, :by, :ticket)
                """).param("id", id).param("no", g.grnNo()).param("po", g.poRef()).param("s", supplierId).param("d", date)
                .param("cur", currency).param("rate", rate).param("txn", txnTotal).param("base", baseTotal).param("inv", inventory)
                .param("lines", json.write(g.lines())).param("e", entry).param("by", CurrentUserProvider.current().clientId())
                .param("ticket", g.ticketNo())
                .update();
        audit.record("goods.received", "goods_received", id, null, Map.of("grnNo", g.grnNo(), "total", baseTotal.toPlainString()));
        return id;
    }

    /**
     * A load weighed in arrives as an unvalued GRN (GRN-&lt;ticket&gt;). When Procurement links it to its purchase order, the
     * order's price values it like any priced delivery: Dr inventory / Cr GRNI, dated the day it was weighed. Nothing
     * changes once it is voided, valued, on a bill or partly returned: the bill then values it, as before.
     */
    private void valueWeighed(UUID id, GoodsReceived g) {
        BigDecimal txnTotal = Amounts.sum(g.lines(), l -> Amounts.extend(l.quantity(), l.unitCost()));
        if (txnTotal.signum() <= 0) {
            return;
        }
        Map<String, Object> row = jdbc.sql("""
                SELECT supplier_id, received_on, posted_entry_id, voided_at, lines::text AS lines FROM payables.goods_received WHERE id = :id FOR UPDATE
                """).param("id", id).query().singleRow();
        Optional<UUID> supplier = supplierByRef(g.supplierRef()).map(s -> (UUID) s.get("id"));
        boolean used = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM payables.bill_lines bl JOIN payables.bills b ON b.id = bl.bill_id
                               WHERE bl.grn_no = :n AND b.status NOT IN ('REJECTED','VOID'))
                    OR EXISTS (SELECT 1 FROM payables.grn_returns WHERE grn_id = :id)
                """).param("n", g.grnNo()).param("id", id).query(Boolean.class).single();
        if (row.get("posted_entry_id") != null || row.get("voided_at") != null || used || supplier.isEmpty() || !supplier.get().equals(row.get("supplier_id"))) {
            return;
        }
        // The weighed quantity and its ticket wording stay; the order supplies the price.
        List<GoodsReceived.ReceivedLine> weighed = json.read((String) row.get("lines"), new tools.jackson.core.type.TypeReference<List<GoodsReceived.ReceivedLine>>() { });
        List<GoodsReceived.ReceivedLine> lines = weighed.size() == 1 && g.lines().size() == 1
                ? List.of(new GoodsReceived.ReceivedLine(weighed.getFirst().sku() != null ? weighed.getFirst().sku() : g.lines().getFirst().sku(),
                        weighed.getFirst().description(), weighed.getFirst().quantity(), weighed.getFirst().uom(), g.lines().getFirst().unitCost()))
                : g.lines();
        txnTotal = Amounts.sum(lines, l -> Amounts.extend(l.quantity(), l.unitCost()));
        String currency = g.currency() == null ? properties.baseCurrency() : g.currency().toUpperCase();
        LocalDate date = row.get("received_on") instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) row.get("received_on");
        BigDecimal rate = ledger.fxRate(currency, date);
        BigDecimal baseTotal = Amounts.money(txnTotal.multiply(rate));
        String inventory = g.inventory() != null && g.inventory().matches("[0-9]{3,8}") ? g.inventory()
                : "PACKAGING".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_PACKAGING
                : "FINISHED".equalsIgnoreCase(g.inventory()) ? AccountPurpose.INVENTORY_FINISHED : AccountPurpose.INVENTORY_RAW;
        Map<String, Object> s = supplierByRef(g.supplierRef()).orElseThrow();
        UUID entry = ledger.post(JournalRequest.on(date).source("goods_received", id, g.grnNo())
                .memo("Goods received " + g.grnNo() + " · " + s.get("name") + (g.poRef() != null ? " · " + g.poRef() : ""))
                .debit(inventory, baseTotal).foreign(currency, txnTotal, rate)
                .credit(AccountPurpose.GRNI, baseTotal).supplier(supplier.get()).foreign(currency, txnTotal, rate)
                .build()).id();
        jdbc.sql("""
                UPDATE payables.goods_received SET po_ref = coalesce(:po, po_ref), currency = :cur, fx_rate = :rate, txn_total = :txn, base_total = :base,
                    inventory_account = :inv, lines = CAST(:lines AS jsonb), posted_entry_id = :e WHERE id = :id
                """).param("po", g.poRef()).param("cur", currency).param("rate", rate).param("txn", txnTotal).param("base", baseTotal).param("inv", inventory)
                .param("lines", json.write(lines)).param("e", entry).param("id", id).update();
        audit.record("goods.valued", "goods_received", id, null, Map.of("grnNo", g.grnNo(), "poRef", String.valueOf(g.poRef()), "total", baseTotal.toPlainString()));
    }

    /**
     * A weighbridge ticket was voided: its goods received note goes too. One already valued is reversed in the books.
     * One already on a bill stays voided and the bill's match says so.
     */
    @Transactional
    public void voidGoods(String grnNo, String reason) {
        Map<String, Object> g = jdbc.sql("SELECT id, posted_entry_id, voided_at FROM payables.goods_received WHERE grn_no = :n FOR UPDATE")
                .param("n", grnNo).query().listOfRows().stream().findFirst().orElse(null);
        if (g == null || g.get("voided_at") != null) {
            return;
        }
        if (g.get("posted_entry_id") != null) {
            ledger.reverse((UUID) g.get("posted_entry_id"), clock.today(), "Goods received " + grnNo + " voided");
        }
        jdbc.sql("UPDATE payables.goods_received SET voided_at = now(), void_reason = :r WHERE id = :id")
                .param("r", reason).param("id", g.get("id")).update();
        audit.record("goods.voided", "goods_received", (UUID) g.get("id"), null, Map.of("grnNo", grnNo, "reason", String.valueOf(reason)));
    }

    /**
     * Goods received, with what is still owed on goods received not invoiced: the received value less what posted bills
     * have cleared and what went back to the supplier.
     */
    public List<Map<String, Object>> goodsReceived(UUID supplierId) {
        return jdbc.sql("""
                SELECT g.id, g.grn_no, g.po_ref, g.supplier_id, s.name AS supplier_name, g.received_on, g.currency, g.txn_total,
                       g.base_total, g.lines::text AS lines, g.ticket_no, g.voided_at, g.void_reason, g.posted_entry_id IS NOT NULL AS valued,
                       EXISTS (SELECT 1 FROM payables.bill_lines bl JOIN payables.bills b ON b.id = bl.bill_id
                               WHERE bl.grn_no = g.grn_no AND b.status NOT IN ('REJECTED','VOID')) AS billed,
                       coalesce((SELECT sum(r.quantity) FROM payables.grn_returns r WHERE r.grn_id = g.id), 0) AS returned_quantity,
                       CASE WHEN g.posted_entry_id IS NULL OR g.voided_at IS NOT NULL THEN 0 ELSE
                         g.base_total - coalesce((SELECT sum(r.base_amount) FROM payables.grn_returns r WHERE r.grn_id = g.id), 0)
                         - coalesce((SELECT sum(bl.grn_cost) FROM payables.bill_lines bl JOIN payables.bills b ON b.id = bl.bill_id
                                     WHERE bl.grn_no = g.grn_no AND b.status IN ('POSTED','PART_PAID','PAID')), 0) END AS grni_open,
                       CAST(:today AS date) - g.received_on AS age_days
                FROM payables.goods_received g JOIN payables.suppliers s ON s.id = g.supplier_id
                WHERE (CAST(:s AS uuid) IS NULL OR g.supplier_id = :s) ORDER BY g.created_at DESC, g.id DESC LIMIT 200
                """).param("s", supplierId).param("today", clock.today()).query().listOfRows();
    }

    /* ================================================================ bills */

    @Transactional
    public UUID createBill(BillInput in) {
        Map<String, Object> s = supplier(in.supplierId());
        if (in.supplierInvoiceNo() == null || in.supplierInvoiceNo().isBlank()) {
            throw new BusinessRuleException("INVOICE_NO_REQUIRED", "Enter the supplier's invoice number.");
        }
        if (jdbc.sql("SELECT count(*) FROM payables.bills WHERE supplier_id = :s AND supplier_invoice_no = :n AND status NOT IN ('REJECTED','VOID')")
                .param("s", in.supplierId()).param("n", in.supplierInvoiceNo().trim()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE_BILL", "Supplier invoice " + in.supplierInvoiceNo() + " is already recorded.");
        }
        if (in.lines() == null || in.lines().isEmpty()) {
            throw new BusinessRuleException("LINES_REQUIRED", "Add at least one line.");
        }
        String currency = in.currency() != null ? in.currency().toUpperCase() : (String) s.get("currency");
        LocalDate billDate = in.billDate() != null ? in.billDate() : clock.today();
        BigDecimal rate = in.fxRate() != null ? in.fxRate() : ledger.fxRate(currency, billDate);
        UUID id = Ids.newId();
        List<Map<String, Object>> lineRows = new ArrayList<>();
        List<Map<String, Object>> allocations = new ArrayList<>();
        Map<String, Map<String, Object>> taxes = new LinkedHashMap<>();
        BigDecimal subtotal = Amounts.ZERO;
        BigDecimal taxTotal = Amounts.ZERO;
        BigDecimal withheldOn = Amounts.ZERO;
        int n = 1;
        for (BillLine l : in.lines()) {
            BigDecimal qty = l.quantity() == null ? BigDecimal.ONE : l.quantity();
            BigDecimal net = Amounts.extend(qty, l.unitPrice());
            String grnNo = blank(l.grnNo());
            String method = blank(l.landedMethod()) == null ? null : l.landedMethod().trim().toUpperCase();
            String account;
            if (method != null) {
                if (grnNo != null) {
                    throw new BusinessRuleException("LANDED_COST_GRN",
                            "A freight or clearing line is spread over the receipts it brought in: choose those, not a GRN for the line itself.");
                }
                List<Map<String, Object>> spread = landedCost(n, method, l.landedGrnNos(), net, rate);
                allocations.addAll(spread);
                account = (String) spread.getFirst().get("inventory_account");
            } else {
                account = grnNo != null ? grnAccount(grnNo)
                        : l.accountCode() != null ? l.accountCode()
                        : s.get("default_expense_account") != null ? (String) s.get("default_expense_account") : AccountPurpose.GENERAL_EXPENSE;
            }
            String taxCode = l.taxCode() != null ? l.taxCode() : Boolean.TRUE.equals(s.get("vat_registered")) ? "STD" : "EXEMPT";
            TaxResult tax = pricing.tax(taxCode, net);
            for (TaxLine t : tax.lines()) {
                if (t.inputAccount() == null) {
                    continue;
                }
                Map<String, Object> agg = taxes.computeIfAbsent(t.component(), k -> new LinkedHashMap<>(Map.of(
                        "component", t.component(), "rate", t.rate(), "amount", Amounts.ZERO, "input", t.inputAccount())));
                agg.put("amount", ((BigDecimal) agg.get("amount")).add(t.amount()));
            }
            boolean withhold = l.withhold() == null || l.withhold();
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("line_no", n++);
            row.put("description", l.description());
            row.put("account", account);
            row.put("grn_no", grnNo);
            row.put("sku", l.sku());
            row.put("qty", Amounts.quantity(qty));
            row.put("price", Amounts.unitPrice(l.unitPrice()));
            row.put("net", net);
            row.put("tax_code", taxCode);
            row.put("tax", tax.totalTax());
            row.put("withhold", withhold);
            row.put("landed_method", method);
            lineRows.add(row);
            subtotal = subtotal.add(net);
            taxTotal = taxTotal.add(tax.totalTax());
            if (withhold) {
                withheldOn = withheldOn.add(net);
            }
        }
        BigDecimal whtRate = whtRateFor(s, billDate);
        BigDecimal wht = Amounts.percentOf(withheldOn, whtRate);
        // Lines under a GRA import relief licence carry no VAT or levies: the bill keeps the licence they rely on.
        boolean relieved = lineRows.stream().anyMatch(r -> "RELIEF".equals(r.get("tax_code")));
        String licence = relieved ? blank(in.reliefLicenceNo()) : null;
        if (relieved && (licence == null || licence.length() < 3 || licence.length() > 60)) {
            throw new BusinessRuleException("RELIEF_LICENCE", "Enter the GRA import relief licence number for the import relief lines.");
        }
        // Serialize receipt reservations against bills and returns; lock in a stable order for multi-receipt bills.
        for (String grn : lineRows.stream().map(r -> (String) r.get("grn_no")).filter(java.util.Objects::nonNull).distinct().sorted().toList()) {
            Map<String, Object> receipt = jdbc.sql("SELECT supplier_id, lines::text AS lines FROM payables.goods_received WHERE grn_no = :g FOR UPDATE")
                    .param("g", grn).query().listOfRows().stream().findFirst().orElse(null);
            if (receipt == null) continue;
            if (!in.supplierId().equals(receipt.get("supplier_id"))) {
                throw new BusinessRuleException("GRN_SUPPLIER", grn + " belongs to a different supplier.");
            }
            List<Map<String, Object>> receivedLines = json.readList((String) receipt.get("lines"));
            for (Map<String, Object> row : lineRows) {
                if (grn.equals(row.get("grn_no")) && row.get("sku") == null) {
                    if (receivedLines.size() > 1) {
                        throw new BusinessRuleException("GRN_LINE_REQUIRED", "Choose a material code for each bill line on " + grn + ".");
                    }
                    if (receivedLines.size() == 1) row.put("sku", receivedLines.getFirst().get("sku"));
                }
            }
        }
        Match match = match(lineRows, in.poRef(), currency, rate);
        boolean held = "VARIANCE".equals(match.status());
        CurrentUser u = CurrentUserProvider.current();
        String no = numbers.next("SB", billDate.getYear());
        jdbc.sql("""
                INSERT INTO payables.bills (id, bill_no, supplier_invoice_no, supplier_id, bill_date, due_date, currency, fx_rate,
                    subtotal, tax_total, total, wht_rate, wht_amount, status, match_status, match_notes, po_ref, notes, created_by, created_name,
                    hold_reason, held_at, relief_licence_no)
                VALUES (:id, :no, :sin, :s, :bd, :due, :cur, :rate, :sub, :tax, :total, :whtRate, :wht, :status, :ms, :mn, :po, :notes, :by, :name,
                    :hold, CASE WHEN :held THEN now() END, :licence)
                """).param("id", id).param("no", no).param("sin", in.supplierInvoiceNo().trim()).param("s", in.supplierId())
                .param("bd", billDate).param("due", in.dueDate() != null ? in.dueDate() : billDate.plusDays(((Number) s.get("terms_days")).longValue()))
                .param("cur", currency).param("rate", rate).param("sub", subtotal).param("tax", taxTotal)
                .param("total", subtotal.add(taxTotal)).param("whtRate", whtRate).param("wht", wht)
                .param("status", held ? "ON_HOLD" : "DRAFT").param("ms", match.status())
                .param("mn", match.notes()).param("po", in.poRef()).param("notes", in.notes()).param("by", u.id()).param("name", u.label())
                .param("hold", held ? match.notes() : null).param("held", held).param("licence", licence)
                .update();
        for (Map<String, Object> r : lineRows) {
            jdbc.sql("""
                    INSERT INTO payables.bill_lines (id, bill_id, line_no, description, account_code, grn_no, sku, quantity, unit_price,
                        net_amount, tax_code, tax_amount, withhold, grn_cost, fx_difference, ppv, landed_method)
                    VALUES (:id, :b, :n, :d, :a, :g, :sku, :q, :p, :net, :tc, :tax, :wh, :cost, :fx, :ppv, :landed)
                    """).param("id", Ids.newId()).param("b", id).param("n", r.get("line_no")).param("d", r.get("description"))
                    .param("a", r.get("account")).param("g", r.get("grn_no")).param("sku", r.get("sku")).param("q", r.get("qty"))
                    .param("p", r.get("price")).param("net", r.get("net")).param("tc", r.get("tax_code")).param("tax", r.get("tax"))
                    .param("wh", r.get("withhold")).param("cost", r.get("grn_cost")).param("fx", r.get("fx_difference"))
                    .param("ppv", r.get("ppv")).param("landed", r.get("landed_method"))
                    .update();
        }
        for (Map<String, Object> a : allocations) {
            jdbc.sql("""
                    INSERT INTO payables.landed_cost_allocations (id, bill_id, line_no, grn_no, method, basis, share, txn_amount, base_amount,
                        inventory_account)
                    VALUES (:id, :b, :n, :g, :m, :basis, :share, :txn, :base, :inv)
                    """).param("id", Ids.newId()).param("b", id).param("n", a.get("line_no")).param("g", a.get("grn_no"))
                    .param("m", a.get("method")).param("basis", a.get("basis")).param("share", a.get("share"))
                    .param("txn", a.get("txn_amount")).param("base", a.get("base_amount")).param("inv", a.get("inventory_account")).update();
        }
        for (Map<String, Object> t : taxes.values()) {
            jdbc.sql("INSERT INTO payables.bill_taxes (bill_id, component, rate, amount, input_account) VALUES (:b, :c, :r, :a, :i)")
                    .param("b", id).param("c", t.get("component")).param("r", t.get("rate")).param("a", t.get("amount"))
                    .param("i", t.get("input")).update();
        }
        audit.record(held ? "bill.held" : "bill.created", "bill", id, null, Map.of("billNo", no, "supplierInvoiceNo", in.supplierInvoiceNo(),
                "total", subtotal.add(taxTotal).toPlainString(), "currency", currency, "match", match.status(),
                "hold", held ? match.notes() : ""));
        return id;
    }

    BigDecimal whtRate(String type) {
        return switch (type == null ? "GOODS" : type) {
            case "SERVICES" -> settings.decimal(SettingKey.TAX_WHT_SERVICES_RATE);
            case "WORKS" -> settings.decimal(SettingKey.TAX_WHT_WORKS_RATE);
            default -> settings.decimal(SettingKey.TAX_WHT_GOODS_RATE);
        };
    }

    /**
     * Withholding on a supplier's bill dated {@code on}: none while a valid exemption certificate covers the date (it
     * lapses by itself on expiry); none on imported goods from a non-resident supplier, the non-resident rate on their
     * services and works; otherwise the resident rate for the supplier's type.
     */
    BigDecimal whtRateFor(Map<String, Object> s, LocalDate on) {
        if (exemptOn(s, on)) {
            return BigDecimal.ZERO;
        }
        // The finance manager's rate for this supplier, where its type's rate does not fit.
        if (s.get("wht_rate_override") instanceof BigDecimal own) {
            return own;
        }
        String type = (String) s.get("wht_type");
        if (!Boolean.TRUE.equals(s.get("resident"))) {
            return "GOODS".equals(type) ? BigDecimal.ZERO : settings.decimal(SettingKey.TAX_WHT_NON_RESIDENT_RATE);
        }
        return whtRate(type);
    }

    static boolean exemptOn(Map<String, Object> s, LocalDate on) {
        if (!Boolean.TRUE.equals(s.get("wht_exempt"))) {
            return false;
        }
        Object expires = s.get("wht_exempt_expires_on");
        LocalDate until = expires instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) expires;
        return until == null || !until.isBefore(on);
    }

    record Match(String status, String notes) {
    }

    /**
     * Where a bill line citing a goods-received note goes: a note valued when received was put on goods received not
     * invoiced, which the bill clears; one weighed in without a price goes straight into stock at the bill's price.
     */
    private String grnAccount(String grnNo) {
        return jdbc.sql("SELECT inventory_account FROM payables.goods_received WHERE grn_no = :g AND posted_entry_id IS NULL")
                .param("g", grnNo).query(String.class).optional().orElse(AccountPurpose.GRNI);
    }

    /**
     * Spreads a freight, clearing or haulage line over the receipts it brought in, by their value, weight or quantity.
     * The cost goes into the stock it belongs to (IAS 2); abnormal costs such as demurrage are billed to their own account instead.
     */
    private List<Map<String, Object>> landedCost(int lineNo, String method, List<String> grnNos, BigDecimal net, BigDecimal rate) {
        if (!List.of("VALUE", "WEIGHT", "QUANTITY").contains(method)) {
            throw new BusinessRuleException("LANDED_COST_METHOD", "Spread a landed cost by value, weight or quantity.");
        }
        List<String> grns = grnNos == null ? List.of() : grnNos.stream().map(PayablesService::blank).filter(java.util.Objects::nonNull).distinct().toList();
        if (grns.isEmpty()) {
            throw new BusinessRuleException("LANDED_COST_GRNS", "Choose the receipts this cost brought in.");
        }
        List<Map<String, Object>> out = new ArrayList<>();
        BigDecimal totalBasis = BigDecimal.ZERO;
        for (String grn : grns) {
            Map<String, Object> g = jdbc.sql("SELECT grn_no, base_total, lines::text AS lines, inventory_account, voided_at FROM payables.goods_received WHERE grn_no = :g")
                    .param("g", grn).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("LANDED_COST_GRNS", "There is no goods received note " + grn + "."));
            if (g.get("voided_at") != null) {
                throw new BusinessRuleException("LANDED_COST_GRNS", grn + " was voided.");
            }
            BigDecimal basis = switch (method) {
                case "VALUE" -> (BigDecimal) g.get("base_total");
                case "WEIGHT" -> json.readList((String) g.get("lines")).stream().map(r -> tonnes(grn, r)).reduce(BigDecimal.ZERO, BigDecimal::add);
                default -> json.readList((String) g.get("lines")).stream().map(r -> new BigDecimal(String.valueOf(r.get("quantity"))))
                        .reduce(BigDecimal.ZERO, BigDecimal::add);
            };
            if (basis.signum() <= 0) {
                throw new BusinessRuleException("LANDED_COST_BASIS", grn + " has no " + method.toLowerCase()
                        + ("VALUE".equals(method) ? " (it was weighed in without a price): spread this cost by weight or quantity." : "."));
            }
            Map<String, Object> a = new LinkedHashMap<>();
            a.put("line_no", lineNo);
            a.put("grn_no", grn);
            a.put("method", method);
            a.put("basis", basis);
            a.put("inventory_account", g.get("inventory_account"));
            out.add(a);
            totalBasis = totalBasis.add(basis);
        }
        BigDecimal lineBase = Amounts.money(net.multiply(rate));
        BigDecimal txnLeft = net;
        BigDecimal baseLeft = lineBase;
        for (int i = 0; i < out.size(); i++) {
            Map<String, Object> a = out.get(i);
            BigDecimal share = ((BigDecimal) a.get("basis")).divide(totalBasis, 6, RoundingMode.HALF_UP);
            boolean last = i == out.size() - 1;
            BigDecimal txn = last ? txnLeft : Amounts.money(net.multiply(share));
            BigDecimal base = last ? baseLeft : Amounts.money(lineBase.multiply(share));
            txnLeft = txnLeft.subtract(txn);
            baseLeft = baseLeft.subtract(base);
            a.put("share", share.signum() == 0 ? new BigDecimal("0.000001") : share.min(BigDecimal.ONE));
            a.put("txn_amount", txn);
            a.put("base_amount", base);
        }
        return out;
    }

    private static BigDecimal tonnes(String grn, Map<String, Object> line) {
        String uom = String.valueOf(line.get("uom")).toUpperCase();
        BigDecimal q = new BigDecimal(String.valueOf(line.get("quantity")));
        return switch (uom) {
            case "TONNE", "TONNES", "T", "MT" -> q;
            case "KG" -> q.divide(new BigDecimal("1000"), 6, RoundingMode.HALF_UP);
            default -> throw new BusinessRuleException("LANDED_COST_BASIS", grn + " is counted in " + uom.toLowerCase()
                    + ", not weighed: spread this cost by value or quantity.");
        };
    }

    /**
     * Three-way match. Each line citing a goods-received note must agree with it: the price within the tolerance, and the
     * quantity within what was received less what was returned and what earlier bills already billed. A line from a valued
     * receipt is split into the received cost (which clears goods received not invoiced), the exchange difference since the
     * receipt, and the purchase price variance.
     */
    Match match(List<Map<String, Object>> lines, String poRef, String currency, BigDecimal rate) {
        BigDecimal tolerance = settings.decimal(SettingKey.PAYABLES_PRICE_TOLERANCE).divide(Amounts.HUNDRED, 6, RoundingMode.HALF_UP);
        List<String> notes = new ArrayList<>();
        Map<String, BigDecimal> onThisBill = new LinkedHashMap<>();
        Map<String, BigDecimal> costed = new LinkedHashMap<>();
        for (Map<String, Object> l : lines) {
            if (l.get("grn_no") != null) {
                onThisBill.merge(l.get("grn_no") + "|" + l.get("sku"), (BigDecimal) l.get("qty"), BigDecimal::add);
            }
        }
        Set<String> quantityChecked = new java.util.HashSet<>();
        boolean any = false;
        for (Map<String, Object> l : lines) {
            String grn = (String) l.get("grn_no");
            if (grn == null) {
                continue;
            }
            any = true;
            Map<String, Object> g = jdbc.sql("SELECT id, lines::text AS lines, voided_at, currency, fx_rate, posted_entry_id FROM payables.goods_received WHERE grn_no = :g")
                    .param("g", grn).query().listOfRows().stream().findFirst().orElse(null);
            if (g == null) {
                notes.add(grn + ": goods received note not found");
                continue;
            }
            if (g.get("voided_at") != null) {
                notes.add(grn + ": the weighbridge ticket was voided");
                continue;
            }
            String sku = (String) l.get("sku");
            List<Map<String, Object>> receivedLines = json.readList((String) g.get("lines")).stream()
                    .filter(r -> sku == null || sku.equals(r.get("sku"))).toList();
            if (receivedLines.isEmpty()) {
                notes.add(grn + ": " + sku + " was not on the goods received note");
                continue;
            }
            BigDecimal received = receivedLines.stream().map(r -> new BigDecimal(String.valueOf(r.get("quantity")))).reduce(BigDecimal.ZERO, BigDecimal::add);
            BigDecimal cost = new BigDecimal(String.valueOf(receivedLines.getFirst().get("unitCost")));
            BigDecimal returned = jdbc.sql("""
                    SELECT coalesce(sum(quantity), 0) FROM payables.grn_returns WHERE grn_id = :g AND (CAST(:sku AS text) IS NULL OR sku IS NULL OR sku = :sku)
                    """).param("g", g.get("id")).param("sku", sku).query(BigDecimal.class).single();
            BigDecimal earlier = jdbc.sql("""
                    SELECT coalesce(sum(l.quantity), 0) FROM payables.bill_lines l JOIN payables.bills b ON b.id = l.bill_id
                    WHERE l.grn_no = :g AND (CAST(:sku AS text) IS NULL OR l.sku IS NULL OR l.sku = :sku) AND b.status NOT IN ('REJECTED','VOID')
                    """).param("g", grn).param("sku", sku).query(BigDecimal.class).single();
            String key = grn + "|" + sku;
            BigDecimal available = received.subtract(returned).subtract(earlier);
            BigDecimal billQty = (BigDecimal) l.get("qty");
            BigDecimal billPrice = (BigDecimal) l.get("price");
            if (quantityChecked.add(key) && onThisBill.get(key).compareTo(available) > 0) {
                notes.add(grn + ": billed " + Amounts.quantityText(onThisBill.get(key))
                        + (earlier.signum() > 0 ? " on top of " + Amounts.quantityText(earlier) + " on earlier bills" : "")
                        + " but received " + Amounts.quantityText(received)
                        + (returned.signum() > 0 ? " less " + Amounts.quantityText(returned) + " returned" : ""));
            }
            if (cost.signum() > 0 && billPrice.subtract(cost).abs().divide(cost, 6, RoundingMode.HALF_UP).compareTo(tolerance) > 0) {
                notes.add(grn + ": price " + priceText(billPrice) + " differs from the received cost " + priceText(cost)
                        + " by more than " + Amounts.quantityText(tolerance.multiply(Amounts.HUNDRED)) + "%");
            }
            if (AccountPurpose.GRNI.equals(l.get("account")) && g.get("posted_entry_id") != null) {
                BigDecimal left = available.subtract(costed.getOrDefault(key, BigDecimal.ZERO)).max(BigDecimal.ZERO);
                BigDecimal costQty = billQty.min(left);
                costed.merge(key, costQty, BigDecimal::add);
                BigDecimal grnRate = (BigDecimal) g.get("fx_rate");
                BigDecimal costBase = Amounts.money(costQty.multiply(cost).multiply(grnRate));
                BigDecimal atBillRate = currency.equals(g.get("currency")) ? Amounts.money(costQty.multiply(cost).multiply(rate)) : costBase;
                BigDecimal lineBase = Amounts.money(((BigDecimal) l.get("net")).multiply(rate));
                l.put("grn_cost", costBase);
                l.put("fx_difference", atBillRate.subtract(costBase));
                l.put("ppv", lineBase.subtract(atBillRate));
            }
        }
        if (!any) {
            return new Match(poRef != null ? "NO_GRN" : "NOT_REQUIRED", null);
        }
        return notes.isEmpty() ? new Match("MATCHED", null) : new Match("VARIANCE", String.join("; ", notes));
    }

    /** A unit price as people write it: at least two decimals, no trailing zeros beyond them (52.00, 2.105). */
    static String priceText(BigDecimal p) {
        BigDecimal stripped = p.stripTrailingZeros();
        return stripped.setScale(Math.max(2, stripped.scale()), RoundingMode.UNNECESSARY).toPlainString();
    }

    @Transactional
    public ApprovalsApi.Ticket submitBill(UUID id) {
        Map<String, Object> b = lockBill(id);
        if ("ON_HOLD".equals(b.get("status"))) {
            throw new BusinessRuleException("BILL_ON_HOLD", "This bill is on hold: " + b.get("hold_reason")
                    + ". Record the supplier's credit note, void it for a corrected invoice, or ask the finance manager to release it.");
        }
        if (!"DRAFT".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft bill can be submitted.");
        }
        Optional<String> trucks = waitingForTrucks((String) b.get("po_ref"));
        if (trucks.isPresent()) {
            throw new BusinessRuleException("WAITING_FOR_TRUCKS", trucks.get() + (b.get("waiting_since") != null
                    ? " The bill goes to the finance manager by itself once every truck is in." : " Submit the bill once every truck is in."));
        }
        jdbc.sql("UPDATE payables.bills SET waiting_for_trucks = NULL, waiting_since = NULL WHERE id = :id").param("id", id).update();
        BigDecimal base = Amounts.money(((BigDecimal) b.get("total")).multiply((BigDecimal) b.get("fx_rate")));
        Map<String, Object> credit = credits.waitingFor(id);
        List<Map<String, Object>> files = billFiles(id);
        String documents = files.stream().anyMatch(f -> "INVOICE".equals(f.get("kind"))) ? ". Invoice copy attached"
                : ". No invoice copy attached";
        if (files.stream().anyMatch(f -> !"INVOICE".equals(f.get("kind")))) {
            documents += " (" + files.stream().filter(f -> !"INVOICE".equals(f.get("kind")))
                    .map(f -> String.valueOf(f.get("kind")).toLowerCase().replace('_', ' ')).distinct()
                    .collect(java.util.stream.Collectors.joining(", ")) + " too)";
        }
        String warnings = supplierChecks(supplier((UUID) b.get("supplier_id")), clock.today()).stream()
                .filter(c -> "warning".equals(c.get("level"))).map(c -> String.valueOf(c.get("message")))
                .collect(java.util.stream.Collectors.joining(" "));
        jdbc.sql("UPDATE payables.bills SET status = 'PENDING_APPROVAL' WHERE id = :id").param("id", id).update();
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.SUPPLIER_BILL, "bill", id,
                b.get("bill_no") + " · " + b.get("supplier_invoice_no"), base,
                "Supplier bill " + b.get("supplier_invoice_no") + " from " + b.get("supplier_name") + " (" + b.get("currency") + " "
                        + b.get("total") + ")" + ("VARIANCE".equals(b.get("match_status")) ? ". Match variance: " + b.get("match_notes") : "")
                        + (b.get("release_kind") != null ? ". Released from hold by " + b.get("released_name") + " ("
                        + ("PO_AMENDMENT".equals(b.get("release_kind")) ? "PO amendment " : "credit note ") + b.get("release_ref") + ")" : "")
                        + (credit != null ? ". The supplier's credit note " + credit.get("supplier_credit_ref") + " for " + b.get("currency") + " "
                        + credit.get("total") + " posts with it" : "") + documents
                        + (warnings.isEmpty() ? "" : ". Supplier: " + warnings),
                Map.of("billNo", String.valueOf(b.get("bill_no")))));
        jdbc.sql("UPDATE payables.bills SET approval_request_id = :r WHERE id = :id").param("r", t.id()).param("id", id).update();
        return t;
    }

    /* ---------------------------------------------------------------- a held bill */

    /** The supplier sends a corrected invoice: this one is voided and the corrected one entered in its place. */
    @Transactional
    public Map<String, Object> voidBill(UUID id, String reason) {
        Map<String, Object> b = lockBill(id);
        if (!List.of("ON_HOLD", "DRAFT").contains(b.get("status"))) {
            throw new BusinessRuleException("NOT_VOIDABLE", "Only a held or draft bill can be voided. A posted bill is corrected by the supplier's credit note.");
        }
        if (reason == null || reason.trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the bill is voided, for example the corrected invoice's number.");
        }
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("UPDATE payables.bills SET status = 'VOID', void_reason = :r, voided_name = :n, voided_at = now() WHERE id = :id")
                .param("r", reason.trim()).param("n", u.label()).param("id", id).update();
        credits.cancelWaiting(id, "The bill was voided");
        audit.record("bill.voided", "bill", id, Map.of("status", b.get("status")), Map.of("status", "VOID", "reason", reason.trim()));
        return bill(id);
    }

    /**
     * The supplier credits the difference: the held bill goes back to draft, and the credit note posts against it the moment
     * the bill is approved, so only the agreed amount is ever owed.
     */
    @Transactional
    public Map<String, Object> releaseWithCreditNote(UUID id, SupplierCredits.CreditInput in) {
        Map<String, Object> b = lockBill(id);
        if (!"ON_HOLD".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_ON_HOLD", "This bill is not on hold.");
        }
        Map<String, Object> note = credits.waitForBill(b, in);
        release(id, b, "CREDIT_NOTE", (String) note.get("supplier_credit_ref"), in.reason());
        return bill(id);
    }

    /** The finance manager accepts the difference because the purchase order was amended (or the price was agreed). */
    @Transactional
    public Map<String, Object> releaseHold(UUID id, ReleaseInput in) {
        Map<String, Object> b = lockBill(id);
        if (!"ON_HOLD".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_ON_HOLD", "This bill is not on hold.");
        }
        if (blank(in.poAmendmentRef()) == null) {
            throw new BusinessRuleException("PO_AMENDMENT_REQUIRED", "Enter the PO amendment that covers the difference.");
        }
        if (in.note() == null || in.note().trim().length() < 3) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the difference is accepted.");
        }
        release(id, b, "PO_AMENDMENT", in.poAmendmentRef().trim(), in.note().trim());
        return bill(id);
    }

    private void release(UUID id, Map<String, Object> b, String kind, String ref, String note) {
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE payables.bills SET status = 'DRAFT', release_kind = :k, release_ref = :ref, release_note = :note,
                  released_by = :by, released_name = :name, released_at = now() WHERE id = :id
                """).param("k", kind).param("ref", ref).param("note", note).param("by", u.id()).param("name", u.label())
                .param("id", id).update();
        audit.record("bill.released", "bill", id, Map.of("status", "ON_HOLD", "hold", String.valueOf(b.get("hold_reason"))),
                Map.of("status", "DRAFT", "kind", kind, "ref", ref, "note", String.valueOf(note)));
    }

    /** On approval: Dr expense / inventory / GRNI and input taxes, Cr trade payables (all in cedis at the bill's rate). */
    void postBill(ApprovalHandler.Decision d) {
        UUID id = d.subjectId();
        Map<String, Object> b = lockBill(id);
        if (!"PENDING_APPROVAL".equals(b.get("status"))) {
            throw new BusinessRuleException("NOT_PENDING", "This bill is not waiting for approval.");
        }
        Optional<String> trucks = waitingForTrucks((String) b.get("po_ref"));
        if (trucks.isPresent()) {
            noteTrucks(id, (String) b.get("po_ref"));
            throw new BusinessRuleException("WAITING_FOR_TRUCKS", trucks.get() + " Approve the bill once every truck is in.");
        }
        postToLedger(id, b, d.decidedBy().label());
    }

    /**
     * Dr each line's account (a landed cost into the stock it was spread over; a valued receipt's cost to goods received
     * not invoiced, with the exchange difference since the receipt to FX and the price difference to purchase price
     * variance) and the input taxes; Cr trade payables. A supplier credit note waiting for this bill posts with it.
     */
    private void postToLedger(UUID id, Map<String, Object> b, String approvedName) {
        BigDecimal rate = (BigDecimal) b.get("fx_rate");
        String currency = (String) b.get("currency");
        UUID supplierId = (UUID) b.get("supplier_id");
        LocalDate date = ((java.sql.Date) b.get("bill_date")).toLocalDate();
        if ("CLOSED".equals(ledger.periodStatus(date))) {
            date = clock.today();
        }
        JournalRequest.Builder j = JournalRequest.on(date).source("bill", id, (String) b.get("bill_no"))
                .memo("Supplier bill " + b.get("bill_no") + " · " + b.get("supplier_name") + " " + b.get("supplier_invoice_no"));
        Map<String, BigDecimal> base = new LinkedHashMap<>();
        Map<String, BigDecimal> txn = new LinkedHashMap<>();
        BigDecimal fx = Amounts.ZERO;
        BigDecimal ppv = Amounts.ZERO;
        for (Map<String, Object> l : jdbc.sql("""
                SELECT line_no, account_code, net_amount, grn_cost, fx_difference, ppv, landed_method FROM payables.bill_lines
                WHERE bill_id = :b ORDER BY line_no
                """).param("b", id).query().listOfRows()) {
            BigDecimal net = (BigDecimal) l.get("net_amount");
            if (l.get("landed_method") != null) {
                for (Map<String, Object> a : jdbc.sql("""
                        SELECT id, grn_no, inventory_account, base_amount, txn_amount FROM payables.landed_cost_allocations WHERE bill_id = :b AND line_no = :n
                        """).param("b", id).param("n", l.get("line_no")).query().listOfRows()) {
                    BigDecimal share = landedPosting.stockShare((String) a.get("grn_no"));
                    BigDecimal stock = Amounts.money(((BigDecimal) a.get("base_amount")).multiply(share));
                    BigDecimal consumed = ((BigDecimal) a.get("base_amount")).subtract(stock);
                    BigDecimal stockTxn = Amounts.money(((BigDecimal) a.get("txn_amount")).multiply(share));
                    base.merge((String) a.get("inventory_account"), stock, BigDecimal::add);
                    txn.merge((String) a.get("inventory_account"), stockTxn, BigDecimal::add);
                    base.merge(AccountPurpose.COST_OF_SALES, consumed, BigDecimal::add);
                    txn.merge(AccountPurpose.COST_OF_SALES, ((BigDecimal) a.get("txn_amount")).subtract(stockTxn), BigDecimal::add);
                    jdbc.sql("UPDATE payables.landed_cost_allocations SET on_hand_share = :s, to_stock = :stock, to_cost_of_sales = :cost WHERE id = :id")
                            .param("s", share).param("stock", stock).param("cost", consumed).param("id", a.get("id")).update();
                }
            } else if (l.get("grn_cost") != null) {
                base.merge((String) l.get("account_code"), (BigDecimal) l.get("grn_cost"), BigDecimal::add);
                fx = fx.add((BigDecimal) l.get("fx_difference"));
                ppv = ppv.add((BigDecimal) l.get("ppv"));
            } else {
                base.merge((String) l.get("account_code"), Amounts.money(net.multiply(rate)), BigDecimal::add);
                txn.merge((String) l.get("account_code"), net, BigDecimal::add);
            }
        }
        BigDecimal debits = Amounts.ZERO;
        for (Map.Entry<String, BigDecimal> e : base.entrySet()) {
            if (e.getValue().signum() == 0) {
                continue;
            }
            j.debit(e.getKey(), e.getValue()).supplier(supplierId);
            if (txn.containsKey(e.getKey())) {
                j.foreign(currency, txn.get(e.getKey()), rate);
            }
            debits = debits.add(e.getValue());
        }
        if (fx.signum() > 0) {
            j.debit(AccountPurpose.FX_LOSS, fx).lineMemo("Exchange difference since the goods were received");
        } else if (fx.signum() < 0) {
            j.credit(AccountPurpose.FX_GAIN, fx.negate()).lineMemo("Exchange difference since the goods were received");
        }
        if (ppv.signum() != 0) {
            j.signed(AccountPurpose.PPV, ppv).supplier(supplierId).lineMemo("Bill price against the received cost");
        }
        debits = debits.add(fx).add(ppv);
        for (Map<String, Object> t : jdbc.sql("SELECT input_account, amount FROM payables.bill_taxes WHERE bill_id = :b")
                .param("b", id).query().listOfRows()) {
            BigDecimal tb = Amounts.money(((BigDecimal) t.get("amount")).multiply(rate));
            if (tb.signum() == 0) {
                continue;
            }
            j.debit((String) t.get("input_account"), tb);
            debits = debits.add(tb);
        }
        j.credit(AccountPurpose.PAYABLES, debits).supplier(supplierId).foreign(currency, (BigDecimal) b.get("total"), rate);
        LedgerApi.PostedEntry e = ledger.post(j.build());
        jdbc.sql("UPDATE payables.bills SET status = 'POSTED', posted_entry_id = :e, approved_name = :n, approved_at = now() WHERE id = :id")
                .param("e", e.id()).param("n", approvedName).param("id", id).update();
        audit.record("bill.posted", "bill", id, Map.of("status", b.get("status")), Map.of("status", "POSTED", "entryNo", e.entryNo()));
        credits.postWaiting(id, approvedName);
    }

    void rejectBill(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.bills SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
        credits.cancelWaiting(d.subjectId(), "The bill was rejected");
    }

    Map<String, Object> lockBill(UUID id) {
        jdbc.sql("SELECT id FROM payables.bills WHERE id = :id FOR UPDATE").param("id", id).query(UUID.class).optional()
                .orElseThrow(() -> NotFoundException.of("Bill", id));
        return jdbc.sql("""
                SELECT b.*, s.name AS supplier_name FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id
                """).param("id", id).query().singleRow();
    }

    /* ================================================================ payment runs */

    @Transactional
    public UUID createRun(RunInput in) {
        LocalDate runDate = in.runDate() != null ? in.runDate() : clock.today();
        List<Map<String, Object>> bills = in.billIds() != null && !in.billIds().isEmpty()
                ? jdbc.sql("SELECT * FROM payables.bills WHERE id IN (:ids) AND status IN ('POSTED','PART_PAID') FOR UPDATE")
                .param("ids", in.billIds()).query().listOfRows()
                : jdbc.sql("SELECT * FROM payables.bills WHERE status IN ('POSTED','PART_PAID') AND due_date <= :d FOR UPDATE")
                .param("d", in.dueBy() != null ? in.dueBy() : runDate).query().listOfRows();
        // Not a bill already in an open run, nor one with a supplier credit note waiting for approval (it would change what is owed).
        bills.removeIf(b -> ((BigDecimal) b.get("total")).subtract((BigDecimal) b.get("paid_total")).subtract((BigDecimal) b.get("credited_total")).signum() <= 0
                || inOpenRun((UUID) b.get("id")) || jdbc.sql("""
                SELECT count(*) FROM payables.debit_notes WHERE bill_id = :b AND status = 'PENDING_APPROVAL'
                """).param("b", b.get("id")).query(Long.class).single() > 0);
        // Nor a bill whose purchase order still has a truck to come in, offload or confirm.
        List<String> waiting = new ArrayList<>();
        bills.removeIf(b -> {
            Optional<String> trucks = waitingForTrucks((String) b.get("po_ref"));
            trucks.ifPresent(t -> waiting.add(b.get("bill_no") + ": " + t));
            return trucks.isPresent();
        });
        if (in.billIds() != null && !in.billIds().isEmpty() && !waiting.isEmpty()) {
            throw new BusinessRuleException("WAITING_FOR_TRUCKS", String.join(" ", waiting));
        }
        if (in.billIds() != null && !in.billIds().isEmpty() && bills.size() != new java.util.HashSet<>(in.billIds()).size()) {
            throw new BusinessRuleException("BILLS_UNAVAILABLE", "Some selected bills are settled, awaiting a credit note, or reserved in another run. Refresh the list and review your selection.");
        }
        if (bills.isEmpty()) {
            throw new BusinessRuleException("NOTHING_DUE", "No approved bills are due for payment.");
        }
        UUID id = Ids.newId();
        String no = numbers.next("PR", runDate.getYear());
        CurrentUser u = CurrentUserProvider.current();
        jdbc.sql("""
                INSERT INTO payables.payment_runs (id, run_no, run_date, status, created_by, created_name)
                VALUES (:id, :no, :d, 'DRAFT', :by, :name)
                """).param("id", id).param("no", no).param("d", runDate).param("by", u.id()).param("name", u.label()).update();
        BigDecimal gross = Amounts.ZERO;
        BigDecimal wht = Amounts.ZERO;
        for (Map<String, Object> b : bills) {
            BigDecimal remaining = ((BigDecimal) b.get("total")).subtract((BigDecimal) b.get("paid_total")).subtract((BigDecimal) b.get("credited_total"));
            if (remaining.signum() <= 0) {
                continue;
            }
            BigDecimal whtDue = ((BigDecimal) b.get("wht_amount")).subtract((BigDecimal) b.get("wht_withheld"));
            BigDecimal base = Amounts.money(remaining.multiply((BigDecimal) b.get("fx_rate")));
            jdbc.sql("""
                    INSERT INTO payables.payment_run_items (id, run_id, bill_id, supplier_id, currency, amount, wht_amount, net_amount, status)
                    VALUES (:id, :r, :b, :s, :cur, :amt, :wht, :net, 'PENDING')
                    """).param("id", Ids.newId()).param("r", id).param("b", b.get("id")).param("s", b.get("supplier_id"))
                    .param("cur", b.get("currency")).param("amt", remaining).param("wht", whtDue).param("net", remaining.subtract(whtDue))
                    .update();
            gross = gross.add(base);
            wht = wht.add(Amounts.money(whtDue.multiply((BigDecimal) b.get("fx_rate"))));
        }
        jdbc.sql("UPDATE payables.payment_runs SET total = :g, wht_total = :w, net_total = :n WHERE id = :id")
                .param("g", gross).param("w", wht).param("n", gross.subtract(wht)).param("id", id).update();
        audit.record("payment_run.created", "payment_run", id, null, Map.of("runNo", no, "bills", bills.size(), "net", gross.subtract(wht).toPlainString()));
        vouchers.open(id);
        return id;
    }

    /** A bill with a payment still pending in a run that is not finished. */
    boolean inOpenRun(UUID billId) {
        return jdbc.sql("""
                SELECT count(*) FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id
                WHERE i.bill_id = :b AND i.status = 'PENDING' AND r.status NOT IN ('REJECTED','COMPLETED','CANCELLED')
                """).param("b", billId).query(Long.class).single() > 0;
    }

    @Transactional
    public Map<String, Object> cancelDraftRun(UUID id, String reason) {
        String why = blank(reason);
        if (why == null || why.length() > 500) {
            throw new BusinessRuleException("REASON_REQUIRED", "Give a cancellation reason of up to 500 characters.");
        }
        Map<String, Object> r = jdbc.sql("SELECT status FROM payables.payment_runs WHERE id = :id FOR UPDATE").param("id", id)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Payment run", id));
        if (!"DRAFT".equals(r.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft payment run can be cancelled. Withdraw a pending approval through Approvals.");
        }
        jdbc.sql("UPDATE payables.payment_runs SET status = 'CANCELLED', cancellation_reason = :why WHERE id = :id")
                .param("why", why).param("id", id).update();
        audit.record("payment_run.cancelled", "payment_run", id, Map.of("status", "DRAFT"), Map.of("status", "CANCELLED", "reason", why));
        return run(id);
    }

    @Transactional
    public ApprovalsApi.Ticket submitRun(UUID id) {
        Map<String, Object> r = jdbc.sql("SELECT * FROM payables.payment_runs WHERE id = :id FOR UPDATE").param("id", id)
                .query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Payment run", id));
        if (!"DRAFT".equals(r.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft payment run can be submitted.");
        }
        List<String> waiting = new ArrayList<>();
        for (Map<String, Object> b : jdbc.sql("""
                SELECT b.bill_no, b.po_ref FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :r AND i.status = 'PENDING' AND b.po_ref IS NOT NULL
                """).param("r", id).query().listOfRows()) {
            waitingForTrucks((String) b.get("po_ref")).ifPresent(t -> waiting.add(b.get("bill_no") + ": " + t));
        }
        if (!waiting.isEmpty()) {
            throw new BusinessRuleException("WAITING_FOR_TRUCKS", String.join(" ", waiting) + " Take the bill out of the run, or wait until every truck is in.");
        }
        jdbc.sql("UPDATE payables.payment_runs SET status = 'PENDING_APPROVAL' WHERE id = :id").param("id", id).update();
        ApprovalsApi.Ticket t = approvals.submit(ApprovalsApi.Submission.of(ActionTypes.PAYMENT_RUN, "payment_run", id,
                (String) r.get("run_no"), (BigDecimal) r.get("net_total"),
                "Pay suppliers: run " + r.get("run_no") + ", GHS " + r.get("net_total") + " net of GHS " + r.get("wht_total") + " withholding tax"
                        + runWarnings(id).stream().map(w -> ". " + w.get("message")).collect(java.util.stream.Collectors.joining()),
                Map.of("runNo", String.valueOf(r.get("run_no")))));
        jdbc.sql("UPDATE payables.payment_runs SET approval_request_id = :a WHERE id = :id").param("a", t.id()).param("id", id).update();
        return t;
    }

    void approveRun(ApprovalHandler.Decision d) {
        UUID id = d.subjectId();
        List<String> signers = approvals.signers(d.requestId());
        jdbc.sql("UPDATE payables.payment_runs SET status = 'APPROVED', approved_name = :n, approved_at = now() WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("n", signers.isEmpty() ? d.decidedBy().label() : String.join(" and ", signers)).param("id", id).update();
        String runNo = jdbc.sql("SELECT run_no FROM payables.payment_runs WHERE id = :id").param("id", id).query(String.class).single();
        for (Map<String, Object> i : jdbc.sql("""
                SELECT i.id, i.supplier_id, s.name, s.bank_name, s.bank_account, s.momo_number, b.bill_no, b.supplier_invoice_no,
                       i.currency, i.net_amount
                FROM payables.payment_run_items i JOIN payables.suppliers s ON s.id = i.supplier_id JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :r
                """).param("r", id).query().listOfRows()) {
            events.publishEvent(new PayoutRequested(Ids.newId(), (UUID) i.get("id"), runNo, (UUID) i.get("supplier_id"),
                    (String) i.get("name"), (String) i.get("bill_no"), (String) i.get("supplier_invoice_no"), (String) i.get("currency"),
                    (BigDecimal) i.get("net_amount"), (String) i.get("bank_name"), (String) i.get("bank_account"),
                    (String) i.get("momo_number"), clock.now()));
        }
        audit.record("payment_run.approved", "payment_run", id, Map.of("status", "PENDING_APPROVAL"), Map.of("status", "APPROVED"));
    }

    void rejectRun(ApprovalHandler.Decision d) {
        jdbc.sql("UPDATE payables.payment_runs SET status = 'REJECTED' WHERE id = :id AND status = 'PENDING_APPROVAL'")
                .param("id", d.subjectId()).update();
    }

    /**
     * A payment made: Dr trade payables (at the bill's rate), Cr bank (net, at today's rate), Cr WHT payable,
     * and the exchange difference to FX gains or losses.
     */
    @Override
    @Transactional
    public void confirmPayout(UUID itemId, String payoutRef, OffsetDateTime paidAt) {
        Map<String, Object> i = jdbc.sql("""
                SELECT i.*, b.fx_rate AS bill_rate, b.bill_no, b.total AS bill_total, b.paid_total, b.wht_withheld, r.status AS run_status,
                       r.run_no, s.name AS supplier_name
                FROM payables.payment_run_items i JOIN payables.bills b ON b.id = i.bill_id
                JOIN payables.payment_runs r ON r.id = i.run_id JOIN payables.suppliers s ON s.id = i.supplier_id
                WHERE i.id = :id FOR UPDATE OF i
                """).param("id", itemId).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Payment run item", itemId));
        if ("PAID".equals(i.get("status"))) {
            return;
        }
        if (!List.of("APPROVED", "PROCESSING").contains(i.get("run_status"))) {
            throw new BusinessRuleException("RUN_NOT_APPROVED", "The payment run has not been approved.");
        }
        LocalDate date = paidAt != null ? paidAt.atZoneSameInstant(clock.zone()).toLocalDate() : clock.today();
        String currency = (String) i.get("currency");
        BigDecimal payRate = ledger.fxRate(currency, date);
        BigDecimal billRate = (BigDecimal) i.get("bill_rate");
        BigDecimal amount = (BigDecimal) i.get("amount");
        BigDecimal wht = (BigDecimal) i.get("wht_amount");
        BigDecimal net = (BigDecimal) i.get("net_amount");
        BigDecimal apBase = Amounts.money(amount.multiply(billRate));
        BigDecimal bankBase = Amounts.money(net.multiply(payRate));
        BigDecimal whtBase = Amounts.money(wht.multiply(payRate));
        BigDecimal diff = apBase.subtract(bankBase).subtract(whtBase);
        UUID supplierId = (UUID) i.get("supplier_id");
        JournalRequest.Builder j = JournalRequest.on(date).source("supplier_payment", itemId, (String) i.get("bill_no"))
                .memo("Payment " + i.get("run_no") + " · " + i.get("supplier_name") + " · " + i.get("bill_no") + (payoutRef != null ? " · " + payoutRef : ""))
                .debit(AccountPurpose.PAYABLES, apBase).supplier(supplierId).foreign(currency, amount, billRate)
                .credit(properties.baseCurrency().equals(currency) ? AccountPurpose.BANK : AccountPurpose.BANK_USD, bankBase).foreign(currency, net, payRate)
                .credit(AccountPurpose.WHT_PAYABLE, whtBase).supplier(supplierId);
        if (diff.signum() > 0) {
            j.credit(AccountPurpose.FX_GAIN, diff);
        } else if (diff.signum() < 0) {
            j.debit(AccountPurpose.FX_LOSS, diff.negate());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        CurrentUser payer = CurrentUserProvider.current();
        jdbc.sql("""
                UPDATE payables.payment_run_items SET status = 'PAID', payout_ref = :ref, paid_at = :at, paid_entry_id = :e, payment_fx_rate = :rate,
                    paid_by = :by, paid_name = :byName
                WHERE id = :id
                """).param("ref", payoutRef).param("at", paidAt != null ? paidAt : clock.now()).param("e", e.id()).param("rate", payRate)
                .param("by", payer.id()).param("byName", payer.label()).param("id", itemId).update();
        BigDecimal newPaid = ((BigDecimal) i.get("paid_total")).add(amount);
        jdbc.sql("""
                UPDATE payables.bills SET paid_total = :p, wht_withheld = wht_withheld + :w,
                  status = CASE WHEN :p + credited_total >= total THEN 'PAID' ELSE 'PART_PAID' END WHERE id = :b
                """).param("p", newPaid).param("w", wht).param("b", i.get("bill_id")).update();
        jdbc.sql("""
                UPDATE payables.payment_runs r SET status = CASE WHEN NOT EXISTS (SELECT 1 FROM payables.payment_run_items x
                    WHERE x.run_id = r.id AND x.status <> 'PAID') THEN 'COMPLETED' ELSE 'PROCESSING' END WHERE r.id = :r
                """).param("r", i.get("run_id")).update();
        audit.record("supplier.paid", "bill", i.get("bill_id"), null, Map.of("runNo", String.valueOf(i.get("run_no")),
                "net", net.toPlainString(), "wht", wht.toPlainString(), "entryNo", e.entryNo()));
        events.publishEvent(new PayablesApi.SupplierPaymentMade(Ids.newId(), "PAYMENT", itemId, currency));
    }

    /* ================================================================ revaluation */

    /** Restates open foreign-currency bills at the rate on {@code asAt}; the adjustment reverses the next day. */
    @Transactional
    public Map<String, Object> revalue(LocalDate asAt) {
        List<Map<String, Object>> bills = jdbc.sql("""
                SELECT id, bill_no, supplier_id, currency, fx_rate, total - paid_total - credited_total AS open FROM payables.bills
                WHERE status IN ('POSTED','PART_PAID') AND currency <> :base AND total - paid_total - credited_total > 0
                """).param("base", properties.baseCurrency()).query().listOfRows();
        BigDecimal net = Amounts.ZERO;
        JournalRequest.Builder j = JournalRequest.on(asAt).source("fx_revaluation", null, "REVAL-" + asAt).memo("Revaluation of foreign-currency payables at " + asAt);
        int count = 0;
        for (Map<String, Object> b : bills) {
            BigDecimal open = (BigDecimal) b.get("open");
            BigDecimal carried = Amounts.money(open.multiply((BigDecimal) b.get("fx_rate")));
            BigDecimal current = Amounts.money(open.multiply(ledger.fxRate((String) b.get("currency"), asAt)));
            BigDecimal diff = current.subtract(carried);
            if (diff.signum() == 0) {
                continue;
            }
            j.signed(AccountPurpose.PAYABLES, diff.negate()).supplier((UUID) b.get("supplier_id")).lineMemo((String) b.get("bill_no"));
            net = net.add(diff);
            count++;
        }
        if (count == 0) {
            return Map.of("bills", 0, "adjustment", Amounts.ZERO);
        }
        if (net.signum() > 0) {
            j.debit(AccountPurpose.FX_LOSS, net);
        } else {
            j.credit(AccountPurpose.FX_GAIN, net.negate());
        }
        LedgerApi.PostedEntry e = ledger.post(j.build());
        LedgerApi.PostedEntry rev = ledger.reverse(e.id(), asAt.plusDays(1), "Reversal of revaluation at " + asAt);
        audit.record("payables.revalued", "fx_revaluation", e.id(), null, Map.of("asAt", asAt.toString(), "bills", count,
                "adjustment", net.toPlainString(), "entryNo", e.entryNo(), "reversalNo", rev.entryNo()));
        return Map.of("bills", count, "adjustment", net, "entryNo", e.entryNo(), "reversalNo", rev.entryNo());
    }

    /* ================================================================ reads */

    public List<Map<String, Object>> bills(String status, UUID supplierId, Boolean due) {
        return jdbc.sql("""
                SELECT b.id, b.bill_no, b.supplier_invoice_no, b.supplier_id, s.name AS supplier_name, b.bill_date, b.due_date,
                       b.currency, b.fx_rate, b.subtotal, b.tax_total, b.total, b.wht_amount, b.paid_total, b.credited_total,
                       CASE WHEN b.status IN ('VOID','REJECTED') THEN 0 ELSE b.total - b.paid_total - b.credited_total END AS balance,
                       EXISTS (SELECT 1 FROM payables.payment_run_items ri JOIN payables.payment_runs pr ON pr.id = ri.run_id
                               WHERE ri.bill_id = b.id AND ri.status = 'PENDING' AND pr.status NOT IN ('REJECTED','COMPLETED','CANCELLED')) AS in_open_run,
                       EXISTS (SELECT 1 FROM payables.debit_notes dn WHERE dn.bill_id = b.id AND dn.status = 'PENDING_APPROVAL') AS credit_pending,
                       round(b.total * b.fx_rate, 2) AS base_total, b.status, b.match_status, b.match_notes, b.po_ref, b.hold_reason, b.held_at,
                       b.waiting_for_trucks, b.waiting_since, b.approval_request_id, b.created_name, b.created_at,
                       CASE WHEN b.status IN ('POSTED','PART_PAID') AND b.due_date < :today THEN :today - b.due_date ELSE 0 END AS days_overdue,
                       CASE WHEN b.status = 'ON_HOLD' THEN :today - (b.held_at AT TIME ZONE 'Africa/Accra')::date END AS days_on_hold
                FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id
                WHERE (CAST(:st AS text) IS NULL OR b.status = :st) AND (CAST(:s AS uuid) IS NULL OR b.supplier_id = :s)
                  AND (NOT :due OR (b.status IN ('POSTED','PART_PAID') AND b.due_date <= :today + 7))
                ORDER BY b.created_at DESC, b.id DESC LIMIT 300
                """).param("today", clock.today()).param("st", status).param("s", supplierId)
                .param("due", Boolean.TRUE.equals(due)).query().listOfRows();
    }

    public Map<String, Object> bill(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>(lockFree(id));
        out.put("lines", jdbc.sql("SELECT * FROM payables.bill_lines WHERE bill_id = :id ORDER BY line_no").param("id", id).query().listOfRows());
        out.put("taxes", jdbc.sql("SELECT * FROM payables.bill_taxes WHERE bill_id = :id").param("id", id).query().listOfRows());
        out.put("payments", jdbc.sql("""
                SELECT i.id, r.id AS run_id, r.run_no, r.status AS run_status, r.run_date, i.amount, i.wht_amount, i.net_amount, i.status, i.payout_ref, i.paid_at
                FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id WHERE i.bill_id = :id ORDER BY r.created_at DESC, r.id DESC
                """).param("id", id).query().listOfRows());
        out.put("landed", jdbc.sql("""
                SELECT a.line_no, a.grn_no, a.method, a.basis, a.share, a.txn_amount, a.base_amount, a.inventory_account, a.on_hand_share, a.to_stock, a.to_cost_of_sales, s.name AS goods_supplier
                FROM payables.landed_cost_allocations a JOIN payables.goods_received g ON g.grn_no = a.grn_no
                JOIN payables.suppliers s ON s.id = g.supplier_id WHERE a.bill_id = :id ORDER BY a.line_no, a.grn_no
                """).param("id", id).query().listOfRows());
        out.put("debit_notes", credits.notesFor(id));
        out.put("advance_applications", credits.applicationsFor(id));
        out.put("advances_available", credits.openAdvances((UUID) out.get("supplier_id"), (String) out.get("currency")));
        out.put("in_open_run", inOpenRun(id));
        out.put("wht_still_due", ((BigDecimal) out.get("wht_amount")).subtract((BigDecimal) out.get("wht_withheld")));
        out.put("files", billFiles(id));
        out.put("supplier_checks", supplierChecks(supplier((UUID) out.get("supplier_id")), clock.today()));
        return out;
    }

    private Map<String, Object> lockFree(UUID id) {
        return jdbc.sql("SELECT b.*, s.name AS supplier_name FROM payables.bills b JOIN payables.suppliers s ON s.id = b.supplier_id WHERE b.id = :id")
                .param("id", id).query().listOfRows().stream().findFirst().orElseThrow(() -> NotFoundException.of("Bill", id));
    }

    public List<Map<String, Object>> runs() {
        return jdbc.sql("""
                SELECT r.*, (SELECT count(*) FROM payables.payment_run_items i WHERE i.run_id = r.id) AS items,
                       (SELECT count(*) FROM payables.payment_run_items i WHERE i.run_id = r.id AND i.status = 'PAID') AS paid_items
                FROM payables.payment_runs r ORDER BY r.created_at DESC, r.id DESC LIMIT 100
                """).query().listOfRows();
    }

    public List<Map<String, Object>> runWarnings(UUID id) {
        return jdbc.sql("""
                SELECT a.supplier_id, s.name AS supplier_name, a.currency, sum(a.amount - a.applied_total) AS amount
                FROM payables.advances a JOIN payables.suppliers s ON s.id = a.supplier_id
                WHERE a.status = 'PAID' AND a.amount > a.applied_total AND EXISTS (
                    SELECT 1 FROM payables.payment_run_items i WHERE i.run_id = :id AND i.supplier_id = a.supplier_id AND i.currency = a.currency)
                GROUP BY a.supplier_id, s.name, a.currency ORDER BY s.name, a.currency
                """).param("id", id).query().listOfRows().stream().map(r -> {
                    Map<String, Object> w = new LinkedHashMap<>(r);
                    w.put("code", "UNAPPLIED_ADVANCE");
                    w.put("message", r.get("supplier_name") + " has " + r.get("currency") + " " + r.get("amount")
                            + " in paid advances still to apply. Review before paying this run.");
                    return w;
                }).toList();
    }

    public Map<String, Object> run(UUID id) {
        Map<String, Object> r = jdbc.sql("SELECT * FROM payables.payment_runs WHERE id = :id").param("id", id).query().listOfRows()
                .stream().findFirst().orElseThrow(() -> NotFoundException.of("Payment run", id));
        Map<String, Object> out = new LinkedHashMap<>(r);
        out.put("warnings", runWarnings(id));
        out.put("items", jdbc.sql("""
                SELECT i.*, s.name AS supplier_name, b.bill_no, b.supplier_invoice_no, b.due_date
                FROM payables.payment_run_items i JOIN payables.suppliers s ON s.id = i.supplier_id JOIN payables.bills b ON b.id = i.bill_id
                WHERE i.run_id = :id ORDER BY s.name
                """).param("id", id).query().listOfRows());
        return out;
    }

    /* ================================================================ types and handlers */

    @Override
    @Transactional
    public UUID addOperationsSupplier(SupplierProfile p) {
        if (!SUPPLIER_CATEGORIES.contains(p.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Choose the supplier's category.");
        }
        Map<String, Object> created = saveSupplier(null, new SupplierInput(p.name(), p.tin(), p.category(), null, null, null, null, p.email(), p.phone(),
                p.address(), null, null, null, null, null, null));
        return (UUID) created.get("id");
    }

    @Override
    @Transactional
    public void updateSupplierProfile(UUID supplierId, SupplierProfile p) {
        if (!SUPPLIER_CATEGORIES.contains(String.valueOf(supplier(supplierId).get("category"))) || !SUPPLIER_CATEGORIES.contains(p.category())) {
            throw new BusinessRuleException("BAD_CATEGORY", "Choose the supplier's category.");
        }
        saveSupplier(supplierId, new SupplierInput(p.name(), p.tin(), p.category(), null, null, null, null, p.email(), p.phone(), p.address(), null, null,
                null, null, null, null));
    }

    @Override
    @Transactional
    public void setSupplierStatus(UUID supplierId, String status) {
        supplier(supplierId);
        saveSupplier(supplierId, new SupplierInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null, null, status));
    }

    @Override
    @Transactional
    public PurchaseBill billPurchase(PurchaseInvoice in) {
        UUID id = createBill(new BillInput(in.supplierId(), in.supplierInvoiceNo(), in.invoiceDate(), in.dueDate(), in.currency(), in.fxRate(),
                in.poRef(), in.matchNote(), in.lines().stream().map(l -> new BillLine(l.description(), l.accountCode(), l.grnNo(), l.sku(),
                        l.quantity(), l.unitPrice(), null)).toList()));
        jdbc.sql("UPDATE payables.bills SET match_status = 'MATCHED', match_notes = :n WHERE id = :id AND match_status IN ('NO_GRN', 'NOT_REQUIRED')")
                .param("n", in.matchNote()).param("id", id).update();
        Map<String, Object> draft = lockBill(id);
        if ("ON_HOLD".equals(draft.get("status"))) {
            // Payables found a difference Procurement's own match let through: the bill waits for finance to resolve it.
        } else if (!"DRAFT".equals(draft.get("status"))) {
            throw new BusinessRuleException("NOT_DRAFT", "Only a draft bill can be posted.");
        } else if (waitingForTrucks(in.poRef()).isPresent()) {
            // Several trucks on the order: Finance doesn't act on it until every one is offloaded and confirmed.
            parkForTrucks(id, waitingForTrucks(in.poRef()).get());
        } else {
            // Every supplier invoice waits for the finance manager, matched in Procurement or not: approval posts it.
            submitBill(id);
        }
        Map<String, Object> b = jdbc.sql("SELECT bill_no, status, match_status, total FROM payables.bills WHERE id = :id").param("id", id).query()
                .singleRow();
        return new PurchaseBill(id, (String) b.get("bill_no"), (String) b.get("status"), (String) b.get("match_status"), (BigDecimal) b.get("total"));
    }

    @Override
    @Transactional(readOnly = true)
    public List<SubLedgerTie> tieOut(LocalDate asAt) {
        return accruals.tieOut(asAt);
    }

    @Override
    @Transactional(readOnly = true)
    public List<PaidOut> paidOut(String currency, LocalDate from, LocalDate to) {
        return jdbc.sql("""
                SELECT 'PAYMENT' AS kind, i.id, r.id AS run_id, r.run_no AS ref, b.bill_no, i.payout_ref, i.supplier_id, s.name AS supplier_name,
                       (SELECT jl.account_code FROM ledger.journal_lines jl JOIN ledger.accounts la ON la.code = jl.account_code WHERE jl.entry_id = i.paid_entry_id AND jl.credit > 0 AND la.purpose IN ('bank','bank_usd') LIMIT 1) AS ledger_account,
                       i.currency, i.net_amount AS amount, (i.paid_at AT TIME ZONE 'Africa/Accra')::date AS paid_on, i.paid_at
                FROM payables.payment_run_items i JOIN payables.payment_runs r ON r.id = i.run_id
                JOIN payables.bills b ON b.id = i.bill_id JOIN payables.suppliers s ON s.id = i.supplier_id
                WHERE i.status = 'PAID' AND i.currency = :c AND i.net_amount > 0
                  AND (i.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                UNION ALL
                SELECT 'ADVANCE', a.id, NULL, a.advance_no, NULL, a.paid_ref, a.supplier_id, s.name,
                       (SELECT jl.account_code FROM ledger.journal_lines jl JOIN ledger.accounts la ON la.code = jl.account_code WHERE jl.entry_id = a.paid_entry_id AND jl.credit > 0 AND la.purpose IN ('bank','bank_usd') LIMIT 1), a.currency, a.amount,
                       (a.paid_at AT TIME ZONE 'Africa/Accra')::date, a.paid_at
                FROM payables.advances a JOIN payables.suppliers s ON s.id = a.supplier_id
                WHERE a.paid_at IS NOT NULL AND a.currency = :c AND (a.paid_at AT TIME ZONE 'Africa/Accra')::date BETWEEN :f AND :t
                ORDER BY paid_at DESC, ref DESC, bill_no DESC
                """).param("c", currency).param("f", from).param("t", to)
                .query((rs, i) -> new PaidOut(rs.getString("kind"), rs.getObject("id", UUID.class), rs.getObject("run_id", UUID.class),
                        rs.getString("ref"), rs.getString("bill_no"), rs.getString("payout_ref"), rs.getObject("supplier_id", UUID.class),
                        rs.getString("supplier_name"), rs.getString("ledger_account"), rs.getString("currency"), rs.getBigDecimal("amount"), rs.getObject("paid_on", LocalDate.class), rs.getObject("paid_at", java.time.OffsetDateTime.class)))
                .list();
    }

    @Override
    @Transactional(readOnly = true)
    public Optional<BillState> billState(UUID billId) {
        return jdbc.sql("SELECT id, bill_no, status, currency, total, paid_total, credited_total, due_date FROM payables.bills WHERE id = :id").param("id", billId)
                .query((rs, i) -> new BillState(rs.getObject("id", UUID.class), rs.getString("bill_no"), rs.getString("status"),
                        rs.getString("currency"), rs.getBigDecimal("total"), rs.getBigDecimal("paid_total"), rs.getBigDecimal("credited_total"), rs.getObject("due_date", LocalDate.class)))
                .optional();
    }

    /** {@code whtExempt}, its certificate number and expiry, and changes to the withholding type, residence or VAT registration: finance manager only. */
    public record SupplierInput(String name, String tin, String category, String currency, Integer termsDays, String whtType,
                                Boolean vatRegistered, String email, String phone, String address, String bankName,
                                String bankAccount, String momoNumber, String defaultExpenseAccount, Boolean resident,
                                String status, Boolean whtExempt, String whtExemptCertNo, LocalDate whtExemptExpiresOn,
                                BigDecimal whtRate, Boolean whtRateDefault, String bankChangeReason) {

        public SupplierInput(String name, String tin, String category, String currency, Integer termsDays, String whtType,
                             Boolean vatRegistered, String email, String phone, String address, String bankName,
                             String bankAccount, String momoNumber, String defaultExpenseAccount, Boolean resident,
                             String status, Boolean whtExempt, String whtExemptCertNo, LocalDate whtExemptExpiresOn,
                             BigDecimal whtRate, Boolean whtRateDefault) {
            this(name, tin, category, currency, termsDays, whtType, vatRegistered, email, phone, address, bankName, bankAccount,
                    momoNumber, defaultExpenseAccount, resident, status, whtExempt, whtExemptCertNo, whtExemptExpiresOn, whtRate,
                    whtRateDefault, null);
        }

        public SupplierInput(String name, String tin, String category, String currency, Integer termsDays, String whtType,
                             Boolean vatRegistered, String email, String phone, String address, String bankName,
                             String bankAccount, String momoNumber, String defaultExpenseAccount, Boolean resident, String status) {
            this(name, tin, category, currency, termsDays, whtType, vatRegistered, email, phone, address, bankName, bankAccount,
                    momoNumber, defaultExpenseAccount, resident, status, null, null, null, null, null);
        }

        public SupplierInput(String name, String tin, String category, String currency, Integer termsDays, String whtType,
                             Boolean vatRegistered, String email, String phone, String address, String bankName,
                             String bankAccount, String momoNumber, String defaultExpenseAccount, Boolean resident, String status,
                             Boolean whtExempt, String whtExemptCertNo, LocalDate whtExemptExpiresOn) {
            this(name, tin, category, currency, termsDays, whtType, vatRegistered, email, phone, address, bankName, bankAccount,
                    momoNumber, defaultExpenseAccount, resident, status, whtExempt, whtExemptCertNo, whtExemptExpiresOn, null, null);
        }

        /** "Exempt" was once a withholding type: it is the exemption flag now. */
        SupplierInput normalised() {
            return "EXEMPT".equals(whtType) ? new SupplierInput(name, tin, category, currency, termsDays, null, vatRegistered, email, phone,
                    address, bankName, bankAccount, momoNumber, defaultExpenseAccount, resident, status, Boolean.TRUE, whtExemptCertNo,
                    whtExemptExpiresOn, whtRate, whtRateDefault, bankChangeReason) : this;
        }
    }

    /**
     * {@code withhold}: false for costs passed on at cost (duties, port charges), which bear no withholding tax.
     * {@code landedMethod} (VALUE, WEIGHT or QUANTITY) with {@code landedGrnNos}: a freight, clearing or haulage cost spread
     * over the receipts it brought in.
     */
    public record BillLine(String description, String accountCode, String grnNo, String sku, BigDecimal quantity,
                           BigDecimal unitPrice, String taxCode, Boolean withhold, String landedMethod, List<String> landedGrnNos) {

        public BillLine(String description, String accountCode, String grnNo, String sku, BigDecimal quantity, BigDecimal unitPrice,
                        String taxCode) {
            this(description, accountCode, grnNo, sku, quantity, unitPrice, taxCode, null, null, null);
        }
    }

    public record ReleaseInput(String poAmendmentRef, String note) {
    }

    public record BillInput(UUID supplierId, String supplierInvoiceNo, LocalDate billDate, LocalDate dueDate, String currency,
                            BigDecimal fxRate, String poRef, String notes, List<BillLine> lines, String reliefLicenceNo) {

        public BillInput(UUID supplierId, String supplierInvoiceNo, LocalDate billDate, LocalDate dueDate, String currency,
                         BigDecimal fxRate, String poRef, String notes, List<BillLine> lines) {
            this(supplierId, supplierInvoiceNo, billDate, dueDate, currency, fxRate, poRef, notes, lines, null);
        }
    }

    public record RunInput(LocalDate runDate, LocalDate dueBy, List<UUID> billIds) {
    }

    @Component
    static class BillApproval implements ApprovalHandler {
        private final PayablesService s;

        BillApproval(PayablesService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.SUPPLIER_BILL;
        }

        @Override
        public void approved(Decision d) {
            s.postBill(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectBill(d);
        }
    }

    @Component
    static class RunApproval implements ApprovalHandler {
        private final PayablesService s;

        RunApproval(PayablesService s) {
            this.s = s;
        }

        @Override
        public String actionType() {
            return ActionTypes.PAYMENT_RUN;
        }

        @Override
        public void approved(Decision d) {
            s.approveRun(d);
        }

        @Override
        public void rejected(Decision d) {
            s.rejectRun(d);
        }
    }
}
