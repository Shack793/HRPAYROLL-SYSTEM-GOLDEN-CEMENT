package com.pms.finance.chat.internal;

import com.pms.finance.platform.security.Roles;
import java.util.Arrays;
import java.util.Optional;
import java.util.Set;

/** A desk: everyone holding one of its roles answers for it. */
enum Desk {

    SALES("Sales", false, Set.of(Roles.SALES_OFFICER, Roles.SALES_MANAGER)),
    ACCOUNTS("Accounts", false, Set.of(Roles.CASHIER, Roles.CREDIT_CONTROLLER)),
    WEIGHBRIDGE("Weighbridge", true, Set.of(Roles.WEIGHBRIDGE_OPERATOR, Roles.WEIGHBRIDGE_SUPERVISOR)),
    GATE("Gate", true, Set.of(Roles.WEIGHBRIDGE_OPERATOR)),
    LOADING_BAY("Loading bay", true, Set.of(Roles.FINISHED_GOODS_OFFICER)),
    APPOINTMENTS("Appointments", true, Set.of(Roles.APPOINTMENT_OFFICER));

    final String label;
    /** A plant desk: a distributor writes to it only about one of its own loading slips. */
    final boolean plant;
    final Set<String> roles;

    Desk(String label, boolean plant, Set<String> roles) {
        this.label = label;
        this.plant = plant;
        this.roles = roles;
    }

    /** Who reads and joins this desk's conversations without belonging to it. */
    boolean supervisedBy(Set<String> userRoles) {
        return plant ? userRoles.contains(Roles.OPERATIONS_SUPERVISOR) : userRoles.contains(Roles.SALES_MANAGER);
    }

    /** Distributors write to Sales, Accounts and the three desks a truck passes; never to Appointments (the company fleet). */
    boolean openToDistributors() {
        return this != APPOINTMENTS;
    }

    static Optional<Desk> of(String code) {
        return Arrays.stream(values()).filter(d -> d.name().equalsIgnoreCase(code == null ? "" : code.strip())).findFirst();
    }
}
