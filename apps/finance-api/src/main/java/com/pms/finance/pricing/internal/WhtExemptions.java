package com.pms.finance.pricing.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.files.FileGuard;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.pricing.PricingApi.WhtExemption;
import com.pms.finance.staff.StaffApi;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Golden Cement's own withholding-tax exemption certificate from GRA. While one is valid, customers don't withhold tax
 * from Golden Cement: receipts refuse a deduction and invoices say so. Only the finance manager records or revokes one.
 * The day after it expires, the normal rules apply again. The finance manager is alerted 30 days before.
 */
@Service
public class WhtExemptions {

    private static final Logger log = LoggerFactory.getLogger(WhtExemptions.class);
    static final long MAX_BYTES = 3L * 1024 * 1024;
    static final int ALERT_DAYS = 30;
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("d MMMM yyyy");

    private final JdbcClient jdbc;
    private final FinanceClock clock;
    private final AuditService audit;
    private final NotificationsApi notifications;
    private final StaffApi staff;

    WhtExemptions(JdbcClient jdbc, FinanceClock clock, AuditService audit, NotificationsApi notifications, StaffApi staff) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.audit = audit;
        this.notifications = notifications;
        this.staff = staff;
    }

    /** The certificate in force on a day (not revoked), if any. */
    public Optional<WhtExemption> on(LocalDate day) {
        return jdbc.sql("""
                SELECT id, certificate_no, valid_from, valid_to FROM pricing.wht_exemptions
                WHERE revoked_at IS NULL AND valid_from <= :d AND valid_to >= :d ORDER BY valid_to DESC LIMIT 1
                """).param("d", day).query(WhtExemption.class).optional();
    }

    /** Every certificate, newest first, with where it stands today. */
    public List<Map<String, Object>> list() {
        LocalDate today = clock.today();
        return jdbc.sql("""
                SELECT id, certificate_no, valid_from, valid_to, notes, file_name, content_type, size_bytes,
                       created_name, created_at, revoked_at, revoked_name, revoke_reason
                FROM pricing.wht_exemptions ORDER BY valid_from DESC, created_at DESC
                """).query().listOfRows().stream().map(r -> {
            Map<String, Object> m = new LinkedHashMap<>(r);
            LocalDate from = ((java.sql.Date) r.get("valid_from")).toLocalDate();
            LocalDate to = ((java.sql.Date) r.get("valid_to")).toLocalDate();
            String state = r.get("revoked_at") != null ? "REVOKED" : to.isBefore(today) ? "EXPIRED"
                    : from.isAfter(today) ? "UPCOMING" : "VALID";
            m.put("state", state);
            m.put("daysLeft", "VALID".equals(state) ? ChronoUnit.DAYS.between(today, to) : null);
            m.put("hasFile", r.get("file_name") != null);
            return m;
        }).toList();
    }

    @Transactional
    public Map<String, Object> record(String certificateNo, LocalDate validFrom, LocalDate validTo, String notes,
                                      String fileName, byte[] bytes) {
        CurrentUser u = requireFinanceManager();
        String no = certificateNo == null ? "" : certificateNo.trim();
        if (no.length() < 3) {
            throw new BusinessRuleException("CERTIFICATE_REQUIRED", "Enter the exemption certificate number.");
        }
        if (validFrom == null || validTo == null) {
            throw new BusinessRuleException("DATES_REQUIRED", "Enter the date the exemption starts and the date it expires.");
        }
        if (validTo.isBefore(validFrom)) {
            throw new BusinessRuleException("BAD_DATES", "The expiry date is before the start date.");
        }
        if (validTo.isBefore(clock.today())) {
            throw new BusinessRuleException("ALREADY_EXPIRED", "That certificate expired on " + DAY.format(validTo) + ".");
        }
        if (bytes == null || bytes.length == 0) {
            throw new BusinessRuleException("FILE_REQUIRED", "Attach the scanned certificate (PDF or photo, up to 3 MB).");
        }
        FileGuard.check(fileName, bytes, Set.of("application/pdf", "image/jpeg", "image/png"), MAX_BYTES);
        Long overlap = jdbc.sql("""
                SELECT count(*) FROM pricing.wht_exemptions
                WHERE revoked_at IS NULL AND valid_from <= :to AND valid_to >= :from
                """).param("from", validFrom).param("to", validTo).query(Long.class).single();
        if (overlap > 0) {
            throw new BusinessRuleException("OVERLAP", "Another certificate already covers part of those dates. Revoke it first.");
        }
        UUID id = Ids.newId();
        String name = fileName == null || fileName.isBlank() ? "certificate" : fileName.replaceAll("[^A-Za-z0-9._ -]", "_");
        jdbc.sql("""
                INSERT INTO pricing.wht_exemptions (id, certificate_no, valid_from, valid_to, notes, file_name, content_type,
                    size_bytes, content, created_by, created_name)
                VALUES (:id, :no, :from, :to, :notes, :name, :type, :size, :bytes, :by, :byName)
                """).param("id", id).param("no", no).param("from", validFrom).param("to", validTo)
                .param("notes", notes == null || notes.isBlank() ? null : notes.trim()).param("name", name)
                .param("type", FileGuard.detect(bytes)).param("size", bytes.length).param("bytes", bytes)
                .param("by", u.id()).param("byName", u.label()).update();
        audit.record("wht_exemption.recorded", "wht_exemption", id, null,
                Map.of("certificateNo", no, "validFrom", validFrom.toString(), "validTo", validTo.toString(), "file", name));
        return list().stream().filter(r -> r.get("id").equals(id)).findFirst().orElseThrow();
    }

    @Transactional
    public void revoke(UUID id, String reason) {
        CurrentUser u = requireFinanceManager();
        if (reason == null || reason.trim().length() < 5) {
            throw new BusinessRuleException("REASON_REQUIRED", "Say why the certificate is revoked.");
        }
        int n = jdbc.sql("""
                UPDATE pricing.wht_exemptions SET revoked_at = now(), revoked_name = :by, revoke_reason = :r
                WHERE id = :id AND revoked_at IS NULL
                """).param("by", u.label()).param("r", reason.trim()).param("id", id).update();
        if (n == 0) {
            throw new BusinessRuleException("NOT_REVOCABLE", "That certificate is already revoked, or doesn't exist.");
        }
        audit.record("wht_exemption.revoked", "wht_exemption", id, null, Map.of("reason", reason.trim()));
    }

    public Map<String, Object> file(UUID id) {
        return jdbc.sql("SELECT file_name, content_type, content FROM pricing.wht_exemptions WHERE id = :id AND content IS NOT NULL")
                .param("id", id).query().listOfRows().stream().findFirst()
                .orElseThrow(() -> NotFoundException.of("Certificate", id));
    }

    /** Each morning: 30 days before the certificate in force expires, unless a newer one follows it, tell the finance manager. */
    @Scheduled(cron = "0 30 7 * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "pricing.wht-exemption-expiry")
    public void scheduled() {
        try {
            alertExpiring(clock.today());
        } catch (RuntimeException e) {
            log.warn("The withholding exemption expiry check failed: {}", e.getMessage());
        }
    }

    /** Returns the number of e-mails queued. */
    @Transactional
    public int alertExpiring(LocalDate today) {
        Optional<WhtExemption> current = on(today);
        if (current.isEmpty()) {
            return 0;
        }
        WhtExemption x = current.get();
        long days = ChronoUnit.DAYS.between(today, x.validTo());
        if (days > ALERT_DAYS || on(x.validTo().plusDays(1)).isPresent()) {
            return 0;
        }
        List<StaffApi.Member> managers = managers();
        if (managers.isEmpty()) {
            log.warn("The withholding exemption expires on {} but no finance manager with an e-mail address was found", x.validTo());
            return 0; // tried again tomorrow
        }
        int claimed = jdbc.sql("UPDATE pricing.wht_exemptions SET expiry_alerted = :d WHERE id = :id AND expiry_alerted IS NULL")
                .param("d", today).param("id", x.id()).update();
        if (claimed == 0) {
            return 0;
        }
        String subject = "Withholding exemption expires on " + DAY.format(x.validTo());
        String body = "Golden Cement's withholding-tax exemption certificate " + x.certificateNo() + " expires on "
                + DAY.format(x.validTo()) + " (" + days + (days == 1 ? " day" : " days") + " from today).\n\n"
                + "From " + DAY.format(x.validTo().plusDays(1)) + ", customers who are withholding agents deduct tax again "
                + "and invoices stop showing the exemption.\n\n"
                + "To keep the exemption, renew it with GRA and record the new certificate in Finance → Settings → Withholding exemption.";
        int sent = 0;
        for (StaffApi.Member m : managers) {
            notifications.queue(NotificationsApi.Message.email(m.email(), subject, body, "wht_exemption", x.id(),
                    "wht-exemption-expiry:" + x.id() + ":" + m.email()));
            sent++;
        }
        audit.record("wht_exemption.expiry_alert", "wht_exemption", x.id(), null,
                Map.of("validTo", x.validTo().toString(), "recipients", sent));
        return sent;
    }

    private List<StaffApi.Member> managers() {
        try {
            return staff.withRole(Roles.FINANCE_MANAGER).stream().filter(StaffApi.Member::enabled)
                    .filter(m -> m.email() != null && !m.email().isBlank()).toList();
        } catch (RuntimeException e) {
            log.warn("Could not look up finance managers: {}", e.getMessage());
            return List.of();
        }
    }

    private static CurrentUser requireFinanceManager() {
        CurrentUser u = CurrentUserProvider.current();
        if (!u.isSystem() && !u.roles().contains(Roles.FINANCE_MANAGER)) {
            throw new BusinessRuleException("FINANCE_MANAGER_ONLY", "Only the finance manager records or revokes the withholding exemption.");
        }
        return u;
    }
}
