// The register of statutory licences, permits and filings, with their expiry, renewal window and any open renewal request.
package com.pms.finance.compliance.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Licences {

    private static final String SELECT = """
            SELECT l.id, l.name, l.authority, l.law, l.reference_no, l.issued_on, l.expires_on, l.renew_days_before, l.owner_name, l.note, l.active,
                   CASE WHEN l.expires_on IS NULL THEN 'NO_DATE'
                        WHEN l.expires_on < CAST(:today AS date) THEN 'EXPIRED'
                        WHEN l.expires_on - l.renew_days_before <= CAST(:today AS date) THEN 'DUE'
                        ELSE 'VALID' END AS state,
                   (l.expires_on - CAST(:today AS date))::int AS days_left,
                   r.id AS open_request_id, r.request_no AS open_request_no, l.updated_name, l.updated_at
            FROM compliance.licences l
            LEFT JOIN LATERAL (SELECT q.id, q.request_no FROM compliance.requests q WHERE q.licence_id = l.id
                               AND q.status IN ('AWAITING_APPROVAL','RETURNED','IN_PROGRESS','EVIDENCE_NEEDED') ORDER BY q.created_at DESC LIMIT 1) r ON true
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Licences(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record LicenceInput(String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, Integer renewDaysBefore,
                        String ownerName, String note) {
    }

    record LicenceView(UUID id, String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn,
                       int renewDaysBefore, String ownerName, String note, boolean active, String state, Integer daysLeft, UUID openRequestId,
                       String openRequestNo, String updatedName, OffsetDateTime updatedAt) {
    }

    @Transactional(readOnly = true)
    List<LicenceView> list(boolean all) {
        return jdbc.sql(SELECT + (all ? "" : " WHERE l.active") + " ORDER BY l.active DESC, l.expires_on NULLS LAST, l.name")
                .param("today", clock.today()).query(LicenceView.class).list();
    }

    @Transactional(readOnly = true)
    LicenceView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE l.id = :id").param("id", id).param("today", clock.today()).query(LicenceView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Licence", id));
    }

    LicenceView add(LicenceInput in) {
        Fields f = fields(in);
        if (jdbc.sql("SELECT count(*) FROM compliance.licences WHERE lower(name) = lower(:n)").param("n", f.name()).query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", f.name() + " is already in the register.");
        }
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO compliance.licences (id, name, authority, law, reference_no, issued_on, expires_on, renew_days_before, owner_name, note,
                    updated_by, updated_name)
                VALUES (:id, :name, :authority, :law, :ref, :issued, :expires, :renew, :owner, :note, :by, :byName)
                """).param("id", id).param("name", f.name()).param("authority", f.authority()).param("law", f.law()).param("ref", f.referenceNo())
                .param("issued", f.issuedOn()).param("expires", f.expiresOn()).param("renew", f.renewDaysBefore()).param("owner", f.ownerName())
                .param("note", f.note()).param("by", me.id()).param("byName", me.label()).update();
        LicenceView created = get(id);
        audit.record("compliance.licence_added", "compliance_licence", id, null, created);
        return created;
    }

    LicenceView change(UUID id, LicenceInput in) {
        LicenceView before = get(id);
        Fields f = fields(in);
        if (jdbc.sql("SELECT count(*) FROM compliance.licences WHERE lower(name) = lower(:n) AND id <> :id").param("n", f.name()).param("id", id)
                .query(Long.class).single() > 0) {
            throw new BusinessRuleException("DUPLICATE", f.name() + " is already in the register.");
        }
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE compliance.licences SET name = :name, authority = :authority, law = :law, reference_no = :ref, issued_on = :issued, expires_on = :expires,
                    renew_days_before = :renew, owner_name = :owner, note = :note, updated_by = :by, updated_name = :byName, updated_at = :now,
                    version = version + 1
                WHERE id = :id
                """).param("name", f.name()).param("authority", f.authority()).param("law", f.law()).param("ref", f.referenceNo())
                .param("issued", f.issuedOn()).param("expires", f.expiresOn()).param("renew", f.renewDaysBefore()).param("owner", f.ownerName())
                .param("note", f.note()).param("by", me.id()).param("byName", me.label()).param("now", clock.now()).param("id", id).update();
        LicenceView after = get(id);
        audit.record("compliance.licence_changed", "compliance_licence", id, before, after);
        return after;
    }

    LicenceView setActive(UUID id, boolean active) {
        LicenceView before = get(id);
        CurrentUser me = access.user();
        jdbc.sql("UPDATE compliance.licences SET active = :active, updated_by = :by, updated_name = :name, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("active", active).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        audit.record(active ? "compliance.licence_restored" : "compliance.licence_retired", "compliance_licence", id, Map.of("active", before.active()),
                Map.of("active", active));
        return get(id);
    }

    private record Fields(String name, String authority, String law, String referenceNo, LocalDate issuedOn, LocalDate expiresOn, int renewDaysBefore,
                          String ownerName, String note) {
    }

    private Fields fields(LicenceInput in) {
        LicenceInput d = in == null ? new LicenceInput(null, null, null, null, null, null, null, null, null) : in;
        String name = OperationsAccess.requiredText(d.name(), 160, "Name the licence, permit or filing.");
        String authority = OperationsAccess.requiredText(d.authority(), 160, "Name the authority that issues it.");
        String law = OperationsAccess.text(d.law(), 200, "The law");
        String ref = OperationsAccess.text(d.referenceNo(), 80, "The reference number");
        LocalDate today = clock.today();
        LocalDate issued = d.issuedOn() == null ? null : Values.day(d.issuedOn(), today.minusYears(30), today, "The issue date is not in the future.");
        LocalDate expires = d.expiresOn() == null ? null
                : Values.day(d.expiresOn(), issued == null ? today.minusYears(30) : issued, today.plusYears(30), "The expiry date comes after the issue date.");
        int renew = Values.whole(d.renewDaysBefore() == null ? 60 : d.renewDaysBefore(), 0, 365, "Start the renewal 0 to 365 days before expiry.");
        String owner = OperationsAccess.text(d.ownerName(), 120, "The owner");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        return new Fields(name, authority, law, ref, issued, expires, renew, owner, note);
    }
}
