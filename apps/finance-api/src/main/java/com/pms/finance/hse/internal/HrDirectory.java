// Read-only lookups in the HR app's staff, departments, visitors and attendance, and in the customer list: names to pick, contacts for HSE, hours worked.
package com.pms.finance.hse.internal;

import com.pms.finance.platform.error.BusinessRuleException;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Supplier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

@Component
@Transactional(readOnly = true, propagation = Propagation.REQUIRES_NEW)
class HrDirectory {

    private static final Logger log = LoggerFactory.getLogger(HrDirectory.class);
    static final List<String> LOOKED_UP = List.of("EMPLOYEE", "CLIENT", "VISITOR");

    private final JdbcClient jdbc;

    HrDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    record Hit(String ref, String name, String detail) {
    }

    record Person(String ref, String name, String phone, String email, String company, String department, String emergency) {
    }

    record DepartmentHours(String department, BigDecimal hours, int people) {
    }

    List<Hit> search(String type, String q) {
        String term = q == null ? "" : q.strip();
        if (term.length() < 2) {
            return List.of();
        }
        String like = "%" + term.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%";
        return switch (type == null ? "" : type) {
            case "EMPLOYEE" -> hr(() -> jdbc.sql("""
                    SELECT e.id::text AS ref, u.name, coalesce(d.name, '') AS detail
                    FROM hr.employees e JOIN hr.users u ON u.id = e.user_id LEFT JOIN hr.departments d ON d.id = e.department_id
                    WHERE (u.name ILIKE :q OR e.employee_id ILIKE :q) ORDER BY u.name LIMIT 20
                    """).param("q", like).query(Hit.class).list());
            case "VISITOR" -> hr(() -> jdbc.sql("""
                    SELECT v.id::text AS ref, v.visitor_name AS name, coalesce(v.visitor_company, '') AS detail FROM hr.visitor_logs v
                    WHERE v.visitor_name ILIKE :q AND v.check_in_at >= now() - interval '30 days' ORDER BY v.check_in_at DESC LIMIT 20
                    """).param("q", like).query(Hit.class).list());
            case "CLIENT" -> jdbc.sql("""
                    SELECT c.id::text AS ref, c.name, c.code AS detail FROM customers.customers c
                    WHERE c.name ILIKE :q OR c.code ILIKE :q ORDER BY c.name LIMIT 20
                    """).param("q", like).query(Hit.class).list();
            default -> throw new BusinessRuleException("BAD_CHOICE", "Search staff, clients or visitors.");
        };
    }

    Optional<Person> person(String type, String ref) {
        try {
            return switch (type) {
                case "EMPLOYEE" -> hr(() -> jdbc.sql("""
                        SELECT e.id::text AS ref, u.name, e.phone, u.email, NULL AS company, d.name AS department,
                               nullif(concat_ws(', ', e.emergency_contact_name, e.emergency_contact_relationship, e.emergency_contact_number), '') AS emergency
                        FROM hr.employees e JOIN hr.users u ON u.id = e.user_id LEFT JOIN hr.departments d ON d.id = e.department_id
                        WHERE e.id = :id
                        """).param("id", Long.parseLong(ref)).query(Person.class).optional());
                case "VISITOR" -> hr(() -> jdbc.sql("""
                        SELECT v.id::text AS ref, v.visitor_name AS name, v.visitor_phone AS phone, v.visitor_email AS email, v.visitor_company AS company,
                               NULL AS department, NULL AS emergency
                        FROM hr.visitor_logs v WHERE v.id = :id
                        """).param("id", Long.parseLong(ref)).query(Person.class).optional());
                case "CLIENT" -> jdbc.sql("""
                        SELECT c.id::text AS ref, c.name, c.phone, c.email, c.name AS company, NULL AS department, NULL AS emergency
                        FROM customers.customers c WHERE c.id = :id
                        """).param("id", UUID.fromString(ref)).query(Person.class).optional();
                default -> Optional.empty();
            };
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    List<DepartmentHours> staffHours(LocalDate from, LocalDate to) {
        return hr(() -> jdbc.sql("""
                SELECT coalesce(d.name, 'No department') AS department,
                       coalesce(sum(greatest(coalesce(a.total_hours, 0) - coalesce(a.break_hours, 0), 0)), 0) AS hours,
                       count(DISTINCT a.employee_id)::int AS people
                FROM hr.attendance_records a JOIN hr.employees e ON e.id = a.employee_id LEFT JOIN hr.departments d ON d.id = e.department_id
                WHERE a.date BETWEEN :from AND :to AND NOT coalesce(a.is_absent, false)
                GROUP BY 1 ORDER BY 1
                """).param("from", from).param("to", to).query(DepartmentHours.class).list());
    }

    private static <T> T hr(Supplier<T> query) {
        try {
            return query.get();
        } catch (DataAccessException e) {
            log.warn("HR tables could not be read: {}", e.getMostSpecificCause().getMessage());
            throw new BusinessRuleException("HR_UNAVAILABLE", "HR's staff, visitor and attendance lists are not shared with this system yet."
                    + " Type the person's details instead, or ask the administrator to share them.");
        }
    }
}
