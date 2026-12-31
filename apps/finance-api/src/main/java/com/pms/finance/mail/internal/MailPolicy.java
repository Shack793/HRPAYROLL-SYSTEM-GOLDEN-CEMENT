package com.pms.finance.mail.internal;

import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import jakarta.mail.internet.InternetAddress;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.BAD_REQUEST;

final class MailPolicy {
    static final Set<String> FOLDERS = Set.of("INBOX", "DRAFTS", "OUTBOX", "SENT", "ARCHIVE", "SPAM", "TRASH");
    static void staff(CurrentUser user) {
        boolean known = user.roles().stream().anyMatch(r -> Roles.ALL.contains(r) && !Roles.isPortal(r));
        if (user.service() || user.customerId() != null || user.has(Permission.PORTAL_SELF) || !known)
            throw new AccessDeniedException("Webmail is available to employees and managers.");
    }
    static List<String> addresses(String value) {
        if (value == null || value.isBlank()) return List.of();
        if (value.length() > 4000 || value.contains("\r") || value.contains("\n")) throw bad("Invalid email addresses.");
        try {
            List<String> addresses = new ArrayList<>();
            for (InternetAddress a : InternetAddress.parse(value, true)) {
                a.validate();
                if (a.isGroup() || !a.getAddress().contains("@")) throw bad("Use complete email addresses.");
                addresses.add(a.getAddress().toLowerCase(Locale.ROOT));
            }
            if (addresses.size() > 50) throw bad("Send to no more than 50 recipients.");
            return addresses.stream().distinct().toList();
        } catch (jakarta.mail.MessagingException e) { throw bad("Check the email addresses."); }
    }
    static String automaticAddress(CurrentUser user, String domain) {
        String name = Objects.toString(user.username(), "staff").split("@")[0].toLowerCase(Locale.ROOT)
            .replaceAll("[^a-z0-9._-]", "");
        if (name.isBlank()) name = "staff";
        if (name.length() > 35) name = name.substring(0, 35);
        String suffix = UUID.nameUUIDFromBytes(user.id().getBytes(StandardCharsets.UTF_8)).toString().substring(0, 8);
        return name + "." + suffix + "@" + domain;
    }
    static ResponseStatusException bad(String message) { return new ResponseStatusException(BAD_REQUEST, message); }
}
