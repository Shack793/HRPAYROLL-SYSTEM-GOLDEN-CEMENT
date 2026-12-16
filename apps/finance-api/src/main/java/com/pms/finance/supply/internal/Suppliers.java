// Operations suppliers kept by the system administrator: the raw material, packaging and logistics suppliers offered in bookings, discharges and weighing.
package com.pms.finance.supply.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.payables.PayablesApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.Permission;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Suppliers {

    private static final Pattern NAME = Pattern.compile("^[\\p{L}\\p{N}][\\p{L}\\p{N} .,&()'/-]{1,159}$");
    private static final Pattern TIN = Pattern.compile("^[A-Z0-9][A-Z0-9-]{6,19}$");
    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9][0-9 ()-]{6,19}$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]{1,64}@[A-Za-z0-9.-]{1,180}\\.[A-Za-z]{2,24}$");
    private static final Pattern ADDRESS = Pattern.compile("^[\\p{L}\\p{N} .,&()'/#:-]{2,300}$");

    private static final String SELECT = """
            SELECT s.id, s.code, s.name, s.category, s.tin, s.phone, s.email, s.address, s.status, s.created_at,
                   (SELECT count(*) FROM supply.discharges d WHERE d.supplier_id = s.id)::int AS discharges,
                   (SELECT count(*) FROM weighbridge.tickets t WHERE t.supplier_id = s.id AND t.voided_at IS NULL AND t.weighed_at >= :since)::int AS receipts_year
            FROM payables.suppliers s
            WHERE s.category IN ('RAW_MATERIAL','PACKAGING','LOGISTICS')
            """;

    private final JdbcClient jdbc;
    private final PayablesApi payables;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Suppliers(JdbcClient jdbc, PayablesApi payables, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.payables = payables;
        this.access = access;
        this.clock = clock;
    }

    record SupplierProfileInput(String name, String category, String tin, String phone, String email, String address) {
    }

    record SupplierView(UUID id, String code, String name, String category, String tin, String phone, String email, String address, String status, OffsetDateTime createdAt,
                        int discharges, int receiptsYear) {
    }

    @Transactional(readOnly = true)
    List<SupplierView> list() {
        return jdbc.sql(SELECT + " ORDER BY s.status = 'ACTIVE' DESC, s.name").param("since", clock.now().minusDays(365)).query(SupplierView.class).list();
    }

    @Transactional(readOnly = true)
    SupplierView get(UUID id) {
        return jdbc.sql(SELECT + " AND s.id = :id").param("id", id).param("since", clock.now().minusDays(365)).query(SupplierView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Supplier", id));
    }

    SupplierView add(SupplierProfileInput in) {
        access.require(Permission.SUPPLIERS_MANAGE, "add suppliers; the system administrator keeps them");
        PayablesApi.SupplierProfile p = profile(in);
        if (jdbc.sql("SELECT count(*) FROM payables.suppliers WHERE lower(name) = lower(:n)").param("n", p.name()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", p.name() + " is already a supplier.");
        }
        return get(payables.addOperationsSupplier(p));
    }

    SupplierView change(UUID id, SupplierProfileInput in) {
        access.require(Permission.SUPPLIERS_MANAGE, "change suppliers; the system administrator keeps them");
        get(id);
        PayablesApi.SupplierProfile p = profile(in);
        if (jdbc.sql("SELECT count(*) FROM payables.suppliers WHERE lower(name) = lower(:n) AND id <> :id").param("n", p.name()).param("id", id)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", p.name() + " is already a supplier.");
        }
        payables.updateSupplierProfile(id, p);
        return get(id);
    }

    SupplierView setStatus(UUID id, String status) {
        access.require(Permission.SUPPLIERS_MANAGE, "block or unblock suppliers; the system administrator keeps them");
        SupplierView before = get(id);
        String s = Values.oneOf(status, List.of("ACTIVE", "BLOCKED"), "Make the supplier active or blocked.");
        if (s.equals("BLOCKED") && jdbc.sql("SELECT count(*) FROM supply.discharges WHERE supplier_id = :id AND status IN ('OPEN','ON_HOLD','AWAITING_SIGN_OFF')")
                .param("id", id).query(Long.class).single() > 0) {
            throw new BusinessRuleException("OPEN_DISCHARGE", before.name() + " has a discharge in progress. Finish or cancel it first.");
        }
        payables.setSupplierStatus(id, s);
        return get(id);
    }

    private static PayablesApi.SupplierProfile profile(SupplierProfileInput in) {
        SupplierProfileInput d = in == null ? new SupplierProfileInput(null, null, null, null, null, null) : in;
        String name = OperationsAccess.requiredText(d.name(), 160, "Enter the supplier's name.").replaceAll("\\s+", " ");
        if (!NAME.matcher(name).matches()) {
            throw new BusinessRuleException("BAD_NAME", "Use letters, numbers, spaces and . , & ( ) ' / - in the name.");
        }
        String category = Values.oneOf(d.category() == null || d.category().isBlank() ? "RAW_MATERIAL" : d.category(), PayablesApi.OPERATIONS_CATEGORIES,
                "Choose raw material, packaging or logistics.");
        String tin = OperationsAccess.text(d.tin(), 20, "The TIN");
        if (tin != null) {
            tin = tin.toUpperCase(Locale.ROOT).replaceAll("\\s", "");
            if (!TIN.matcher(tin).matches()) {
                throw new BusinessRuleException("BAD_TIN", "Enter the TIN as on the certificate, for example C0012345678.");
            }
        }
        String phone = OperationsAccess.text(d.phone(), 20, "The phone number");
        if (phone != null && !PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the phone number with digits only, for example 030 221 7740 or +233 24 318 6620.");
        }
        String email = OperationsAccess.text(d.email(), 254, "The email");
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("BAD_EMAIL", "Enter a valid email address.");
        }
        String address = OperationsAccess.text(d.address(), 300, "The address");
        if (address != null && !ADDRESS.matcher(address.replaceAll("\\s+", " ")).matches()) {
            throw new BusinessRuleException("BAD_ADDRESS", "Use letters, numbers and plain punctuation in the address.");
        }
        return new PayablesApi.SupplierProfile(name, category, tin, phone, email == null ? null : email.toLowerCase(Locale.ROOT),
                address == null ? null : address.replaceAll("\\s+", " "));
    }
}
