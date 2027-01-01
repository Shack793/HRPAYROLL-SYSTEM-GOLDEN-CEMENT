package com.pms.finance.sales.internal;

import com.pms.finance.staff.StaffApi;
import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * A portal user's e-mail is the one on their profile (their sign-in), which they can change themselves.
 * {@code sales.distributor_users.email} is only the copy made when the sign-in was created, so it is
 * refreshed here whenever the profile says otherwise, and used only if the profile can't be read.
 */
@Component
class PortalEmails {

    private static final Logger log = LoggerFactory.getLogger(PortalEmails.class);

    private final JdbcClient jdbc;
    private final StaffApi staff;

    PortalEmails(JdbcClient jdbc, StaffApi staff) {
        this.jdbc = jdbc;
        this.staff = staff;
    }

    /** The current profile e-mails of a customer's active portal users with one of these kinds of access. */
    List<String> of(UUID customerId, Collection<String> access) {
        return jdbc.sql("""
                SELECT user_id, email FROM sales.distributor_users
                WHERE customer_id = :c AND active AND deleted_at IS NULL AND access IN (:a)
                ORDER BY primary_owner DESC, created_at
                """).param("c", customerId).param("a", access).query().listOfRows().stream()
                .map(r -> current((String) r.get("user_id"), (String) r.get("email")))
                .filter(e -> e != null && !e.isBlank()).distinct().toList();
    }

    /** One portal user's current profile e-mail, if they still have an active sign-in on this account. */
    Optional<String> ofUser(UUID customerId, String userId) {
        Map<String, Object> r = jdbc.sql("""
                SELECT user_id, email FROM sales.distributor_users
                WHERE customer_id = :c AND user_id = :u AND active AND deleted_at IS NULL
                """).param("c", customerId).param("u", userId).query().listOfRows().stream().findFirst().orElse(null);
        return r == null ? Optional.empty()
                : Optional.ofNullable(current((String) r.get("user_id"), (String) r.get("email"))).filter(e -> !e.isBlank());
    }

    private String current(String userId, String stored) {
        String copy = norm(stored);
        String profile;
        try {
            profile = staff.member(userId).map(StaffApi.Member::email).map(PortalEmails::norm).orElse(null);
        } catch (RuntimeException e) {
            log.warn("Could not read the profile e-mail of portal user {}: {}", userId, e.getMessage());
            return copy;
        }
        if (profile == null || profile.isBlank()) {
            return copy;
        }
        if (!profile.equals(copy)) {
            jdbc.sql("UPDATE sales.distributor_users SET email = :e, updated_at = now() WHERE user_id = :u")
                    .param("e", profile).param("u", userId).update();
        }
        return profile;
    }

    private static String norm(String e) {
        return e == null ? null : e.trim().toLowerCase(Locale.ROOT);
    }
}
