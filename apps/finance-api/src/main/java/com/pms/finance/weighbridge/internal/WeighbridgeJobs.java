package com.pms.finance.weighbridge.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import com.pms.finance.weighbridge.internal.Tickets.TicketView;
import java.util.List;
import net.javacrumbs.shedlock.spring.annotation.SchedulerLock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Tells the operations supervisors about trucks on site, or company trips out, longer than the plant allows. Once per ticket. */
@Component
class WeighbridgeJobs {

    private static final Logger log = LoggerFactory.getLogger(WeighbridgeJobs.class);
    private static final CurrentUser ACTOR = CurrentUser.system("Weighbridge alerts");

    private final Tickets tickets;
    private final StaffApi staff;
    private final NotificationsApi notifications;
    private final TransactionTemplate tx;

    WeighbridgeJobs(Tickets tickets, StaffApi staff, NotificationsApi notifications,
                    org.springframework.transaction.PlatformTransactionManager txm) {
        this.tickets = tickets;
        this.staff = staff;
        this.notifications = notifications;
        this.tx = new TransactionTemplate(txm);
    }

    @Scheduled(cron = "0 */15 * * * *", zone = "Africa/Accra")
    @SchedulerLock(name = "weighbridge.overdue-tickets")
    public void overdueTickets() {
        CurrentUserProvider.runAs(ACTOR, () -> tx.executeWithoutResult(s -> {
            List<TicketView> overdue = tickets.overdue();
            if (overdue.isEmpty()) {
                return;
            }
            List<String> to;
            try {
                to = staff.withRole(Roles.OPERATIONS_SUPERVISOR).stream().filter(StaffApi.Member::enabled).map(StaffApi.Member::email)
                        .filter(e -> e != null && !e.isBlank()).toList();
            } catch (RuntimeException e) {
                log.warn("Could not look up the operations supervisors: {}", e.getMessage());
                return;
            }
            for (TicketView t : overdue) {
                String what = "SUPPLIER_DELIVERY".equals(t.kind())
                        ? t.vehicleReg() + " (" + t.supplierName() + ") has been on site since " + t.firstAt().toLocalTime().withNano(0)
                        : t.vehicleReg() + " has been out on trip " + t.apptNo() + " since " + t.firstAt().toLocalDateTime().withNano(0);
                for (String email : to) {
                    notifications.queue(NotificationsApi.Message.email(email, "Weighbridge ticket " + t.ticketNo() + " is still open",
                            "Hello,\n\n" + what + ". Ticket " + t.ticketNo() + " is " + Tickets.label(t.status())
                                    + ". Please check it on the weighbridge screen.\n\nGolden Cement plant operations",
                            "weighbridge_ticket", t.id(), "ticket-open:" + t.id() + ":" + email));
                }
                tickets.alerted(t.id());
            }
        }));
    }
}
