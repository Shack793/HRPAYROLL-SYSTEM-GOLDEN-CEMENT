// Quality specifications per cement grade and raw material, the tests each sampling stage needs, and the lab settings.
package com.pms.finance.quality.internal;

import com.pms.finance.operations.OperationsAccess;
import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.Ids;
import com.pms.finance.platform.audit.AuditService;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.error.NotFoundException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.Permission;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
class Specs {

    record Parameter(String code, String label, String unit, String kind, Integer ageDays) {
    }

    static final Map<String, Parameter> PARAMETERS = parameters();

    static List<String> codes(String kind) {
        return PARAMETERS.values().stream().filter(p -> p.kind().equals(kind)).map(Parameter::code).toList();
    }
    static final List<String> STAGES = List.of("RAW_MATERIAL", "MILL", "SILO", "DISPATCH");
    private static final BigDecimal MOST = new BigDecimal("9999999.999");

    private static final String SELECT = """
            SELECT id, subject, subject_kind, parameter, array_to_string(stages, ',') AS stages, min_value, max_value, basis, active, updated_name, updated_at
            FROM quality.specs
            """;

    private final JdbcClient jdbc;
    private final AuditService audit;
    private final OperationsAccess access;
    private final FinanceClock clock;

    Specs(JdbcClient jdbc, AuditService audit, OperationsAccess access, FinanceClock clock) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.access = access;
        this.clock = clock;
    }

    record SpecRow(UUID id, String subject, String subjectKind, String parameter, String stages, BigDecimal minValue, BigDecimal maxValue, String basis,
                   boolean active, String updatedName, OffsetDateTime updatedAt) {
    }

    record SpecView(UUID id, String subject, String subjectKind, String parameter, String label, String unit, String kind, List<String> stages,
                    BigDecimal minValue, BigDecimal maxValue, String basis, boolean active, String updatedName, OffsetDateTime updatedAt) {
    }

    record SpecInput(String subject, String subjectKind, String parameter, List<String> stages, BigDecimal minValue, BigDecimal maxValue, String basis) {
    }

    record SettingsView(BigDecimal bagNominalKg, BigDecimal bagToleranceKg, String bagBasis, int retainDays, String retainBasis, String updatedName,
                        OffsetDateTime updatedAt) {
    }

    @Transactional(readOnly = true)
    List<SpecView> list(boolean all) {
        return jdbc.sql(SELECT + (all ? "" : " WHERE active") + " ORDER BY subject_kind DESC, subject, parameter").query(SpecRow.class).list()
                .stream().map(Specs::view).toList();
    }

    @Transactional(readOnly = true)
    List<String> materialNames() {
        return jdbc.sql("""
                SELECT DISTINCT ON (lower(name)) name FROM (
                  SELECT subject AS name FROM quality.specs WHERE active AND subject_kind = 'MATERIAL'
                  UNION SELECT name FROM inventory.items WHERE kind = 'RAW_MATERIAL' AND active
                ) x ORDER BY lower(name), name
                """).query(String.class).list();
    }

    @Transactional(readOnly = true)
    List<String> subjects(String kind) {
        return jdbc.sql("SELECT DISTINCT subject FROM quality.specs WHERE active AND subject_kind = :kind ORDER BY subject").param("kind", kind)
                .query(String.class).list();
    }

    @Transactional(readOnly = true)
    Optional<SpecView> find(String subject, String parameter) {
        return jdbc.sql(SELECT + " WHERE active AND lower(subject) = lower(:subject) AND parameter = :parameter").param("subject", subject)
                .param("parameter", parameter).query(SpecRow.class).optional().map(Specs::view);
    }

    @Transactional(readOnly = true)
    List<SpecView> planned(String subject, String stage) {
        return jdbc.sql(SELECT + " WHERE active AND lower(subject) = lower(:subject) AND :stage = ANY (stages) ORDER BY parameter")
                .param("subject", subject).param("stage", stage).query(SpecRow.class).list().stream().map(Specs::view).toList();
    }

    SpecView save(SpecInput in) {
        access.require(Permission.QUALITY_APPROVE, "change the specifications; the quality manager sets them");
        SpecInput d = in == null ? new SpecInput(null, null, null, null, null, null, null) : in;
        String subject = OperationsAccess.requiredText(d.subject(), 80, "Name the cement grade or the raw material.");
        String kind = Values.oneOf(d.subjectKind(), List.of("PRODUCT", "MATERIAL"), "Say whether it is a cement grade or a raw material.");
        String parameter = Values.oneOf(d.parameter(), PARAMETERS.keySet(), "Choose the test.");
        List<String> stages = kind.equals("MATERIAL") ? List.of("RAW_MATERIAL") : stages(d.stages());
        BigDecimal min = d.minValue() == null ? null : Values.decimal(d.minValue(), BigDecimal.ZERO, MOST, 3, "Enter the lowest value allowed.");
        BigDecimal max = d.maxValue() == null ? null : Values.decimal(d.maxValue(), BigDecimal.ZERO, MOST, 3, "Enter the highest value allowed.");
        if (min == null && max == null) {
            throw new BusinessRuleException("REQUIRED", "Enter a lowest value, a highest value or both.");
        }
        if (min != null && max != null && min.compareTo(max) > 0) {
            throw new BusinessRuleException("BAD_RANGE", "The lowest value is above the highest.");
        }
        String basis = OperationsAccess.requiredText(d.basis(), 300, "Say where the limit comes from (the standard or a plant target).");
        CurrentUser me = access.user();
        SpecView before = find(subject, parameter).orElse(null);
        jdbc.sql("""
                INSERT INTO quality.specs (id, subject, subject_kind, parameter, stages, min_value, max_value, basis, updated_by, updated_name, updated_at)
                VALUES (:id, :subject, :kind, :parameter, string_to_array(:stages, ','), :min, :max, :basis, :by, :name, :now)
                ON CONFLICT (subject, parameter) DO UPDATE SET subject_kind = EXCLUDED.subject_kind, stages = EXCLUDED.stages,
                    min_value = EXCLUDED.min_value, max_value = EXCLUDED.max_value, basis = EXCLUDED.basis, active = true,
                    updated_by = EXCLUDED.updated_by, updated_name = EXCLUDED.updated_name, updated_at = EXCLUDED.updated_at,
                    version = quality.specs.version + 1
                """).param("id", Ids.newId()).param("subject", before == null ? subject : before.subject()).param("kind", kind)
                .param("parameter", parameter).param("stages", String.join(",", stages)).param("min", min).param("max", max).param("basis", basis)
                .param("by", me.id()).param("name", me.label()).param("now", clock.now()).update();
        SpecView after = find(subject, parameter).orElseThrow();
        audit.record(before == null ? "quality.spec_added" : "quality.spec_changed", "quality_spec", after.id(), before, after);
        return after;
    }

    SpecView retire(UUID id) {
        access.require(Permission.QUALITY_APPROVE, "change the specifications; the quality manager sets them");
        SpecRow before = jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(SpecRow.class).optional()
                .orElseThrow(() -> NotFoundException.of("Specification", id));
        CurrentUser me = access.user();
        jdbc.sql("UPDATE quality.specs SET active = false, updated_by = :by, updated_name = :name, updated_at = :now, version = version + 1 WHERE id = :id")
                .param("by", me.id()).param("name", me.label()).param("now", clock.now()).param("id", id).update();
        audit.record("quality.spec_retired", "quality_spec", id, view(before), Map.of("active", false));
        return jdbc.sql(SELECT + " WHERE id = :id").param("id", id).query(SpecRow.class).optional().map(Specs::view).orElseThrow();
    }

    @Transactional(readOnly = true)
    SettingsView settings() {
        return jdbc.sql("""
                SELECT bag_nominal_kg, bag_tolerance_kg, bag_basis, retain_days, retain_basis, updated_name, updated_at FROM quality.settings WHERE id = 1
                """).query(SettingsView.class).single();
    }

    SettingsView saveSettings(SettingsView in) {
        access.require(Permission.QUALITY_APPROVE, "change the lab settings; the quality manager sets them");
        if (in == null) {
            throw new BusinessRuleException("REQUIRED", "Enter the settings.");
        }
        BigDecimal nominal = Values.decimal(in.bagNominalKg(), new BigDecimal("1"), new BigDecimal("100"), 2, "Enter the bag weight (1 to 100 kg).");
        BigDecimal tolerance = Values.decimal(in.bagToleranceKg(), new BigDecimal("0.001"), new BigDecimal("9.999"), 3, "Enter the tolerance below the bag weight.");
        String bagBasis = OperationsAccess.requiredText(in.bagBasis(), 300, "Say where the bag tolerance comes from.");
        int retain = Values.whole(in.retainDays(), 1, 3650, "Keep reference samples for 1 to 3,650 days.");
        String retainBasis = OperationsAccess.requiredText(in.retainBasis(), 300, "Say where the keeping period comes from.");
        SettingsView before = settings();
        CurrentUser me = access.user();
        jdbc.sql("""
                UPDATE quality.settings SET bag_nominal_kg = :nominal, bag_tolerance_kg = :tolerance, bag_basis = :bagBasis, retain_days = :retain,
                    retain_basis = :retainBasis, updated_by = :by, updated_name = :name, updated_at = :now WHERE id = 1
                """).param("nominal", nominal).param("tolerance", tolerance).param("bagBasis", bagBasis).param("retain", retain)
                .param("retainBasis", retainBasis).param("by", me.id()).param("name", me.label()).param("now", clock.now()).update();
        SettingsView after = settings();
        audit.record("quality.settings_changed", "quality_settings", 1, before, after);
        return after;
    }

    static boolean inSpec(BigDecimal value, BigDecimal min, BigDecimal max) {
        return (min == null || value.compareTo(min) >= 0) && (max == null || value.compareTo(max) <= 0);
    }

    private static List<String> stages(List<String> stages) {
        if (stages == null || stages.isEmpty()) {
            throw new BusinessRuleException("REQUIRED", "Choose the stages where the test is done.");
        }
        List<String> out = new ArrayList<>();
        for (String s : stages) {
            String v = Values.oneOf(s, List.of("MILL", "SILO", "DISPATCH"), "A cement grade is tested at the mill, the silo or dispatch.");
            if (!out.contains(v)) {
                out.add(v);
            }
        }
        return out;
    }

    private static SpecView view(SpecRow r) {
        Parameter p = PARAMETERS.get(r.parameter());
        return new SpecView(r.id(), r.subject(), r.subjectKind(), r.parameter(), p.label(), p.unit(), p.kind(), List.of(r.stages().split(",")),
                r.minValue(), r.maxValue(), r.basis(), r.active(), r.updatedName(), r.updatedAt());
    }

    private static Map<String, Parameter> parameters() {
        Map<String, Parameter> m = new LinkedHashMap<>();
        for (Parameter p : List.of(
                new Parameter("BLAINE", "Blaine fineness", "cm²/g", "PROCESS", null),
                new Parameter("RESIDUE_45", "Residue on 45 µm", "%", "PROCESS", null),
                new Parameter("MILL_TEMP", "Mill outlet temperature", "°C", "PROCESS", null),
                new Parameter("SO3", "SO₃", "%", "CHEMICAL", null),
                new Parameter("LOI", "Loss on ignition", "%", "CHEMICAL", null),
                new Parameter("IR", "Insoluble residue", "%", "CHEMICAL", null),
                new Parameter("CHLORIDE", "Chloride", "%", "CHEMICAL", null),
                new Parameter("FREE_LIME", "Free lime", "%", "CHEMICAL", null),
                new Parameter("MGO", "MgO", "%", "CHEMICAL", null),
                new Parameter("SIO2", "SiO₂", "%", "CHEMICAL", null),
                new Parameter("FE2O3", "Fe₂O₃", "%", "CHEMICAL", null),
                new Parameter("AL2O3", "Al₂O₃", "%", "CHEMICAL", null),
                new Parameter("CAO", "CaO", "%", "CHEMICAL", null),
                new Parameter("CACO3", "CaCO₃ content", "%", "CHEMICAL", null),
                new Parameter("MOISTURE", "Moisture", "%", "CHEMICAL", null),
                new Parameter("METHYLENE_BLUE", "Methylene blue value", "g/kg", "CHEMICAL", null),
                new Parameter("SIEVE", "Sieve analysis, retained", "%", "PHYSICAL", null),
                new Parameter("STRENGTH_1D", "Compressive strength, 1 day", "MPa", "PHYSICAL", 1),
                new Parameter("STRENGTH_2D", "Compressive strength, 2 days", "MPa", "PHYSICAL", 2),
                new Parameter("STRENGTH_7D", "Compressive strength, 7 days", "MPa", "PHYSICAL", 7),
                new Parameter("STRENGTH_28D", "Compressive strength, 28 days", "MPa", "PHYSICAL", 28),
                new Parameter("INITIAL_SET", "Initial setting time", "min", "PHYSICAL", null),
                new Parameter("FINAL_SET", "Final setting time", "min", "PHYSICAL", null),
                new Parameter("SOUNDNESS", "Soundness (Le Chatelier)", "mm", "PHYSICAL", null))) {
            m.put(p.code(), p);
        }
        return Collections.unmodifiableMap(m);
    }
}
