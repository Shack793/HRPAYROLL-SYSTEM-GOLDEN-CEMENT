package com.pms.finance.chat.internal;

import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/** The staff people may write to one-to-one: the plant, sales and finance, read from the sign-in service every few minutes. */
@Component
class StaffDirectory {

    record Person(String id, String name, String username, String detail) {
    }

    private static final Logger log = LoggerFactory.getLogger(StaffDirectory.class);
    private static final Duration FRESH = Duration.ofMinutes(5);
    private static final Duration RETRY = Duration.ofSeconds(30);

    /** Role → what to call someone who holds it but sits at no desk. */
    private static final Map<String, String> OTHER_ROLES = new LinkedHashMap<>();

    static {
        OTHER_ROLES.put(Roles.OPERATIONS_SUPERVISOR, "Operations supervisor");
        OTHER_ROLES.put(Roles.SALES_MANAGER, "Sales manager");
        OTHER_ROLES.put(Roles.FINANCE_MANAGER, "Finance");
        OTHER_ROLES.put(Roles.FINANCE_SUPERVISOR, "Finance");
        OTHER_ROLES.put(Roles.FINANCE_OFFICER, "Finance");
        OTHER_ROLES.put(Roles.RAW_MATERIAL_OFFICER, "Raw materials");
        OTHER_ROLES.put(Roles.WAREHOUSE_OFFICER, "Warehouse");
        OTHER_ROLES.put(Roles.OPERATIONS_VIEWER, "Operations");
        OTHER_ROLES.put(Roles.HSE_MANAGER, "HSE");
        OTHER_ROLES.put(Roles.HSE_OFFICER, "HSE");
        OTHER_ROLES.put(Roles.QUALITY_MANAGER, "Laboratory");
        OTHER_ROLES.put(Roles.LAB_ANALYST, "Laboratory");
        OTHER_ROLES.put(Roles.GENERAL_MANAGER, "General manager");
        OTHER_ROLES.put(Roles.CONTROL_ROOM, "Control room");
        OTHER_ROLES.put(Roles.PROCUREMENT_OFFICER, "Procurement");
        OTHER_ROLES.put(Roles.CORPORATE_AFFAIRS_HEAD, "Corporate affairs");
        OTHER_ROLES.put(Roles.CORPORATE_AFFAIRS_OFFICER, "Corporate affairs");
    }

    private final StaffApi staff;
    private volatile List<Person> people = List.of();
    private volatile Instant loadedAt = Instant.EPOCH;

    StaffDirectory(StaffApi staff) {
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
        Map<String, StaffApi.Member> members = new LinkedHashMap<>();
        Map<String, Set<Desk>> desks = new LinkedHashMap<>();
        Map<String, String> other = new LinkedHashMap<>();
        try {
            for (Desk d : Desk.values()) {
                for (String role : d.roles) {
                    for (StaffApi.Member m : staff.withRole(role)) {
                        members.putIfAbsent(m.id(), m);
                        desks.computeIfAbsent(m.id(), k -> EnumSet.noneOf(Desk.class)).add(d);
                    }
                }
            }
            OTHER_ROLES.forEach((role, label) -> {
                for (StaffApi.Member m : staff.withRole(role)) {
                    members.putIfAbsent(m.id(), m);
                    other.putIfAbsent(m.id(), label);
                }
            });
        } catch (RuntimeException e) {
            log.warn("Staff for Messages not refreshed: {}", e.getMessage());
            loadedAt = Instant.now().minus(FRESH).plus(RETRY);
            return;
        }
        List<Person> list = new ArrayList<>();
        members.values().stream().filter(StaffApi.Member::enabled).forEach(m -> {
            Set<Desk> at = desks.getOrDefault(m.id(), Set.of());
            String detail = at.isEmpty() ? other.getOrDefault(m.id(), "Staff") : ChatPeople.deskLabels(at);
            String name = m.name() == null || m.name().isBlank() ? m.username() : m.name();
            list.add(new Person(m.id(), name, m.username(), detail));
        });
        list.sort(Comparator.comparing(p -> p.name().toLowerCase()));
        people = List.copyOf(list);
        loadedAt = Instant.now();
    }
}
