// Who is told about HSE events and when: serious or dangerous events at once, and overdue high-priority actions step by step up to top management.
package com.pms.finance.hse.internal;

import com.pms.finance.notifications.NotificationsApi;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.staff.StaffApi;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
class HseEscalation {

    private static final Logger log = LoggerFactory.getLogger(HseEscalation.class);

    static final List<String> DEPARTMENTS = List.of("PRODUCTION", "LABORATORY", "MAINTENANCE", "WAREHOUSE", "WEIGHBRIDGE_GATE", "FLEET", "OFFICES");
    static final List<String> PLANT_DEPARTMENTS = List.of("PRODUCTION", "MAINTENANCE", "WAREHOUSE", "WEIGHBRIDGE_GATE", "FLEET");
    static final List<String> HIGH_POTENTIAL = List.of("HIGH", "MAJOR");
    static final int TOP_MANAGEMENT_AFTER_DAYS = 7;
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm");
    private static final Map<String, String> DEPARTMENT_WORDS = Map.of("PRODUCTION", "Production", "LABORATORY", "Laboratory", "MAINTENANCE",
            "Maintenance", "WAREHOUSE", "Warehouse", "WEIGHBRIDGE_GATE", "Weighbridge and gate", "FLEET", "Fleet and transport", "OFFICES",
            "Offices and other");
    private static final Map<String, String> KIND_WORDS = Map.ofEntries(Map.entry("OBSERVATION", "unsafe act or condition"),
            Map.entry("NEAR_MISS", "near miss"), Map.entry("FIRST_AID", "first aid case"), Map.entry("MEDICAL_TREATMENT", "medical treatment case"),
            Map.entry("RESTRICTED_WORK", "restricted work case"), Map.entry("LOST_TIME", "lost time injury"), Map.entry("FATALITY", "fatality"),
            Map.entry("PROPERTY_DAMAGE", "property damage"), Map.entry("FIRE", "fire"), Map.entry("ENVIRONMENTAL", "spill or environmental release"),
            Map.entry("VEHICLE", "vehicle incident"), Map.entry("CHEMICAL_EXPOSURE", "chemical exposure"),
            Map.entry("UNSAFE_EQUIPMENT", "unsafe equipment or method"), Map.entry("NON_COMPLIANCE", "suspected non-compliance"));

    private final JdbcClient jdbc;
    private final StaffApi staff;
    private final NotificationsApi notifications;
    private final FinanceClock clock;
    private final AuditService audit;

    HseEscalation(JdbcClient jdbc, StaffApi staff, NotificationsApi notifications, FinanceClock clock, AuditService audit) {
        this.jdbc = jdbc;
        this.staff = staff;
        this.notifications = notifications;
        this.clock = clock;
        this.audit = audit;
    }

    static boolean needed(Incidents.IncidentView i) {
        return i.dangerNow() || Incidents.SERIOUS.contains(i.kind()) || i.potential() != null && HIGH_POTENTIAL.contains(i.potential());
    }

    static List<String> managers(String department) {
        if ("LABORATORY".equals(department)) {
            return List.of(Roles.QUALITY_MANAGER);
        }
        return "OFFICES".equals(department) ? List.of() : List.of(Roles.OPERATIONS_SUPERVISOR);
    }

    @Transactional
    void incident(Incidents.IncidentView i) {
        if (!needed(i) || i.escalatedAt() != null) {
            return;
        }
        List<String> roles = new ArrayList<>(List.of(Roles.HSE_MANAGER, Roles.HSE_OFFICER));
        roles.addAll(managers(i.department()));
        if (i.classLevel() == Incidents.EXTERNAL_CLASS) {
            roles.add(Roles.GENERAL_MANAGER);
        }
        Set<String> to;
        try {
            to = emails(roles);
        } catch (RuntimeException e) {
            log.warn("Could not look up who to tell about {} ({}); it is tried again in a few minutes", i.incidentNo(), e.getMessage());
            return;
        }
        String what = KIND_WORDS.getOrDefault(i.kind(), "event");
        String subject = i.incidentNo() + (i.dangerNow() ? ": danger now, " : ": ") + what + " at " + i.area();
        StringBuilder body = new StringBuilder("Hello,\n\n").append(i.incidentNo()).append(" was reported: ").append(what).append(" at ").append(i.area());
        if (i.department() != null) {
            body.append(" (").append(DEPARTMENT_WORDS.get(i.department())).append(")");
        }
        body.append(", ").append(WHEN.format(i.occurredAt().atZoneSameInstant(clock.zone()))).append(".\n\n").append(shorten(i.description(), 400)).append("\n\n");
        if (i.dangerNow()) {
            body.append("The person reporting it says there is danger now.\n");
        }
        if (i.workStoppedAt() != null && i.workResumedAt() == null) {
            body.append("Work has been stopped until the controls are in place.\n");
        }
        if (i.immediateAction() != null) {
            body.append("Done straight away: ").append(shorten(i.immediateAction(), 300)).append("\n");
        }
        body.append("Reported by ").append(i.reportedName()).append(".\n\nPlease open ").append(i.incidentNo())
                .append(" on the HSE incidents page.\n\nGolden Cement HSE");
        for (String email : to) {
            notifications.queue(NotificationsApi.Message.email(email, subject, body.toString(), "hse_incident", i.id(),
                    "hse-escalate:" + i.id() + ":" + email));
        }
        jdbc.sql("UPDATE hse.incidents SET escalated_at = :now WHERE id = :id AND escalated_at IS NULL").param("now", clock.now())
                .param("id", i.id()).update();
        audit.record("hse.incident_escalated", "hse_incident", i.id(), null, Map.of("no", i.incidentNo(), "people", to.size(), "roles", roles));
    }

    void askReview(Incidents.IncidentView i) {
        if (i.department() == null) {
            return;
        }
        Set<String> to;
        try {
            to = emails(Incidents.headRoles(i.department()));
        } catch (RuntimeException e) {
            log.warn("Could not look up the department head for {} ({})", i.incidentNo(), e.getMessage());
            return;
        }
        String what = KIND_WORDS.getOrDefault(i.kind(), "event");
        String subject = i.incidentNo() + ": please review this report for " + DEPARTMENT_WORDS.get(i.department());
        String body = "Hello,\n\n" + i.incidentNo() + " was reported for " + DEPARTMENT_WORDS.get(i.department()) + ": " + what + " at " + i.area() + ".\n\n"
                + shorten(i.description(), 400) + "\n\nAs head of the department, please add your comments and submit your review on the"
                + " Report a safety concern page. The HSE team goes ahead with it at the same time.\n\nGolden Cement HSE";
        for (String email : to) {
            notifications.queue(NotificationsApi.Message.email(email, subject, body, "hse_incident", i.id(), "hse-review:" + i.id() + ":" + email));
        }
    }

    private static final Map<String, String> PAPER_WORDS = Map.of("ROADWORTHY", "roadworthy certificate", "INSURANCE", "insurance", "LICENCE",
            "driving licence");

    int paperAlerts(List<HseDashboard.Paper> papers) {
        if (papers.isEmpty()) {
            return 0;
        }
        Set<String> to;
        try {
            to = emails(List.of(Roles.HSE_OFFICER, Roles.HSE_MANAGER));
        } catch (RuntimeException e) {
            log.warn("Could not look up the HSE team for paper alerts ({}); it is tried again tomorrow", e.getMessage());
            return 0;
        }
        DateTimeFormatter day = DateTimeFormatter.ofPattern("dd/MM/yyyy");
        int sent = 0;
        for (HseDashboard.Paper p : papers) {
            boolean expired = p.daysLeft() < 0;
            String what = PAPER_WORDS.getOrDefault(p.paper(), "papers");
            String whose = "DRIVER".equals(p.holderType()) ? p.holder() + "'s " + what : p.holder() + ": " + what;
            String subject = expired ? whose + " has expired (" + p.until().format(day) + ")"
                    : whose + " expires on " + p.until().format(day) + " (" + p.daysLeft() + (p.daysLeft() == 1 ? " day)" : " days)");
            String body = "Hello,\n\n" + subject + ".\n\n" + (expired ? "The " + ("DRIVER".equals(p.holderType()) ? "driver" : "truck")
                    + " should not go on the road until it is renewed. " : "Please make sure it is renewed in time. ")
                    + "Fleet keeps the dates on the truck and driver records; the HSE dashboard lists every paper due in the next "
                    + HseDashboard.PAPERS_WINDOW_DAYS + " days.\n\nGolden Cement HSE";
            String stage = expired ? "expired" : "due";
            for (String email : to) {
                notifications.queue(NotificationsApi.Message.email(email, subject, body, "DRIVER".equals(p.holderType()) ? "fleet_driver" : "fleet_vehicle",
                        p.holderId(), "hse-paper:" + p.holderId() + ":" + p.paper() + ":" + p.until() + ":" + stage + ":" + email));
            }
            sent++;
        }
        return sent;
    }

    @Transactional
    int overdueActions() {
        LocalDate today = clock.today();
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT id, action_no, title, owner_name, due_on, department, escalation, source_no FROM hse.actions
                WHERE status = 'OPEN' AND priority = 'HIGH' AND due_on < :today AND escalation < 2
                ORDER BY due_on
                """).param("today", today).query().listOfRows();
        int raised = 0;
        for (Map<String, Object> r : rows) {
            LocalDate due = ((java.sql.Date) r.get("due_on")).toLocalDate();
            long late = ChronoUnit.DAYS.between(due, today);
            int level = late >= TOP_MANAGEMENT_AFTER_DAYS ? 2 : 1;
            int current = ((Number) r.get("escalation")).intValue();
            if (level <= current) {
                continue;
            }
            String department = (String) r.get("department");
            List<String> roles = new ArrayList<>(List.of(Roles.HSE_MANAGER));
            roles.addAll(managers(department));
            if (level == 2) {
                roles.add(Roles.EXECUTIVE);
                roles.add(Roles.GENERAL_MANAGER);
            }
            Set<String> to;
            try {
                to = emails(roles);
            } catch (RuntimeException e) {
                log.warn("Could not look up who to tell about overdue action {} ({}); it is tried again next hour", r.get("action_no"), e.getMessage());
                continue;
            }
            String no = (String) r.get("action_no");
            String subject = no + " is " + late + (late == 1 ? " day" : " days") + " overdue: high priority HSE action";
            String body = "Hello,\n\nThe high priority HSE action " + no + (r.get("source_no") == null ? "" : " (from " + r.get("source_no") + ")")
                    + " is still open, " + late + (late == 1 ? " day" : " days") + " after its due date of " + due.format(DateTimeFormatter.ofPattern("dd/MM/yyyy"))
                    + ".\n\nAction: " + shorten((String) r.get("title"), 300) + "\nOwner: " + r.get("owner_name")
                    + (department == null ? "" : "\nDepartment: " + DEPARTMENT_WORDS.get(department))
                    + "\n\n" + (level == 2 ? "It has gone up to top management because the risk is still not controlled. "
                    : "It now goes to the department manager and the head of HSE. ")
                    + "Please make sure it is done, or agree a new date with HSE.\n\nGolden Cement HSE";
            UUID id = (UUID) r.get("id");
            for (String email : to) {
                notifications.queue(NotificationsApi.Message.email(email, subject, body, "hse_action", id, "hse-overdue:" + id + ":" + level + ":" + email));
            }
            jdbc.sql("UPDATE hse.actions SET escalation = :level, escalated_at = :now WHERE id = :id AND escalation < :level")
                    .param("level", level).param("now", clock.now()).param("id", id).update();
            audit.record("hse.action_escalated", "hse_action", id, Map.of("escalation", current), Map.of("escalation", level, "daysLate", late,
                    "people", to.size()));
            raised++;
        }
        return raised;
    }

    @Transactional(readOnly = true)
    List<UUID> pending() {
        return jdbc.sql("""
                SELECT id FROM hse.incidents
                WHERE escalated_at IS NULL AND status <> 'CLOSED' AND reported_at >= :from
                  AND (danger_now OR kind IN (:serious) OR potential IN (:high))
                ORDER BY reported_at LIMIT 50
                """).param("from", clock.now().minusHours(24)).param("serious", Incidents.SERIOUS).param("high", HIGH_POTENTIAL)
                .query(UUID.class).list();
    }

    private Set<String> emails(List<String> roles) {
        Set<String> out = new LinkedHashSet<>();
        roles.stream().distinct().flatMap(r -> staff.withRole(r).stream()).filter(StaffApi.Member::enabled)
                .map(StaffApi.Member::email).filter(e -> e != null && !e.isBlank()).map(String::strip).forEach(out::add);
        return out;
    }

    private static String shorten(String text, int most) {
        if (text == null) {
            return "";
        }
        String t = text.strip();
        return t.length() <= most ? t : t.substring(0, most - 1).stripTrailing() + "…";
    }
}
