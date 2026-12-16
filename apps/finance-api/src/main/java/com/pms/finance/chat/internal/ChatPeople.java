package com.pms.finance.chat.internal;

import com.pms.finance.platform.live.LiveAudience;
import com.pms.finance.platform.live.LiveHub;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.Permission;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.sales.SalesDirectory;
import java.util.Arrays;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Component;

/**
 * Who is writing, and which conversations reach them: a distributor's own team, a retailer, or staff with the desks they
 * belong to and the desks they supervise. Also tags each live connection so a message reaches only its two parties.
 */
@Component
class ChatPeople implements LiveAudience {

    /**
     * @param customerId the distributor a portal sign-in belongs to
     * @param retailer   a retailer the distributor added: writes only to that distributor
     * @param desks      the desks a member of staff answers for
     * @param watching   the desks they supervise: they read and join those conversations
     */
    record Who(String id, String name, boolean portal, UUID customerId, boolean retailer, Set<Desk> desks, Set<Desk> watching) {

        boolean staff() {
            return !portal;
        }

        /** The distributor whose team they are on, never a retailer's. */
        String team() {
            return portal && !retailer ? customerId.toString() : null;
        }

        boolean owns(String type, String key) {
            return switch (type) {
                case "DESK" -> Desk.of(key).map(desks::contains).orElse(false);
                case "CUSTOMER" -> key.equals(team());
                case "USER" -> key.equals(id);
                default -> false;
            };
        }

        boolean watches(String type, String key) {
            return "DESK".equals(type) && Desk.of(key).map(watching::contains).orElse(false);
        }

        /** The desks they may write for: their own, then those they supervise. */
        List<Desk> speaksFor() {
            return Arrays.stream(Desk.values()).filter(d -> desks.contains(d) || watching.contains(d)).toList();
        }
    }

    private final SalesDirectory directory;

    ChatPeople(SalesDirectory directory) {
        this.directory = directory;
    }

    Who current() {
        return who(CurrentUserProvider.current()).orElseThrow(() -> new AccessDeniedException("Messages aren't open to this sign-in."));
    }

    java.util.Optional<Who> who(CurrentUser u) {
        if (u == null || u.service() || u.isSystem()) {
            return java.util.Optional.empty();
        }
        if (u.has(Permission.PORTAL_SELF) && u.customerId() != null) {
            String access = directory.portalAccess(u.id(), u.customerId(), u.hasRole(Roles.RETAILER));
            if ("NONE".equals(access)) {
                return java.util.Optional.empty();
            }
            return java.util.Optional.of(new Who(u.id(), u.label(), true, u.customerId(), "BUYER".equals(access), Set.of(), Set.of()));
        }
        if (!u.has(Permission.FINANCE_VIEW) && !u.has(Permission.OPERATIONS_VIEW) && !u.has(Permission.COMPLIANCE_VIEW)) {
            return java.util.Optional.empty();
        }
        Set<Desk> desks = EnumSet.noneOf(Desk.class);
        Set<Desk> watching = EnumSet.noneOf(Desk.class);
        for (Desk d : Desk.values()) {
            if (d.roles.stream().anyMatch(u::hasRole)) {
                desks.add(d);
            } else if (d.supervisedBy(u.roles())) {
                watching.add(d);
            }
        }
        return java.util.Optional.of(new Who(u.id(), u.label(), false, null, false, Set.copyOf(desks), Set.copyOf(watching)));
    }

    /* ------------------------------------------------------------ live delivery */

    static String deskTag(Desk d) {
        return "chat:desk:" + d.name();
    }

    static String watchTag(Desk d) {
        return "chat:watch:" + d.name();
    }

    static String customerTag(String customerId) {
        return "chat:customer:" + customerId;
    }

    /** The connections a party's messages go to. */
    static Set<String> tags(String type, String key) {
        return switch (type) {
            case "DESK" -> Desk.of(key).map(d -> Set.of(deskTag(d), watchTag(d))).orElse(Set.of());
            case "CUSTOMER" -> Set.of(customerTag(key));
            case "USER" -> Set.of(LiveHub.userTag(key));
            default -> Set.of();
        };
    }

    @Override
    public Set<String> tags(CurrentUser user) {
        return who(user).map(w -> {
            Set<String> tags = new HashSet<>();
            w.desks().forEach(d -> tags.add(deskTag(d)));
            w.watching().forEach(d -> tags.add(watchTag(d)));
            if (w.team() != null) {
                tags.add(customerTag(w.team()));
            }
            return tags;
        }).orElse(Set.of());
    }

    static String deskLabels(Set<Desk> desks) {
        return Arrays.stream(Desk.values()).filter(desks::contains).map(d -> d.label).collect(Collectors.joining(", "));
    }
}
