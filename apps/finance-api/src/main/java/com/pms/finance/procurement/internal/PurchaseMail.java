// Plain emails about purchasing, queued through notifications; a failure here never stops the purchase itself.
package com.pms.finance.procurement.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.util.List;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

@Component
class PurchaseMail {

    private static final Logger log = LoggerFactory.getLogger(PurchaseMail.class);

    private final StaffApi staff;
    private final NotificationsApi notifications;

    PurchaseMail(StaffApi staff, NotificationsApi notifications) {
        this.staff = staff;
        this.notifications = notifications;
    }

    void toGeneralManagers(String subject, String body, String relatedType, UUID relatedId, String key) {
        try {
            List<String> emails = staff.withRole(Roles.GENERAL_MANAGER).stream().filter(StaffApi.Member::enabled)
                    .map(StaffApi.Member::email).filter(e -> e != null && !e.isBlank()).distinct().toList();
            for (String email : emails) {
                notifications.queue(NotificationsApi.Message.email(email, subject, body, relatedType, relatedId, key + ":" + email));
            }
        } catch (RuntimeException e) {
            log.warn("Could not tell the general manager about {} ({})", subject, e.getMessage());
        }
    }

    boolean to(String email, String subject, String body, String relatedType, UUID relatedId, String key) {
        if (email == null || email.isBlank()) {
            return false;
        }
        try {
            notifications.queue(NotificationsApi.Message.email(email.strip(), subject, body, relatedType, relatedId, key));
            return true;
        } catch (RuntimeException e) {
            log.warn("Could not queue the email {} ({})", subject, e.getMessage());
            return false;
        }
    }
}
