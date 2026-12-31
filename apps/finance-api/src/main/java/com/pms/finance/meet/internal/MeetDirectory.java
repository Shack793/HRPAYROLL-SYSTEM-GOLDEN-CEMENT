package com.pms.finance.meet.internal;

import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** Everyone on the staff who can be invited to a meeting, read from the sign-in service every few minutes. */
@Component
class MeetDirectory {

    record Person(String id, String username, String name, String detail) {
    }

    private static final Logger log = LoggerFactory.getLogger(MeetDirectory.class);
    private static final Duration FRESH = Duration.ofMinutes(5);
    private static final Duration RETRY = Duration.ofSeconds(30);

    /** What to call someone by the first of their roles found here; earlier roles win. */
    private static final Map<String, String> LABELS = new LinkedHashMap<>();

    static {
        LABELS.put(Roles.EXECUTIVE, "Executive");
        LABELS.put(Roles.GENERAL_MANAGER, "General manager");
        LABELS.put(Roles.FINANCE_MANAGER, "Finance manager");
        LABELS.put(Roles.SALES_MANAGER, "Sales manager");
        LABELS.put(Roles.HR_MANAGER, "HR manager");
        LABELS.put(Roles.OPERATIONS_SUPERVISOR, "Operations supervisor");
        LABELS.put(Roles.QUALITY_MANAGER, "Quality manager");
        LABELS.put(Roles.HSE_MANAGER, "HSE manager");
        LABELS.put(Roles.CORPORATE_AFFAIRS_HEAD, "Corporate affairs");
        LABELS.put(Roles.FINANCE_SUPERVISOR, "Finance");
        LABELS.put(Roles.FINANCE_OFFICER, "Finance");
        LABELS.put(Roles.CASHIER, "Cashier");
        LABELS.put(Roles.CREDIT_CONTROLLER, "Credit control");
        LABELS.put(Roles.AUDITOR, "Audit");
        LABELS.put(Roles.SALES_OFFICER, "Sales");
        LABELS.put(Roles.APPOINTMENT_OFFICER, "Fleet");
        LABELS.put(Roles.PROCUREMENT_OFFICER, "Procurement");
        LABELS.put(Roles.WEIGHBRIDGE_SUPERVISOR, "Weighbridge");
        LABELS.put(Roles.WEIGHBRIDGE_OPERATOR, "Weighbridge");
        LABELS.put(Roles.WAREHOUSE_OFFICER, "Warehouse");
        LABELS.put(Roles.RAW_MATERIAL_OFFICER, "Raw materials");
        LABELS.put(Roles.FINISHED_GOODS_OFFICER, "Finished goods");
        LABELS.put(Roles.CONTROL_ROOM, "Control room");
        LABELS.put(Roles.OPERATIONS_VIEWER, "Operations");
        LABELS.put(Roles.LAB_ANALYST, "Laboratory");
        LABELS.put(Roles.HSE_OFFICER, "HSE");
        LABELS.put(Roles.CORPORATE_AFFAIRS_OFFICER, "Corporate affairs");
        LABELS.put(Roles.HR_ADMIN, "HR");
        LABELS.put(Roles.HR_OFFICER, "HR");
        LABELS.put(Roles.RECEPTIONIST, "Reception");
        LABELS.put(Roles.DRIVER, "Driver");
        LABELS.put(Roles.SYSTEM_ADMIN, "IT");
        LABELS.put(Roles.EMPLOYEE, "Staff");
    }

    private final StaffApi staff;
    private volatile List<Person> people = List.of();
    private volatile Instant loadedAt = Instant.EPOCH;

    MeetDirectory(StaffApi staff) {
        this.staff = staff;
    }

    List<Person> all() {
        if (Duration.between(loadedAt, Instant.now()).compareTo(FRESH) > 0) {
            load();
        }
        return people;
    }

    Optional<Person> find(String id) {
        Optional<Person> found = all().stream().filter(p -> p.id().equals(id)).findFirst();
        if (found.isEmpty() && Duration.between(loadedAt, Instant.now()).compareTo(RETRY) > 0) {
            load();
            found = people.stream().filter(p -> p.id().equals(id)).findFirst();
        }
        return found;
    }

    private synchronized void load() {
        Map<String, Person> found = new LinkedHashMap<>();
        try {
            // Every staff role; portal roles (distributors, retailers) never appear here.
            for (Map.Entry<String, String> role : LABELS.entrySet()) {
                if (Roles.isPortal(role.getKey())) {
                    continue;
                }
                for (StaffApi.Member m : staff.withRole(role.getKey())) {
                    if (m.enabled()) {
                        found.putIfAbsent(m.id(), new Person(m.id(), m.username(),
                                m.name() == null || m.name().isBlank() ? m.username() : m.name(), role.getValue()));
                    }
                }
            }
        } catch (RuntimeException e) {
            log.warn("Staff for eMeet not refreshed: {}", e.getMessage());
            loadedAt = Instant.now().minus(FRESH).plus(RETRY);
            return;
        }
        people = found.values().stream().sorted(Comparator.comparing(p -> p.name().toLowerCase())).toList();
        loadedAt = Instant.now();
    }
}
