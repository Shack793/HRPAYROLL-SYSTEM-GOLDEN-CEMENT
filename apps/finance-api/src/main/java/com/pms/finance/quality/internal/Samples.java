// Lab samples from receipt to dispatch: registering them, recording results against the specifications, strength tests due and raw material decisions.
package com.pms.finance.quality.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.NumberSeries;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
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
class Samples {

    private static final BigDecimal MOST_VALUE = new BigDecimal("9999999.999");

    private static final String SELECT = """
            SELECT s.id, s.sample_no, s.stage, s.subject, s.point, s.dispatch_kind, s.ticket_id, s.ticket_no, s.vehicle_reg, s.supplier_name, s.seal_no,
                   s.sampled_at, s.note, s.status, s.complete_note, s.decision, s.decision_note, s.decided_name, s.decided_at, s.retain_until,
                   s.cancel_reason, s.created_name, s.created_at,
                   (SELECT count(*) FROM quality.results r WHERE r.sample_id = s.id)::int AS results,
                   (SELECT count(*) FROM quality.results r WHERE r.sample_id = s.id AND r.in_spec = false)::int AS out_of_spec
            FROM quality.samples s
            """;

    private static final String RESULTS = """
            SELECT id, sample_id, parameter, value, min_value, max_value, in_spec, tested_at, tested_name, corrections, correction_note
            FROM quality.results
            """;

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Specs specs;

    Samples(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock, Specs specs) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.specs = specs;
    }

    record SampleInput(String stage, String subject, String point, String dispatchKind, UUID ticketId, String sealNo, OffsetDateTime sampledAt,
                       String note) {
    }

    record SampleView(UUID id, String sampleNo, String stage, String subject, String point, String dispatchKind, UUID ticketId, String ticketNo,
                      String vehicleReg, String supplierName, String sealNo, OffsetDateTime sampledAt, String note, String status, String completeNote,
                      String decision, String decisionNote, String decidedName, OffsetDateTime decidedAt, LocalDate retainUntil, String cancelReason,
                      String createdName, OffsetDateTime createdAt, int results, int outOfSpec) {
    }

    record ResultView(UUID id, UUID sampleId, String parameter, BigDecimal value, BigDecimal minValue, BigDecimal maxValue, Boolean inSpec,
                      OffsetDateTime testedAt, String testedName, int corrections, String correctionNote) {
    }

    record ResultInput(String parameter, BigDecimal value) {
    }

    record ResultsInput(List<ResultInput> results, OffsetDateTime testedAt, String correctionNote) {
    }

    record SampleDecisionInput(String decision, String note) {
    }

    record PlannedTest(String parameter, String label, String unit, String kind, BigDecimal minValue, BigDecimal maxValue, String basis, LocalDate dueOn,
                       boolean done) {
    }

    SampleView register(SampleInput in) {
        SampleInput d = in == null ? new SampleInput(null, null, null, null, null, null, null, null) : in;
        String stage = Values.oneOf(d.stage(), Specs.STAGES, "Choose where the sample was taken.");
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(d.sampledAt() == null ? now : d.sampledAt(), now.minusDays(7), now.plusMinutes(10),
                "The sample was taken in the last seven days.");
        String subject;
        String ticketNo = null;
        String vehicle = null;
        String supplier = null;
        UUID ticket = null;
        if (stage.equals("RAW_MATERIAL")) {
            if (d.ticketId() == null) {
                throw new BusinessRuleException("REQUIRED", "Choose the delivery (weighbridge ticket) the sample comes from.");
            }
            Map<String, Object> t = jdbc.sql("""
                    SELECT t.id, t.ticket_no, t.vehicle_reg, t.supplier_name, coalesce(i.name, t.material) AS material
                    FROM weighbridge.tickets t LEFT JOIN inventory.items i ON i.id = t.item_id
                    WHERE t.id = :id AND t.operation = 'RECEIPT' AND t.voided_at IS NULL
                    """).param("id", d.ticketId()).query().listOfRows().stream().findFirst()
                    .orElseThrow(() -> new BusinessRuleException("NOT_FOUND", "That delivery was not found."));
            if (t.get("material") == null) {
                throw new BusinessRuleException("NO_MATERIAL", "The delivery has no material on its ticket.");
            }
            if (jdbc.sql("SELECT count(*) FROM quality.samples WHERE ticket_id = :id AND stage = 'RAW_MATERIAL' AND status <> 'CANCELLED'")
                    .param("id", d.ticketId()).query(Long.class).single() > 0) {
                throw new BusinessRuleException("ALREADY_SAMPLED", "That delivery already has a sample.");
            }
            ticket = d.ticketId();
            ticketNo = (String) t.get("ticket_no");
            vehicle = (String) t.get("vehicle_reg");
            supplier = (String) t.get("supplier_name");
            subject = (String) t.get("material");
        } else {
            subject = Values.oneOf(d.subject(), specs.subjects("PRODUCT").stream().map(String::toUpperCase).toList(), "Choose the cement grade.");
            String grade = subject;
            subject = specs.subjects("PRODUCT").stream().filter(s -> s.equalsIgnoreCase(grade)).findFirst().orElse(subject);
        }
        String point = OperationsAccess.text(d.point(), 120, "Where it was taken");
        if ((stage.equals("MILL") || stage.equals("SILO")) && point == null) {
            throw new BusinessRuleException("REQUIRED", stage.equals("MILL") ? "Say which mill the sample comes from." : "Say which silo the sample comes from.");
        }
        String dispatchKind = stage.equals("DISPATCH") ? Values.oneOf(d.dispatchKind(), List.of("BAG", "BULK"), "Say whether it came from bags or a bulk truck.") : null;
        String seal = OperationsAccess.text(d.sealNo(), 40, "The seal number");
        if (stage.equals("DISPATCH") && seal == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the seal number on the reference sample.");
        }
        String note = OperationsAccess.text(d.note(), 500, "The note");
        LocalDate retain = stage.equals("DISPATCH") ? at.atZoneSameInstant(clock.zone()).toLocalDate().plusDays(specs.settings().retainDays()) : null;
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO quality.samples (id, sample_no, stage, subject, point, dispatch_kind, ticket_id, ticket_no, vehicle_reg, supplier_name, seal_no,
                    sampled_at, note, retain_until, created_by, created_name)
                VALUES (:id, :no, :stage, :subject, :point, :dispatch, :ticket, :ticketNo, :vehicle, :supplier, :seal, :at, :note, :retain, :by, :name)
                """).param("id", id).param("no", numbers.next("LAB", clock.today().getYear())).param("stage", stage).param("subject", subject)
                .param("point", point).param("dispatch", dispatchKind).param("ticket", ticket).param("ticketNo", ticketNo).param("vehicle", vehicle)
                .param("supplier", supplier).param("seal", seal).param("at", at).param("note", note).param("retain", retain).param("by", me.id())
                .param("name", me.label()).update();
        SampleView created = get(id);
        audit.record("quality.sample_registered", "quality_sample", id, null, Map.of("no", created.sampleNo(), "stage", stage, "subject", subject));
        return created;
    }

    Map<String, Object> record(UUID id, ResultsInput in) {
        SampleView sample = get(id);
        if (!sample.status().equals("TESTING")) {
            throw new BusinessRuleException("NOT_TESTING", sample.sampleNo() + " is " + sample.status().toLowerCase() + ".");
        }
        if (in == null || in.results() == null || in.results().isEmpty() || in.results().size() > 20) {
            throw new BusinessRuleException("REQUIRED", "Enter at least one result.");
        }
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(in.testedAt() == null ? now : in.testedAt(), sample.sampledAt(), now.plusMinutes(10),
                "A test is done after the sample is taken and not in the future.");
        String correction = OperationsAccess.text(in.correctionNote(), 500, "The reason for the correction");
        CurrentUser me = access.user();
        List<ResultView> saved = new ArrayList<>();
        List<String> seen = new ArrayList<>();
        List<String> toldMill = new ArrayList<>();
        for (ResultInput r : in.results()) {
            if (r == null) {
                throw new BusinessRuleException("REQUIRED", "Each result needs its test and value.");
            }
            String parameter = Values.oneOf(r.parameter(), Specs.PARAMETERS.keySet(), "Choose the test for each result.");
            if (seen.contains(parameter)) {
                throw new BusinessRuleException("DUPLICATE", Specs.PARAMETERS.get(parameter).label() + " is entered twice.");
            }
            seen.add(parameter);
            BigDecimal value = Values.decimal(r.value(), BigDecimal.ZERO, MOST_VALUE, 3,
                    "Enter " + Specs.PARAMETERS.get(parameter).label() + " as a number with up to three decimals.");
            Integer age = Specs.PARAMETERS.get(parameter).ageDays();
            if (age != null && at.atZoneSameInstant(clock.zone()).toLocalDate().isBefore(sample.sampledAt().atZoneSameInstant(clock.zone()).toLocalDate().plusDays(age))) {
                throw new BusinessRuleException("TOO_EARLY", Specs.PARAMETERS.get(parameter).label() + " is tested " + age + " days after sampling.");
            }
            var spec = specs.find(sample.subject(), parameter);
            BigDecimal min = spec.map(Specs.SpecView::minValue).orElse(null);
            BigDecimal max = spec.map(Specs.SpecView::maxValue).orElse(null);
            Boolean inSpec = spec.isPresent() ? Specs.inSpec(value, min, max) : null;
            ResultView before = jdbc.sql(RESULTS + " WHERE sample_id = :s AND parameter = :p").param("s", id).param("p", parameter)
                    .query(ResultView.class).optional().orElse(null);
            UUID resultId;
            if (before == null) {
                resultId = Ids.newId();
                jdbc.sql("""
                        INSERT INTO quality.results (id, sample_id, parameter, value, min_value, max_value, in_spec, tested_at, tested_by, tested_name)
                        VALUES (:id, :sample, :parameter, :value, :min, :max, :inSpec, :at, :by, :name)
                        """).param("id", resultId).param("sample", id).param("parameter", parameter).param("value", value).param("min", min)
                        .param("max", max).param("inSpec", inSpec).param("at", at).param("by", me.id()).param("name", me.label()).update();
            } else {
                if (correction == null) {
                    throw new BusinessRuleException("CORRECTION_REASON", Specs.PARAMETERS.get(parameter).label()
                            + " is already recorded. Give the reason for the correction.");
                }
                resultId = before.id();
                jdbc.sql("""
                        UPDATE quality.results SET value = :value, min_value = :min, max_value = :max, in_spec = :inSpec, tested_at = :at, tested_by = :by,
                            tested_name = :name, corrections = corrections + 1, correction_note = :note
                        WHERE id = :id
                        """).param("value", value).param("min", min).param("max", max).param("inSpec", inSpec).param("at", at).param("by", me.id())
                        .param("name", me.label()).param("note", correction).param("id", resultId).update();
                jdbc.sql("UPDATE quality.feedback SET status = 'WITHDRAWN' WHERE result_id = :id AND status = 'OPEN'").param("id", resultId).update();
            }
            ResultView after = jdbc.sql(RESULTS + " WHERE id = :id").param("id", resultId).query(ResultView.class).single();
            saved.add(after);
            audit.record(before == null ? "quality.result_recorded" : "quality.result_corrected", "quality_sample", id, before,
                    Map.of("parameter", parameter, "value", value, "inSpec", inSpec == null ? "no specification" : inSpec));
            if (sample.stage().equals("MILL") && Boolean.FALSE.equals(inSpec)) {
                feedback(sample, after);
                toldMill.add(Specs.PARAMETERS.get(parameter).label());
            }
        }
        if (planned(sample).stream().allMatch(PlannedTest::done) && !planned(sample).isEmpty()) {
            jdbc.sql("UPDATE quality.samples SET status = 'COMPLETE', version = version + 1, updated_at = :now WHERE id = :id AND status = 'TESTING'")
                    .param("now", clock.now()).param("id", id).update();
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sample", get(id));
        out.put("saved", saved);
        out.put("toldMill", toldMill);
        return out;
    }

    SampleView complete(UUID id, String note) {
        SampleView before = get(id);
        if (!before.status().equals("TESTING")) {
            throw new BusinessRuleException("NOT_TESTING", before.sampleNo() + " is " + before.status().toLowerCase() + ".");
        }
        if (before.results() == 0) {
            throw new BusinessRuleException("NO_RESULTS", "Record at least one result before completing the sample.");
        }
        boolean missing = planned(before).stream().anyMatch(t -> !t.done());
        String n = OperationsAccess.text(note, 500, "The note");
        if (missing && n == null) {
            throw new BusinessRuleException("NOTE_REQUIRED", "Some planned tests have no result. Say why the sample is complete without them.");
        }
        jdbc.sql("UPDATE quality.samples SET status = 'COMPLETE', complete_note = :note, version = version + 1, updated_at = :now WHERE id = :id AND status = 'TESTING'")
                .param("note", n).param("now", clock.now()).param("id", id).update();
        audit.record("quality.sample_completed", "quality_sample", id, Map.of("status", before.status()), Map.of("status", "COMPLETE", "note", n == null ? "" : n));
        return get(id);
    }

    SampleView cancel(UUID id, String reason) {
        SampleView before = get(id);
        if (before.status().equals("CANCELLED")) {
            throw new BusinessRuleException("CANCELLED", before.sampleNo() + " is already cancelled.");
        }
        if (before.decision() != null) {
            throw new BusinessRuleException("DECIDED", before.sampleNo() + " already has a decision.");
        }
        String r = OperationsAccess.requiredText(reason, 500, "Say why the sample is cancelled.");
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE quality.samples SET status = 'CANCELLED', cancel_reason = :reason, cancelled_by = :by, cancelled_name = :name, cancelled_at = :now,
                    version = version + 1, updated_at = :now WHERE id = :id
                """).param("reason", r).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        jdbc.sql("UPDATE quality.feedback SET status = 'WITHDRAWN' WHERE sample_id = :id AND status = 'OPEN'").param("id", id).update();
        audit.record("quality.sample_cancelled", "quality_sample", id, Map.of("status", before.status()), Map.of("status", "CANCELLED", "reason", r));
        return get(id);
    }

    SampleView decide(UUID id, SampleDecisionInput in) {
        SampleView before = get(id);
        CurrentUser me = access.decider(Permission.QUALITY_APPROVE, null, "quality manager");
        if (!before.stage().equals("RAW_MATERIAL")) {
            throw new BusinessRuleException("NOT_RAW", "Only deliveries of raw material are accepted or rejected.");
        }
        if (before.decision() != null) {
            throw new BusinessRuleException("DECIDED", before.sampleNo() + " is already " + before.decision().toLowerCase() + ".");
        }
        if (before.status().equals("CANCELLED") || before.results() == 0) {
            throw new BusinessRuleException("NO_RESULTS", "Record the results before deciding on the delivery.");
        }
        String decision = Values.oneOf(in == null ? null : in.decision(), List.of("ACCEPTED", "REJECTED"), "Accept or reject the delivery.");
        String note = OperationsAccess.text(in == null ? null : in.note(), 500, "The note");
        if (decision.equals("REJECTED") && note == null) {
            throw new BusinessRuleException("REQUIRED", "Say why the delivery is rejected.");
        }
        if (decision.equals("ACCEPTED") && before.outOfSpec() > 0 && note == null) {
            throw new BusinessRuleException("REQUIRED", "Some results are out of specification. Say why the delivery is accepted.");
        }
        jdbc.sql("""
                UPDATE quality.samples SET decision = :decision, decision_note = :note, decided_by = :by, decided_name = :name, decided_at = :now,
                    version = version + 1, updated_at = :now WHERE id = :id AND decision IS NULL
                """).param("decision", decision).param("note", note).param("by", me.id()).param("name", me.label()).param("now", clock.now())
                .param("id", id).update();
        audit.record("quality.delivery_" + decision.toLowerCase(), "quality_sample", id, null, Map.of("decision", decision, "ticket",
                before.ticketNo() == null ? "" : before.ticketNo(), "note", note == null ? "" : note));
        return get(id);
    }

    @Transactional(readOnly = true)
    SampleView get(UUID id) {
        return jdbc.sql(SELECT + " WHERE s.id = :id").param("id", id).query(SampleView.class).optional()
                .orElseThrow(() -> NotFoundException.of("Sample", id));
    }

    @Transactional(readOnly = true)
    Map<String, Object> detail(UUID id) {
        SampleView s = get(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("sample", s);
        out.put("planned", planned(s));
        out.put("results", jdbc.sql(RESULTS + " WHERE sample_id = :id ORDER BY tested_at").param("id", id).query(ResultView.class).list());
        return out;
    }

    @Transactional(readOnly = true)
    List<SampleView> list(String stage, String status, Integer days) {
        int window = days == null ? 30 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        String st = stage == null || stage.isBlank() ? null : Values.oneOf(stage, Specs.STAGES, "Choose a sampling stage.");
        String s = status == null || status.isBlank() ? null : Values.oneOf(status, List.of("TESTING", "COMPLETE", "CANCELLED"), "Choose testing, complete or cancelled.");
        return jdbc.sql(SELECT + " WHERE s.sampled_at >= :from AND (CAST(:stage AS text) IS NULL OR s.stage = :stage)"
                        + " AND (CAST(:status AS text) IS NULL OR s.status = :status) ORDER BY s.sampled_at DESC LIMIT 500")
                .param("from", clock.now().minusDays(window)).param("stage", st).param("status", s).query(SampleView.class).list();
    }

    @Transactional(readOnly = true)
    List<Map<String, Object>> due() {
        LocalDate today = clock.today();
        List<Map<String, Object>> rows = jdbc.sql("""
                SELECT s.id AS sample_id, s.sample_no, s.stage, s.subject, s.point, sp.parameter,
                       CAST(s.sampled_at AT TIME ZONE :zone AS date)
                         + CASE sp.parameter WHEN 'STRENGTH_1D' THEN 1 WHEN 'STRENGTH_2D' THEN 2 WHEN 'STRENGTH_7D' THEN 7 WHEN 'STRENGTH_28D' THEN 28 ELSE 0 END AS due_on
                FROM quality.samples s
                JOIN quality.specs sp ON sp.active AND lower(sp.subject) = lower(s.subject) AND s.stage = ANY (sp.stages)
                WHERE s.status = 'TESTING' AND s.sampled_at >= :from
                  AND NOT EXISTS (SELECT 1 FROM quality.results r WHERE r.sample_id = s.id AND r.parameter = sp.parameter)
                ORDER BY due_on, s.sample_no
                """).param("zone", clock.zone().getId()).param("from", clock.now().minusDays(60)).query().listOfRows();
        List<Map<String, Object>> out = new ArrayList<>();
        for (Map<String, Object> r : rows) {
            LocalDate dueOn = r.get("due_on") instanceof java.sql.Date d ? d.toLocalDate() : (LocalDate) r.get("due_on");
            if (dueOn.isAfter(today.plusDays(1))) {
                continue;
            }
            Map<String, Object> row = new LinkedHashMap<>();
            row.put("sampleId", r.get("sample_id"));
            row.put("sampleNo", r.get("sample_no"));
            row.put("stage", r.get("stage"));
            row.put("subject", r.get("subject"));
            row.put("point", r.get("point"));
            row.put("parameter", r.get("parameter"));
            row.put("label", Specs.PARAMETERS.get((String) r.get("parameter")).label());
            row.put("dueOn", dueOn);
            row.put("overdue", dueOn.isBefore(today));
            out.add(row);
        }
        return out;
    }

    @Transactional(readOnly = true)
    List<Map<String, Object>> receipts() {
        return jdbc.sql("""
                SELECT t.id, t.ticket_no, t.weighed_at, t.vehicle_reg, t.supplier_name, coalesce(i.name, t.material) AS material,
                       coalesce(t.received_kg, t.net_kg) AS net_kg
                FROM weighbridge.tickets t JOIN inventory.items i ON i.id = t.item_id
                WHERE t.operation = 'RECEIPT' AND t.voided_at IS NULL AND i.kind = 'RAW_MATERIAL' AND t.weighed_at >= :from
                  AND NOT EXISTS (SELECT 1 FROM quality.samples s WHERE s.ticket_id = t.id AND s.status <> 'CANCELLED')
                ORDER BY t.weighed_at DESC LIMIT 200
                """).param("from", clock.now().minusDays(3)).query().listOfRows();
    }

    List<PlannedTest> planned(SampleView s) {
        if (s.stage().equals("RAW_MATERIAL") && specs.planned(s.subject(), "RAW_MATERIAL").isEmpty()) {
            return List.of();
        }
        List<String> done = jdbc.sql("SELECT parameter FROM quality.results WHERE sample_id = :id").param("id", s.id()).query(String.class).list();
        LocalDate sampled = s.sampledAt().atZoneSameInstant(clock.zone()).toLocalDate();
        return specs.planned(s.subject(), s.stage()).stream().map(spec -> {
            Integer age = Specs.PARAMETERS.get(spec.parameter()).ageDays();
            return new PlannedTest(spec.parameter(), spec.label(), spec.unit(), spec.kind(), spec.minValue(), spec.maxValue(), spec.basis(),
                    age == null ? sampled : sampled.plusDays(age), done.contains(spec.parameter()));
        }).toList();
    }

    private void feedback(SampleView sample, ResultView r) {
        Specs.Parameter p = Specs.PARAMETERS.get(r.parameter());
        String limit = r.minValue() != null && r.value().compareTo(r.minValue()) < 0 ? "below " + plain(r.minValue()) : "above " + plain(r.maxValue());
        String message = p.label() + " " + plain(r.value()) + " " + p.unit() + " is " + limit + " " + p.unit() + " on " + sample.point() + " ("
                + sample.subject() + ", " + sample.sampleNo() + ").";
        jdbc.sql("""
                INSERT INTO quality.feedback (id, sample_id, result_id, point, parameter, value, min_value, max_value, message, created_at)
                VALUES (:id, :sample, :result, :point, :parameter, :value, :min, :max, :message, :now)
                ON CONFLICT (result_id) WHERE status = 'OPEN' DO UPDATE SET value = EXCLUDED.value, message = EXCLUDED.message, created_at = EXCLUDED.created_at
                """).param("id", Ids.newId()).param("sample", sample.id()).param("result", r.id()).param("point", sample.point())
                .param("parameter", r.parameter()).param("value", r.value()).param("min", r.minValue()).param("max", r.maxValue())
                .param("message", message).param("now", clock.now()).update();
    }

    static String plain(BigDecimal v) {
        return v == null ? "" : v.stripTrailingZeros().toPlainString();
    }
}
