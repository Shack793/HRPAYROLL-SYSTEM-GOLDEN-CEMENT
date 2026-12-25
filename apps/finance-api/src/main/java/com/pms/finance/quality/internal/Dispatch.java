// The dispatch end of the lab: bag weight checks at the packers, silo release or hold, and lab feedback acknowledged by the mill.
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
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Dispatch {

    private static final BigDecimal LIGHTEST_BAG = new BigDecimal("1.00");
    private static final BigDecimal HEAVIEST_BAG = new BigDecimal("150.00");

    private final JdbcClient jdbc;
    private final NumberSeries numbers;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;
    private final Specs specs;
    private final Samples samples;

    Dispatch(JdbcClient jdbc, NumberSeries numbers, AuditService audit, OperationsAccess access, FinanceClock clock, Specs specs, Samples samples) {
        this.jdbc = jdbc;
        this.numbers = numbers;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
        this.specs = specs;
        this.samples = samples;
    }

    record BagInput(String packer, String spout, String subject, OffsetDateTime checkedAt, List<BigDecimal> weights, String dropTest, String note) {
    }

    record BagView(UUID id, String checkNo, String packer, String spout, String subject, OffsetDateTime checkedAt, int bags, BigDecimal meanKg,
                   BigDecimal minKg, BigDecimal maxKg, BigDecimal sdKg, BigDecimal nominalKg, BigDecimal toleranceKg, int underTolerance, String dropTest,
                   boolean passed, String note, String checkedName, OffsetDateTime createdAt) {
    }

    record SiloInput(String silo, String subject, String decision, UUID sampleId, String note) {
    }

    record SiloView(UUID id, String silo, String subject, String decision, UUID sampleId, String sampleNo, String note, String decidedName,
                    OffsetDateTime decidedAt) {
    }

    record FeedbackView(UUID id, UUID sampleId, String sampleNo, String point, String parameter, BigDecimal value, BigDecimal minValue,
                        BigDecimal maxValue, String message, String status, OffsetDateTime createdAt, String acknowledgedName, OffsetDateTime acknowledgedAt,
                        String actionNote) {
    }

    BagView checkBags(BagInput in) {
        BagInput d = in == null ? new BagInput(null, null, null, null, null, null, null) : in;
        String packer = OperationsAccess.requiredText(d.packer(), 60, "Say which packer the bags came from.");
        String spout = OperationsAccess.text(d.spout(), 20, "The spout");
        String subject = specs.subjects("PRODUCT").stream().filter(s -> s.equalsIgnoreCase(d.subject() == null ? "" : d.subject().strip())).findFirst()
                .orElseThrow(() -> new BusinessRuleException("BAD_CHOICE", "Choose the cement grade being packed."));
        OffsetDateTime now = clock.now();
        OffsetDateTime at = Values.moment(d.checkedAt() == null ? now : d.checkedAt(), now.minusDays(2), now.plusMinutes(10),
                "The check was done in the last two days.");
        if (d.weights() == null || d.weights().isEmpty() || d.weights().size() > 50) {
            throw new BusinessRuleException("REQUIRED", "Enter the weight of each bag checked (1 to 50 bags).");
        }
        for (BigDecimal w : d.weights()) {
            Values.decimal(w, LIGHTEST_BAG, HEAVIEST_BAG, 2, "Enter each bag weight in kg, with up to two decimals.");
        }
        Specs.SettingsView settings = specs.settings();
        BigDecimal nominal = settings.bagNominalKg();
        BigDecimal tolerance = settings.bagToleranceKg();
        int n = d.weights().size();
        BigDecimal sum = d.weights().stream().reduce(BigDecimal.ZERO, BigDecimal::add);
        BigDecimal mean = sum.divide(BigDecimal.valueOf(n), 3, RoundingMode.HALF_UP);
        BigDecimal min = d.weights().stream().min(BigDecimal::compareTo).orElseThrow();
        BigDecimal max = d.weights().stream().max(BigDecimal::compareTo).orElseThrow();
        BigDecimal sd = null;
        if (n > 1) {
            BigDecimal squares = d.weights().stream().map(w -> w.subtract(mean).pow(2)).reduce(BigDecimal.ZERO, BigDecimal::add);
            sd = squares.divide(BigDecimal.valueOf(n - 1), 6, RoundingMode.HALF_UP).sqrt(MathContext.DECIMAL64).setScale(3, RoundingMode.HALF_UP);
        }
        BigDecimal floor = nominal.subtract(tolerance);
        int under = (int) d.weights().stream().filter(w -> w.compareTo(floor) < 0).count();
        String drop = Values.oneOf(d.dropTest(), List.of("PASS", "FAIL"), "Say whether the bags passed the drop test.");
        boolean passed = mean.compareTo(nominal) >= 0 && under == 0 && drop.equals("PASS");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        CurrentUser me = access.user();
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO quality.bag_checks (id, check_no, packer, spout, subject, checked_at, weights, bags, mean_kg, min_kg, max_kg, sd_kg, nominal_kg,
                    tolerance_kg, under_tolerance, drop_test, passed, note, checked_by, checked_name)
                VALUES (:id, :no, :packer, :spout, :subject, :at, CAST(string_to_array(:weights, ',') AS numeric(6,2)[]), :bags, :mean, :min, :max, :sd,
                    :nominal, :tolerance, :under, :drop, :passed, :note, :by, :name)
                """).param("id", id).param("no", numbers.next("BAG", clock.today().getYear())).param("packer", packer).param("spout", spout)
                .param("subject", subject).param("at", at)
                .param("weights", String.join(",", d.weights().stream().map(BigDecimal::toPlainString).toList())).param("bags", n).param("mean", mean)
                .param("min", min).param("max", max).param("sd", sd).param("nominal", nominal).param("tolerance", tolerance).param("under", under)
                .param("drop", drop).param("passed", passed).param("note", note).param("by", me.id()).param("name", me.label()).update();
        BagView created = bag(id);
        audit.record("quality.bags_checked", "quality_bag_check", id, null, Map.of("no", created.checkNo(), "packer", packer, "bags", n, "mean", mean,
                "dropTest", drop, "passed", passed));
        return created;
    }

    @Transactional(readOnly = true)
    List<BagView> bags(Integer days) {
        int window = days == null ? 7 : Values.whole(days, 1, 3650, "Choose up to ten years.");
        return jdbc.sql(BAGS + " WHERE checked_at >= :from ORDER BY checked_at DESC LIMIT 500").param("from", clock.now().minusDays(window))
                .query(BagView.class).list();
    }

    private static final String BAGS = """
            SELECT id, check_no, packer, spout, subject, checked_at, bags, mean_kg, min_kg, max_kg, sd_kg, nominal_kg, tolerance_kg, under_tolerance,
                   drop_test, passed, note, checked_name, created_at
            FROM quality.bag_checks
            """;

    @Transactional(readOnly = true)
    BagView bag(UUID id) {
        return jdbc.sql(BAGS + " WHERE id = :id").param("id", id).query(BagView.class).optional().orElseThrow(() -> NotFoundException.of("Bag check", id));
    }

    @Transactional(readOnly = true)
    List<BigDecimal> weights(UUID id) {
        return jdbc.sql("SELECT unnest(weights) FROM quality.bag_checks WHERE id = :id").param("id", id).query(BigDecimal.class).list();
    }

    SiloView decideSilo(SiloInput in) {
        CurrentUser me = access.decider(Permission.QUALITY_APPROVE, null, "quality manager");
        SiloInput d = in == null ? new SiloInput(null, null, null, null, null) : in;
        String silo = OperationsAccess.requiredText(d.silo(), 60, "Name the silo.");
        String subject = specs.subjects("PRODUCT").stream().filter(s -> s.equalsIgnoreCase(d.subject() == null ? "" : d.subject().strip())).findFirst()
                .orElseThrow(() -> new BusinessRuleException("BAD_CHOICE", "Choose the cement grade in the silo."));
        String decision = Values.oneOf(d.decision(), List.of("RELEASED", "HELD"), "Release the silo or hold it.");
        String note = OperationsAccess.text(d.note(), 500, "The note");
        UUID sampleId = null;
        if (decision.equals("RELEASED")) {
            if (d.sampleId() == null) {
                throw new BusinessRuleException("REQUIRED", "Choose the sample the release is based on.");
            }
            Samples.SampleView s = samples.get(d.sampleId());
            if (!s.subject().equalsIgnoreCase(subject) || s.stage().equals("RAW_MATERIAL") || s.status().equals("CANCELLED")) {
                throw new BusinessRuleException("WRONG_SAMPLE", s.sampleNo() + " is not a sample of " + subject + ".");
            }
            if (s.results() == 0) {
                throw new BusinessRuleException("NO_RESULTS", s.sampleNo() + " has no results yet.");
            }
            if (s.outOfSpec() > 0) {
                throw new BusinessRuleException("OUT_OF_SPEC", s.sampleNo() + " has results out of specification. Hold the silo or test again.");
            }
            sampleId = s.id();
        } else if (note == null) {
            throw new BusinessRuleException("REQUIRED", "Say why the silo is held.");
        }
        UUID id = Ids.newId();
        jdbc.sql("""
                INSERT INTO quality.releases (id, silo, subject, decision, sample_id, note, decided_by, decided_name, decided_at)
                VALUES (:id, :silo, :subject, :decision, :sample, :note, :by, :name, :now)
                """).param("id", id).param("silo", silo).param("subject", subject).param("decision", decision).param("sample", sampleId).param("note", note)
                .param("by", me.id()).param("name", me.label()).param("now", clock.now()).update();
        audit.record("quality.silo_" + decision.toLowerCase(), "quality_silo", silo, null, Map.of("silo", silo, "grade", subject, "decision", decision,
                "note", note == null ? "" : note));
        return jdbc.sql(SILOS + " WHERE r.id = :id").param("id", id).query(SiloView.class).single();
    }

    private static final String SILOS = """
            SELECT r.id, r.silo, r.subject, r.decision, r.sample_id, s.sample_no, r.note, r.decided_name, r.decided_at
            FROM quality.releases r LEFT JOIN quality.samples s ON s.id = r.sample_id
            """;

    @Transactional(readOnly = true)
    List<SiloView> silos() {
        return jdbc.sql("""
                SELECT DISTINCT ON (lower(r.silo)) r.id, r.silo, r.subject, r.decision, r.sample_id, s.sample_no, r.note, r.decided_name, r.decided_at
                FROM quality.releases r LEFT JOIN quality.samples s ON s.id = r.sample_id
                ORDER BY lower(r.silo), r.decided_at DESC
                """).query(SiloView.class).list();
    }

    @Transactional(readOnly = true)
    List<SiloView> siloHistory(String silo) {
        return jdbc.sql(SILOS + " WHERE lower(r.silo) = lower(:silo) ORDER BY r.decided_at DESC LIMIT 100").param("silo", silo).query(SiloView.class).list();
    }

    @Transactional(readOnly = true)
    List<FeedbackView> feedback(String status) {
        String s = status == null || status.isBlank() ? "OPEN" : Values.oneOf(status, List.of("OPEN", "ACKNOWLEDGED", "ALL"), "Choose open, acknowledged or all.");
        return jdbc.sql("""
                SELECT f.id, f.sample_id, s.sample_no, f.point, f.parameter, f.value, f.min_value, f.max_value, f.message, f.status, f.created_at,
                       f.acknowledged_name, f.acknowledged_at, f.action_note
                FROM quality.feedback f JOIN quality.samples s ON s.id = f.sample_id
                WHERE (:status = 'ALL' AND f.status <> 'WITHDRAWN' AND f.created_at >= :from) OR f.status = :status
                ORDER BY f.created_at DESC LIMIT 200
                """).param("status", s).param("from", clock.now().minusDays(30)).query(FeedbackView.class).list();
    }

    FeedbackView acknowledge(UUID id, String note) {
        CurrentUser me = access.user();
        if (!me.has(Permission.QUALITY_RECORD) && !me.has(Permission.FINISHED_GOODS_MANAGE)) {
            throw new BusinessRuleException("FORBIDDEN", "The mill control room or the lab acknowledges lab feedback.");
        }
        String n = OperationsAccess.requiredText(note, 500, "Say what was adjusted on the mill.");
        int changed = jdbc.sql("""
                UPDATE quality.feedback SET status = 'ACKNOWLEDGED', acknowledged_by = :by, acknowledged_name = :name, acknowledged_at = :now, action_note = :note
                WHERE id = :id AND status = 'OPEN'
                """).param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("note", n).param("id", id).update();
        if (changed == 0) {
            throw new BusinessRuleException("NOT_OPEN", "That feedback is no longer open.");
        }
        audit.record("quality.feedback_acknowledged", "quality_feedback", id, Map.of("status", "OPEN"), Map.of("status", "ACKNOWLEDGED", "note", n));
        return feedback("ALL").stream().filter(f -> f.id().equals(id)).findFirst().orElseThrow();
    }
}
