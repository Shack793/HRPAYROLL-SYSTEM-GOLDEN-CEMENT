// Customer self-registration (resellers, contractors, institutions, factories): checked details and documents, an emailed link to confirm, then an application for the sales manager.
package com.pms.finance.sales.internal;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.FinanceProperties;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Tin;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class Registrations {
    private static final Logger log = LoggerFactory.getLogger(Registrations.class);
    static final Duration VALID_FOR = Duration.ofHours(24);
    static final int PER_ADDRESS_PER_HOUR = 5;
    static final int PER_EMAIL_PER_DAY = 3;
    private static final Pattern TOKEN = Pattern.compile("^[0-9a-f]{64}$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{9,16}$");
    private static final Pattern GPS = Pattern.compile("^[A-Z]{2}-[0-9]{3,4}-[0-9]{3,5}$");
    private static final Pattern PERSON = Pattern.compile("^\\p{L}[\\p{L} .'-]{0,79}$");
    private static final Pattern BUSINESS = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .,&'()/-]{1,159}$");
    private static final Pattern ADDRESS = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .,&'()/#:;-]{1,299}$");
    private static final Pattern LINK = Pattern.compile("(?i)(://|www\\.|\\.(com|net|org|io|xyz|top|info|link|click)\\b)");
    static final int PER_HOUR_ALL = 30;
    static final List<String> REGIONS = List.of("Ahafo", "Ashanti", "Bono", "Bono East", "Central", "Eastern", "Greater Accra", "North East",
            "Northern", "Oti", "Savannah", "Upper East", "Upper West", "Volta", "Western", "Western North");
    private static final Set<String> KINDS = Set.of("REGISTRATION", "GHANA_CARD", "TIN", "AUTHORITY_LETTER");
    static final List<String> CATEGORIES = List.of("DISTRIBUTOR", "WHOLESALER", "RETAILER", "CONSTRUCTION", "REAL_ESTATE", "FACTORY",
            "NGO", "GOVERNMENT");
    static final Set<String> INSTITUTIONS = Set.of("NGO", "GOVERNMENT");
    static final Set<String> TAX_CLASSES = Set.of("STANDARD", "EXEMPT", "ZERO_RATED");

    static final int FILES_PER_DOCUMENT = 3;
    private static final CurrentUser SIGN_UP = CurrentUser.system("Customer registration");

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final SalesNotices notices;
    private final FinanceProperties properties;
    private final FinanceClock clock;
    private final Json json;

    public Registrations(JdbcClient jdbc, NumberSeries numbers, AuditService audit, SalesNotices notices, FinanceProperties properties,
                         FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.notices = notices;
        this.properties = properties;
        this.clock = clock;
        this.json = json;
    }

    public void register(SignUp in, List<Upload> files, String ip) {
        CurrentUserProvider.runAs(SIGN_UP, () -> hold(in, files, ip));
    }

    private void hold(SignUp in, List<Upload> files, String ip) {
        if (in.website() != null && !in.website().isBlank()) {
            return;
        }
        Map<String, Object> details = details(in);
        List<Upload> documents = documents(files, (String) details.get("category"));
        requireNewTin(jdbc, (String) details.get("tin"), null);
        String email = (String) details.get("email");
        long fromAddress = jdbc.sql("SELECT count(*) FROM sales.registrations WHERE ip = :ip AND created_at > now() - interval '1 hour'")
                .param("ip", ip).query(Long.class).single();
        if (fromAddress >= PER_ADDRESS_PER_HOUR) {
            throw new TooMany();
        }
        if (jdbc.sql("SELECT count(*) FROM sales.registrations WHERE created_at > now() - interval '1 hour'").query(Long.class).single() >= PER_HOUR_ALL) {
            log.warn("Distributor sign-ups paused: {} in the last hour across all addresses", PER_HOUR_ALL);
            throw new TooMany();
        }
        long forEmail = jdbc.sql("SELECT count(*) FROM sales.registrations WHERE lower(email) = :e AND created_at > now() - interval '1 day'")
                .param("e", email).query(Long.class).single();
        if (forEmail >= PER_EMAIL_PER_DAY) {
            log.info("Distributor sign-up limit reached for one e-mail address; no more e-mails sent to it today");
            return;
        }
        UUID id = Ids.newId();
        String secret = Ids.newSecret();
        boolean known = known(email);
        OffsetDateTime now = clock.now();
        jdbc.sql("""
                INSERT INTO sales.registrations (id, email, token_hash, details, ip, created_at, expires_at)
                VALUES (:id, :e, :h, CAST(:d AS jsonb), :ip, :now, :exp)
                """).param("id", id).param("e", email).param("h", Ids.sha256Hex(secret)).param("d", known ? "{}" : json.write(details))
                .param("ip", ip).param("now", now).param("exp", now.plus(VALID_FOR)).update();
        for (Upload f : documents) {
            jdbc.sql("""
                    INSERT INTO sales.registration_files (id, registration_id, kind, filename, content_type, bytes)
                    VALUES (:id, :r, :k, :f, :t, :b)
                    """).param("id", Ids.newId()).param("r", id).param("k", f.kind()).param("f", DistributorService.safeName(f.filename()))
                    .param("t", f.contentType().toLowerCase(Locale.ROOT)).param("b", f.bytes()).update();
        }
        if (known) {
            notices.registrationKnown(email, id);
            return;
        }
        notices.registrationLink(email, (String) details.get("contactFirst"), properties.publicBaseUrl() + "/register/confirm/" + secret, id);
    }

    public Map<String, Object> confirm(String token) {
        return CurrentUserProvider.runAs(SIGN_UP, () -> {
            if (token == null || !TOKEN.matcher(token).matches()) {
                throw invalid();
            }
            Map<String, Object> r = jdbc.sql("""
                    SELECT id, email, details::text AS details FROM sales.registrations
                    WHERE token_hash = :h AND verified_at IS NULL AND expires_at > now() FOR UPDATE
                    """).param("h", Ids.sha256Hex(token)).query().listOfRows().stream().findFirst().orElseThrow(Registrations::invalid);
            Map<String, Object> d = json.readMap((String) r.get("details"));
            if (d.isEmpty()) {
                throw invalid();
            }
            String email = (String) r.get("email");
            if (known(email)) {
                throw new BusinessRuleException("ALREADY_REGISTERED",
                        "This email already has an account or an application with our sales team. Sign in, or contact your sales officer.");
            }
            requireNewTin(jdbc, (String) d.get("tin"), null);
            String category = Objects.toString(d.get("category"), "DISTRIBUTOR");
            UUID registrationId = (UUID) r.get("id");
            UUID id = Ids.newId();
            String appNo = numbers.next("DA", clock.today().getYear());
            jdbc.sql("""
                    INSERT INTO sales.applications (id, app_no, business_name, trade_name, tin, segment, category, tax_class, account_type,
                        contact_first, contact_last, email, phone, region, address, digital_address, source, status)
                    VALUES (:id, :no, :b, :tn, :tin, :seg, :cat, :tax, 'PREPAID', :f, :l, :e, :p, :r, :a, :g, 'SELF', 'SUBMITTED')
                    """).param("id", id).param("no", appNo).param("b", d.get("businessName")).param("tn", d.get("tradeName"))
                    .param("tin", d.get("tin")).param("seg", segmentOf(category)).param("cat", category)
                    .param("tax", Objects.toString(d.get("taxClass"), "STANDARD"))
                    .param("f", d.get("contactFirst")).param("l", d.get("contactLast")).param("e", email).param("p", d.get("phone"))
                    .param("r", d.get("region")).param("a", d.get("address")).param("g", d.get("digitalAddress")).update();
            jdbc.sql("""
                    INSERT INTO sales.application_files (id, application_id, kind, filename, content_type, bytes)
                    SELECT gen_random_uuid(), :a, kind, filename, content_type, bytes FROM sales.registration_files WHERE registration_id = :r
                    """).param("a", id).param("r", registrationId).update();
            jdbc.sql("DELETE FROM sales.registration_files WHERE registration_id = :r").param("r", registrationId).update();
            jdbc.sql("UPDATE sales.registrations SET verified_at = now(), application_id = :a, details = '{}'::jsonb WHERE id = :r")
                    .param("a", id).param("r", registrationId).update();
            String business = (String) d.get("businessName");
            audit.record("sales.application_self_registered", "application", id, null, Map.of("appNo", appNo, "business", business));
            notices.selfRegistered(appNo, business, id);
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("appNo", appNo);
            out.put("businessName", business);
            return out;
        });
    }

    @Scheduled(cron = "0 5 * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "sales.registration-cleanup")
    public void cleanUp() {
        int expired = jdbc.sql("DELETE FROM sales.registrations WHERE verified_at IS NULL AND expires_at < now()").update();
        int old = jdbc.sql("DELETE FROM sales.registrations WHERE verified_at < now() - interval '90 days'").update();
        if (expired + old > 0) {
            log.info("Removed {} expired distributor sign-ups and {} old confirmed ones", expired, old);
        }
    }

    private boolean known(String email) {
        return jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM sales.distributor_users WHERE lower(email) = :e)
                    OR EXISTS (SELECT 1 FROM sales.applications WHERE lower(email) = :e AND status IN ('DRAFT','SUBMITTED','APPROVED'))
                """).param("e", email).query(Boolean.class).single();
    }

    static Map<String, Object> details(SignUp in) {
        Map<String, Object> d = new LinkedHashMap<>();
        d.put("businessName", matching(required(in.businessName(), 160, "Enter the business name as registered."), BUSINESS,
                "Use letters, numbers, spaces and . , & ' ( ) / - in the business name."));
        d.put("contactFirst", matching(required(in.contactFirst(), 80, "Enter your first name."), PERSON, "Use letters only in your first name."));
        d.put("contactLast", matching(required(in.contactLast(), 80, "Enter your last name."), PERSON, "Use letters only in your last name."));
        String email = Objects.toString(in.email(), "").strip().toLowerCase(Locale.ROOT);
        if (email.length() > 254 || !DistributorService.EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("EMAIL_INVALID", "Enter your email address: it becomes your sign-in for the distributor portal.");
        }
        d.put("email", email);
        String phone = required(in.phone(), 20, "Enter a phone number.");
        if (!PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the phone number in digits, for example 024 412 3456.");
        }
        d.put("phone", phone);
        d.put("tin", Tin.required(in.tin()));
        String category = Objects.toString(in.category(), "").strip().toUpperCase(Locale.ROOT);
        if (category.isEmpty()) {
            category = "DISTRIBUTOR";
        }
        if (!CATEGORIES.contains(category)) {
            throw new BusinessRuleException("BAD_CATEGORY", "Choose what kind of customer this is.");
        }
        d.put("category", category);
        String trade = optional(in.tradeName(), 160);
        d.put("tradeName", trade == null ? null : matching(trade, BUSINESS, "Use letters, numbers, spaces and . , & ' ( ) / - in the trade name."));
        String tax = Objects.toString(in.taxClass(), "").strip().toUpperCase(Locale.ROOT);
        if (tax.isEmpty()) {
            tax = "STANDARD";
        }
        if (!TAX_CLASSES.contains(tax)) {
            throw new BusinessRuleException("BAD_TAX_CLASS", "Choose how VAT applies: standard, exempt or zero-rated export.");
        }
        d.put("taxClass", tax);
        String region = REGIONS.stream().filter(r -> r.equalsIgnoreCase(Objects.toString(in.region(), "").strip())).findFirst()
                .orElseThrow(() -> new BusinessRuleException("BAD_REGION", "Choose your region."));
        d.put("region", region);
        d.put("address", matching(required(in.address(), 300, "Enter the business address.").replaceAll("\\s+", " "), ADDRESS,
                "Use letters, numbers and plain punctuation in the address."));
        String gps = optional(in.digitalAddress(), 20);
        if (gps != null && !GPS.matcher(gps.toUpperCase(Locale.ROOT)).matches()) {
            throw new BusinessRuleException("BAD_GPS", "Enter the GhanaPost digital address, for example GA-123-4567.");
        }
        d.put("digitalAddress", gps == null ? null : gps.toUpperCase(Locale.ROOT));
        return d;
    }

    private static String matching(String value, Pattern allowed, String message) {
        String v = value.replaceAll("\\s+", " ").strip();
        if (!allowed.matcher(v).matches() || LINK.matcher(v).find()) {
            throw new BusinessRuleException("BAD_TEXT", message);
        }
        return v;
    }

    static List<Upload> documents(List<Upload> files) {
        return documents(files, "DISTRIBUTOR");
    }

    static List<Upload> documents(List<Upload> files, String category) {
        List<Upload> present = uploads(files);
        requireDocuments(present.stream().map(Upload::kind).collect(java.util.stream.Collectors.toSet()), category);
        return present;
    }

    static void requireDocuments(Set<String> kinds, String category) {
        boolean institution = INSTITUTIONS.contains(category);
        String main = institution ? "AUTHORITY_LETTER" : "REGISTRATION";
        if (!kinds.contains(main) || !kinds.contains("GHANA_CARD")) {
            throw new BusinessRuleException("DOCUMENTS_REQUIRED", institution
                    ? "Attach the authority letter on the institution's letterhead and the contact person's Ghana Card."
                    : "Attach the business registration certificate and the owner's Ghana Card.");
        }
    }

    static void requireNewTin(JdbcClient jdbc, String tin, UUID exceptApplication) {
        boolean taken = jdbc.sql("""
                SELECT EXISTS (SELECT 1 FROM customers.customers WHERE upper(tin) = upper(:t))
                    OR EXISTS (SELECT 1 FROM sales.applications WHERE upper(tin) = upper(:t) AND status IN ('DRAFT','SUBMITTED')
                               AND id IS DISTINCT FROM :a)
                """).param("t", tin).param("a", exceptApplication).query(Boolean.class).single();
        if (taken) {
            throw new BusinessRuleException("TIN_TAKEN", "TIN " + tin + " already has an account or an application with Golden Cement. "
                    + "Sign in, or contact our sales team.");
        }
    }

    static String categoryOf(String segment) {
        return switch (segment) {
            case "CONTRACTOR" -> "CONSTRUCTION";
            case "INSTITUTION" -> "GOVERNMENT";
            case "RETAILER" -> "RETAILER";
            default -> "DISTRIBUTOR";
        };
    }

    static String segmentOf(String category) {
        return switch (category) {
            case "CONSTRUCTION", "REAL_ESTATE", "FACTORY" -> "CONTRACTOR";
            case "NGO", "GOVERNMENT" -> "INSTITUTION";
            case "RETAILER" -> "RETAILER";
            default -> "DISTRIBUTOR";
        };
    }

    /** The files sent, each checked: a document the form asks for, at most three files each, an allowed type and size. */
    static List<Upload> uploads(List<Upload> files) {
        List<Upload> present = files.stream().filter(f -> f != null && f.bytes() != null && f.bytes().length > 0).toList();
        Map<String, Integer> perKind = new HashMap<>();
        for (Upload f : present) {
            if (!KINDS.contains(f.kind())) {
                throw new BusinessRuleException("BAD_DOCUMENT", "Attach the documents the form asks for.");
            }

            if (perKind.merge(f.kind(), 1, Integer::sum) > FILES_PER_DOCUMENT) {
                throw new BusinessRuleException("BAD_DOCUMENT", "Attach up to " + FILES_PER_DOCUMENT + " files for each document.");
            }
            DistributorService.checkFile(f.filename(), f.contentType(), f.bytes());
        }
        return present;
    }

    private static String required(String value, int max, String message) {
        String v = optional(value, max);
        if (v == null) {
            throw new BusinessRuleException("REQUIRED", message);
        }
        return v;
    }

    private static String optional(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String v = value.strip().replaceAll("\\s+", " ");
        if (v.length() > max || v.chars().anyMatch(Character::isISOControl)) {
            throw new BusinessRuleException("TOO_LONG", "Keep each answer under " + max + " characters.");
        }
        return v;
    }

    private static BusinessRuleException invalid() {
        return new BusinessRuleException("LINK_INVALID", "This link has expired or was already used. Register again to get a new one.");
    }

    public record SignUp(String businessName, String tin, String contactFirst, String contactLast, String email, String phone, String region,
                         String address, String digitalAddress, String website, String category, String tradeName, String taxClass) {

        public SignUp(String businessName, String tin, String contactFirst, String contactLast, String email, String phone, String region,
                      String address, String digitalAddress, String website) {
            this(businessName, tin, contactFirst, contactLast, email, phone, region, address, digitalAddress, website, null, null, null);
        }
    }

    public record Upload(String kind, String filename, String contentType, byte[] bytes) {
    }

    static final class TooMany extends RuntimeException {

        private static final long serialVersionUID = 1L;

        TooMany() {
            super("Too many registrations from this connection. Try again in an hour.", null, false, false);
        }
    }
}
