// The hazard register scored on a 5 by 5 matrix, and workplace inspections against fixed checklists.
package com.pms.finance.hse.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.Json;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Registers {

    static final List<String> CONTROL_LEVELS = List.of("ELIMINATION", "SUBSTITUTION", "ENGINEERING", "ADMINISTRATIVE", "PPE");
    static final List<String> ASPECTS = List.of("SAFETY", "HEALTH", "ENVIRONMENT");
    static final List<String> OCCASIONS = List.of("ROUTINE", "NON_ROUTINE", "EMERGENCY", "CONTRACTOR", "CHANGE");

    static final Map<String, List<String>> CHECKLISTS = checklists();

    private static final String RISKS = """
            SELECT r.id, r.risk_no, r.area, r.activity, r.hazard, r.consequence, r.aspect, r.occasion, r.likelihood, r.severity, r.score, r.controls,
                   r.control_level,
                   r.residual_likelihood, r.residual_severity, r.residual_score,
                   CASE WHEN r.score >= 20 THEN 'EXTREME' WHEN r.score >= 10 THEN 'HIGH' WHEN r.score >= 5 THEN 'MEDIUM' ELSE 'LOW' END AS rating,
                   CASE WHEN r.residual_score >= 20 THEN 'EXTREME' WHEN r.residual_score >= 10 THEN 'HIGH' WHEN r.residual_score >= 5 THEN 'MEDIUM'
                        ELSE 'LOW' END AS residual_rating,
                   r.owner_name, r.review_on, (r.status = 'ACTIVE' AND r.review_on <= :soon) AS review_due, r.status, r.retire_reason,
                   r.updated_name, r.updated_at,
                   (SELECT count(*) FROM hse.actions a WHERE a.source_id = r.id AND a.status = 'OPEN')::int AS open_actions
            FROM hse.risks r
            """;

    private static final String INSPECTIONS = """
            SELECT n.id, n.inspection_no, n.kind, n.area, n.inspected_on, n.checked, n.failed, n.note, n.created_name, n.created_at,
                   (SELECT count(*) FROM hse.actions a WHERE a.source_id = n.id AND a.status = 'OPEN')::int AS open_actions,
                   (SELECT count(*) FROM hse.files f WHERE f.subject_id = n.id)::int AS files
            FROM hse.inspections n
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Json json;

    Registers(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock, Json json) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.json = json;
    }

    record RiskInput(String area, String activity, String hazard, String consequence, Integer likelihood, Integer severity, String controls,
                     String controlLevel, Integer residualLikelihood, Integer residualSeverity, String ownerName, LocalDate reviewOn, String aspect,
                     String occasion) {
    }

    record RiskView(UUID id, String riskNo, String area, String activity, String hazard, String consequence, String aspect, String occasion,
                    int likelihood, int severity, int score,
                    String controls, String controlLevel, int residualLikelihood, int residualSeverity, int residualScore, String rating,
                    String residualRating, String ownerName, LocalDate reviewOn, boolean reviewDue, String status, String retireReason,
                    String updatedName, OffsetDateTime updatedAt, int openActions) {
    }

    record InspectionItem(String item, Boolean ok, String note, Boolean na) {

        InspectionItem(String item, Boolean ok, String note) {
            this(item, ok, note, null);
        }
    }

    record InspectionInput(String kind, String area, LocalDate inspectedOn, List<InspectionItem> items, String note) {
    }

    record InspectionView(UUID id, String inspectionNo, String kind, String area, LocalDate inspectedOn, int checked, int failed, String note,
                          String createdName, OffsetDateTime createdAt, int openActions, int files) {
    }

    RiskView addRisk(RiskInput in) {
        Risk r = risk(in);
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.risks (id, risk_no, area, activity, hazard, consequence, aspect, occasion, likelihood, severity, controls, control_level,
                    residual_likelihood, residual_severity, owner_name, review_on, created_by, created_name, updated_by, updated_name)
                VALUES (:id, :no, :area, :activity, :hazard, :consequence, :aspect, :occasion, :l, :s, :controls, :level, :rl, :rs, :owner, :review,
                    :by, :name, :by, :name)
                """).param("id", id).param("no", numbers.next("RSK", clock.today().getYear())).param("area", r.area()).param("activity", r.activity())
                .param("hazard", r.hazard()).param("consequence", r.consequence()).param("aspect", r.aspect()).param("occasion", r.occasion())
                .param("l", r.likelihood()).param("s", r.severity()).param("controls", r.controls()).param("level", r.controlLevel())
                .param("rl", r.residualLikelihood()).param("rs", r.residualSeverity()).param("owner", r.ownerName()).param("review", r.reviewOn())
                .param("by", me.id()).param("name", me.label()).update();
        RiskView created = getRisk(id);
        audit.record("hse.risk_added", "hse_risk", id, null, Map.of("no", created.riskNo(), "hazard", r.hazard(), "score", created.score(),
                "residual", created.residualScore()));
        return created;
    }

    RiskView changeRisk(UUID id, RiskInput in) {
        RiskView before = getRisk(id);
        if (!before.status().equals("ACTIVE")) {
            throw new BusinessRuleException("RETIRED", before.riskNo() + " is retired.");
        }
        Risk r = risk(in);
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE hse.risks SET area = :area, activity = :activity, hazard = :hazard, consequence = :consequence, aspect = :aspect,
                    occasion = :occasion, likelihood = :l, severity = :s,
                    controls = :controls, control_level = :level, residual_likelihood = :rl, residual_severity = :rs, owner_name = :owner,
                    review_on = :review, updated_by = :by, updated_name = :name, version = version + 1, updated_at = :now
                WHERE id = :id AND status = 'ACTIVE'
                """).param("area", r.area()).param("activity", r.activity()).param("hazard", r.hazard()).param("consequence", r.consequence())
                .param("aspect", r.aspect()).param("occasion", r.occasion()).param("l", r.likelihood()).param("s", r.severity()).param("controls", r.controls()).param("level", r.controlLevel())
                .param("rl", r.residualLikelihood()).param("rs", r.residualSeverity()).param("owner", r.ownerName()).param("review", r.reviewOn())
                .param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        RiskView after = getRisk(id);
        audit.record("hse.risk_changed", "hse_risk", id, before, after);
        return after;
    }

    RiskView retireRisk(UUID id, String reason) {
        RiskView before = getRisk(id);
        String r = OperationsAccess.requiredText(reason, 500, "Say why the hazard no longer applies.");
        CurrentUser me = access.user();
        int changed = jdbc.sql("""
                UPDATE hse.risks SET status = 'RETIRED', retire_reason = :reason, updated_by = :by, updated_name = :name, version = version + 1,
                    updated_at = :now
                WHERE id = :id AND status = 'ACTIVE'
                """).param("reason", r).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("RETIRED", before.riskNo() + " is already retired.");
        }
        audit.record("hse.risk_retired", "hse_risk", id, Map.of("status", before.status()), Map.of("status", "RETIRED", "reason", r));
        return getRisk(id);
    }

    @Transactional(readOnly = true)
    RiskView getRisk(UUID id) {
        return jdbc.sql(RISKS + " WHERE r.id = :id").param("id", id).param("soon", clock.today().plusDays(30)).query(RiskView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Hazard", id));
    }

    @Transactional(readOnly = true)
    List<RiskView> risks(String status) {
        String s = status == null || status.isBlank() ? "ACTIVE" : Values.oneOf(status, List.of("ACTIVE", "RETIRED", "ALL"), "Choose active, retired or all.");
        String where = s.equals("ALL") ? "" : " WHERE r.status = :status";
        return jdbc.sql(RISKS + where + " ORDER BY r.status, r.residual_score DESC, r.score DESC, r.risk_no LIMIT 1000")
                .param("status", s).param("soon", clock.today().plusDays(30)).query(RiskView.class).list();
    }

    InspectionView inspect(InspectionInput in) {
        InspectionInput d = in == null ? new InspectionInput(null, null, null, null, null) : in;
        String kind = Values.oneOf(d.kind(), CHECKLISTS.keySet(), "Choose the kind of inspection.");
        String area = OperationsAccess.requiredText(d.area(), 120, "Say which area was inspected.");
        LocalDate today = clock.today();
        LocalDate on = Values.day(d.inspectedOn() == null ? today : d.inspectedOn(), today.minusDays(30), today, "The inspection was done in the last 30 days.");
        if (d.items() == null || d.items().isEmpty() || d.items().size() > 50) {
            throw new BusinessRuleException("REQUIRED", "Mark each checklist item as fine or not.");
        }
        List<Map<String, Object>> items = new ArrayList<>();
        int failed = 0;
        int checked = 0;
        for (InspectionItem i : d.items()) {
            if (i == null) {
                throw new BusinessRuleException("REQUIRED", "Each checklist item needs its text.");
            }
            String text = OperationsAccess.requiredText(i.item(), 200, "Each checklist item needs its text.");
            if (Boolean.TRUE.equals(i.na())) {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("item", text);
                row.put("ok", null);
                row.put("na", true);
                row.put("note", OperationsAccess.text(i.note(), 300, "The note on \"" + text + "\""));
                items.add(row);
                continue;
            }
            checked++;
            if (i.ok() == null) {
                throw new BusinessRuleException("REQUIRED", "Mark \"" + text + "\" as fine or not.");
            }
            String note = OperationsAccess.text(i.note(), 300, "The note on \"" + text + "\"");
            if (!i.ok()) {
                failed++;
                if (note == null) {
                    throw new BusinessRuleException("REQUIRED", "Say what is wrong with \"" + text + "\".");
                }
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("item", text);
            row.put("ok", i.ok());
            row.put("note", note);
            items.add(row);
        }
        if (checked == 0) {
            throw new BusinessRuleException("REQUIRED", "Mark at least one item as fine or not; the rest can be N/A.");
        }
        String note = OperationsAccess.text(d.note(), 1000, "The note");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO hse.inspections (id, inspection_no, kind, area, inspected_on, items, checked, failed, note, created_by, created_name)
                VALUES (:id, :no, :kind, :area, :on, CAST(:items AS jsonb), :checked, :failed, :note, :by, :name)
                """).param("id", id).param("no", numbers.next("INS", today.getYear())).param("kind", kind).param("area", area).param("on", on)
                .param("items", json.write(items)).param("checked", checked).param("failed", failed).param("note", note)
                .param("by", me.id()).param("name", me.label()).update();
        InspectionView created = getInspection(id);
        audit.record("hse.inspection_recorded", "hse_inspection", id, null, Map.of("no", created.inspectionNo(), "kind", kind, "area", area,
                "checked", checked, "failed", failed));
        return created;
    }

    @Transactional(readOnly = true)
    InspectionView getInspection(UUID id) {
        return jdbc.sql(INSPECTIONS + " WHERE n.id = :id").param("id", id).query(InspectionView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Inspection", id));
    }

    @Transactional(readOnly = true)
    Map<String, Object> inspectionDetail(UUID id) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("inspection", getInspection(id));
        String items = jdbc.sql("SELECT items::text FROM hse.inspections WHERE id = :id").param("id", id).query(String.class).single();
        out.put("items", json.readList(items));
        return out;
    }

    @Transactional(readOnly = true)
    List<InspectionView> inspections(Integer days) {
        int window = days == null ? 90 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        return jdbc.sql(INSPECTIONS + " WHERE n.inspected_on >= :from ORDER BY n.inspected_on DESC, n.created_at DESC LIMIT 500")
                .param("from", clock.today().minusDays(window)).query(InspectionView.class).list();
    }

    private record Risk(String area, String activity, String hazard, String consequence, int likelihood, int severity, String controls,
                        String controlLevel, int residualLikelihood, int residualSeverity, String ownerName, LocalDate reviewOn, String aspect,
                        String occasion) {
    }

    private Risk risk(RiskInput in) {
        RiskInput d = in == null ? new RiskInput(null, null, null, null, null, null, null, null, null, null, null, null, null, null) : in;
        String area = OperationsAccess.requiredText(d.area(), 120, "Say where the hazard is.");
        String activity = OperationsAccess.requiredText(d.activity(), 200, "Say which task or activity it concerns.");
        String hazard = OperationsAccess.requiredText(d.hazard(), 300, "Describe the hazard.");
        String consequence = OperationsAccess.text(d.consequence(), 300, "What could happen");
        int l = Values.whole(d.likelihood(), 1, 5, "Rate the likelihood from 1 to 5.");
        int s = Values.whole(d.severity(), 1, 5, "Rate the severity from 1 to 5.");
        String controls = OperationsAccess.requiredText(d.controls(), 1000, "List the controls in place.");
        String level = Values.oneOf(d.controlLevel(), CONTROL_LEVELS, "Choose the strongest kind of control in place.");
        int rl = Values.whole(d.residualLikelihood(), 1, 5, "Rate the likelihood with the controls from 1 to 5.");
        int rs = Values.whole(d.residualSeverity(), 1, 5, "Rate the severity with the controls from 1 to 5.");
        if (rl * rs > l * s) {
            throw new BusinessRuleException("RESIDUAL_HIGHER", "With the controls in place the risk cannot be higher than without them.");
        }
        String owner = OperationsAccess.requiredText(d.ownerName(), 120, "Name who looks after this hazard.");
        LocalDate today = clock.today();
        LocalDate review = Values.day(d.reviewOn(), today, today.plusYears(3), "Choose a review date within the next three years.");
        if (area.length() < 2 || activity.length() < 2 || hazard.length() < 2 || controls.length() < 2 || owner.length() < 2) {
            throw new BusinessRuleException("REQUIRED", "Fill in the area, activity, hazard, controls and owner.");
        }
        String aspect = Values.oneOf(d.aspect() == null || d.aspect().isBlank() ? "SAFETY" : d.aspect(), ASPECTS,
                "Choose whether it is a safety hazard, a health hazard or an environmental aspect.");
        String occasion = Values.oneOf(d.occasion() == null || d.occasion().isBlank() ? "ROUTINE" : d.occasion(), OCCASIONS,
                "Choose when it arises: routine, non-routine, emergency, contractor work or a change.");
        return new Risk(area, activity, hazard, consequence, l, s, controls, level, rl, rs, owner, review, aspect, occasion);
    }

    private static Map<String, List<String>> checklists() {
        Map<String, List<String>> m = new LinkedHashMap<>();
        m.put("DAILY_SITE", List.of("Site induction, authorisation cards and attendance checked", "Toolbox talk held; HIRAC available at the work area",
                "Permits valid and displayed; conditions followed", "PPE worn correctly and in good condition",
                "Isolation, lock-out and earthing verified (electrical work)", "Excavations barricaded, supported and inspected",
                "Scaffolds, ladders and access tagged and inspected", "Fall protection in use at height",
                "Lifting gear and plant inspected; spotters in place", "Electrical tools, leads and lighting in good order",
                "Fire extinguishers, first aid and emergency routes accessible", "Housekeeping and waste storage satisfactory",
                "Chemicals, fuel and spill kits stored and labelled", "Welfare facilities clean and stocked", "Signs, barricades and access control in place"));
        m.put("HOUSEKEEPING", List.of("Walkways and stairs are clear", "No dust build-up on floors, beams and equipment", "Spills are cleaned up",
                "Waste is in the right bins", "Materials are stacked safely", "Emergency exits and routes are clear"));
        m.put("PPE", List.of("Hard hats worn", "Safety boots worn", "Safety glasses worn where required", "Dust masks or respirators worn in dusty areas",
                "Hearing protection worn in noisy areas", "Hi-vis vests worn in traffic areas", "Gloves worn for handling", "PPE is in good condition"));
        m.put("FIRE_EQUIPMENT", List.of("Extinguishers in place and unobstructed", "Extinguishers serviced (tag in date)",
                "Fire alarm call points working and clear", "Hose reels and hydrants accessible", "Emergency lighting working",
                "Assembly point signs visible"));
        m.put("ELECTRICAL", List.of("Panels closed and labelled", "No damaged cables or plugs", "Lockout points and padlocks available",
                "No overloaded sockets or extension leads", "Earthing intact", "Panel rooms dry and clear"));
        m.put("MOBILE_EQUIPMENT", List.of("Daily pre-use check done", "Brakes, horn and reverse alarm working", "Lights and mirrors working",
                "Seat belt fitted and worn", "Operator licensed for the equipment", "No oil, fuel or hydraulic leaks",
                "Speed limits and traffic routes followed"));
        m.put("DUST_CONTROL", List.of("Dust collectors running", "Pressure across the filter bags in the normal range",
                "No visible dust at the stacks or the fenceline", "Conveyor transfer points enclosed", "Spillage around silos and packers cleared",
                "Dust controls at truck loading working"));
        m.put("FIRST_AID", List.of("First aid box stocked", "Contents in date", "Trained first aider on shift", "Eye wash station working",
                "Emergency numbers displayed"));
        m.put("WORK_AT_HEIGHT", List.of("Guardrails and toe boards in place", "Ladders inspected and tagged", "Harnesses and lanyards inspected",
                "Scaffold tagged as safe", "Anchor points certified", "Area below barricaded"));
        m.put("GENERAL", List.of("Machine guards in place", "Rotating equipment guarded", "Signs and floor markings visible", "Lighting adequate",
                "Emergency stop buttons working", "Housekeeping acceptable"));
        m.put("LABORATORY", List.of("Chemicals labelled and stored by compatibility", "Safety data sheets available for every chemical",
                "Fume cupboard working", "Eye wash and safety shower working", "Lab coats, gloves and safety glasses worn",
                "Spill kit stocked and to hand", "Chemical and sample waste in the right containers", "Furnaces, ovens and crushers guarded",
                "Gas cylinders chained and capped"));
        m.put("CONTRACTOR_WORK", List.of("Permit to work issued and displayed where needed", "Contractor induction done for every worker",
                "Toolbox talk held before starting", "Contractor PPE suitable and worn", "Tools and equipment inspected and tagged",
                "Work area barricaded and signed", "Contractor supervisor on site", "Housekeeping kept up during the work"));
        return java.util.Collections.unmodifiableMap(m);
    }
}
