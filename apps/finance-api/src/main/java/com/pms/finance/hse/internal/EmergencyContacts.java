// Emergency contacts: the services to call and the plant people to reach, shown to everyone reporting a safety concern and kept by the HSE team.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class EmergencyContacts {

    private static final Pattern PHONE = Pattern.compile("^\\+?[0-9 ]{3,20}$");
    private static final Pattern EMAIL = Pattern.compile("^[^@\\s]+@[^@\\s]+\\.[^@\\s]+$");
    private static final String SELECT = "SELECT id, service, role, person, phone, email, position, updated_name, updated_at FROM hse.contacts";

    private final JdbcClient jdbc;
    private final OperationsAccess access;
    private final AuditService audit;

    EmergencyContacts(JdbcClient jdbc, OperationsAccess access, AuditService audit) {
        this.jdbc = jdbc;
        this.access = access;
        this.audit = audit;
    }

    @Transactional(readOnly = true)
    public List<ContactView> list() {
        CurrentUser u = access.user();
        if (!u.has(Permission.SAFETY_REPORT) && !u.has(Permission.OPERATIONS_VIEW) && !u.has(Permission.HSE_VIEW)) {
            throw new BusinessRuleException("FORBIDDEN", "Your role does not allow you to see the emergency contacts.");
        }
        return jdbc.sql(SELECT + " ORDER BY service DESC, position, role").query(ContactView.class).list();
    }

    public ContactView save(UUID id, ContactInput in) {
        access.require(Permission.HSE_MANAGE, "keep the emergency contacts");
        String role = OperationsAccess.requiredText(in.role(), 120, "Say who this is: the service, or the position at the plant.");
        if (role.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Say who this is: the service, or the position at the plant.");
        }
        String person = OperationsAccess.text(in.person(), 120, "The name");
        String phone = OperationsAccess.requiredText(in.phone(), 20, "Enter the number to call.");
        if (!PHONE.matcher(phone).matches()) {
            throw new BusinessRuleException("BAD_PHONE", "Enter the number with digits only, for example 112 or 024 412 3456.");
        }
        String email = OperationsAccess.text(in.email(), 160, "The email");
        if (email != null && !EMAIL.matcher(email).matches()) {
            throw new BusinessRuleException("BAD_EMAIL", "Enter a valid email address.");
        }
        int position = in.position() == null ? 0 : in.position();
        if (position < 0 || position > 999) {
            throw new BusinessRuleException("BAD_NUMBER", "The order runs from 0 to 999.");
        }
        CurrentUser u = access.user();
        if (id == null) {
            UUID created = Ids.newId();
            jdbc.sql("""
                    INSERT INTO hse.contacts (id, service, role, person, phone, email, position, updated_by, updated_name)
                    VALUES (:id, :service, :role, :person, :phone, :email, :position, :by, :name)
                    """).param("id", created).param("service", Boolean.TRUE.equals(in.service())).param("role", role).param("person", person)
                    .param("phone", phone).param("email", email).param("position", position).param("by", u.id()).param("name", u.label()).update();
            ContactView view = view(created);
            audit.record("hse.contact_added", "hse_contact", created, null, view);
            return view;
        }
        ContactView before = view(id);
        jdbc.sql("""
                UPDATE hse.contacts SET service = :service, role = :role, person = :person, phone = :phone, email = :email, position = :position,
                    updated_by = :by, updated_name = :name, updated_at = now() WHERE id = :id
                """).param("service", Boolean.TRUE.equals(in.service())).param("role", role).param("person", person).param("phone", phone)
                .param("email", email).param("position", position).param("by", u.id()).param("name", u.label()).param("id", id).update();
        ContactView after = view(id);
        audit.record("hse.contact_updated", "hse_contact", id, before, after);
        return after;
    }

    public void remove(UUID id) {
        access.require(Permission.HSE_MANAGE, "keep the emergency contacts");
        ContactView before = view(id);
        jdbc.sql("DELETE FROM hse.contacts WHERE id = :id").param("id", id).update();
        audit.record("hse.contact_removed", "hse_contact", id, before, null);
    }

    private ContactView view(UUID id) {
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(ContactView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Contact", id));
    }

    public record ContactInput(Boolean service, String role, String person, String phone, String email, Integer position) {
    }

    public record ContactView(UUID id, boolean service, String role, String person, String phone, String email, int position, String updatedName,
                              OffsetDateTime updatedAt) {
    }
}
