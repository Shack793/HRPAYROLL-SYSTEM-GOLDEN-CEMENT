// The lab's cement mill tests (SO3, Blaine, retention, mill temperature and any other recorded) for production, the control room and the GM.
package com.pms.finance.quality.internal;

import com.pms.finance.operations.Values;
import com.pms.finance.platform.FinanceClock;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
class MillTests {

    private static final List<String> ORDER = List.copyOf(Specs.PARAMETERS.keySet());

    record Result(String parameter, String label, String unit, BigDecimal value, BigDecimal minValue, BigDecimal maxValue, Boolean inSpec) {
    }

    record MillTest(UUID sampleId, String sampleNo, String subject, String point, OffsetDateTime sampledAt, String status, List<Result> results) {
    }

    record Row(UUID id, String sampleNo, String subject, String point, OffsetDateTime sampledAt, String status, String parameter, BigDecimal value,
                       BigDecimal minValue, BigDecimal maxValue, Boolean inSpec) {
    }

    private final JdbcClient jdbc;
    private final FinanceClock clock;

    MillTests(JdbcClient jdbc, FinanceClock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    List<MillTest> list(Integer days) {
        int window = days == null ? 3 : Values.whole(days, 1, 90, "Choose up to 90 days.");
        List<Row> rows = jdbc.sql("""
                SELECT s.id, s.sample_no, s.subject, s.point, s.sampled_at, s.status, r.parameter, r.value, r.min_value, r.max_value, r.in_spec
                FROM quality.samples s LEFT JOIN quality.results r ON r.sample_id = s.id
                WHERE s.id IN (SELECT id FROM quality.samples WHERE stage = 'MILL' AND status <> 'CANCELLED' AND sampled_at >= :from
                               ORDER BY sampled_at DESC LIMIT 100)
                ORDER BY s.sampled_at DESC
                """).param("from", clock.now().minusDays(window)).query(Row.class).list();
        Map<UUID, MillTest> tests = new LinkedHashMap<>();
        for (Row r : rows) {
            MillTest t = tests.computeIfAbsent(r.id(), k -> new MillTest(r.id(), r.sampleNo(), r.subject(), r.point(), r.sampledAt(), r.status(),
                    new ArrayList<>()));
            if (r.parameter() != null) {
                Specs.Parameter p = Specs.PARAMETERS.get(r.parameter());
                t.results().add(new Result(r.parameter(), p.label(), p.unit(), r.value(), r.minValue(), r.maxValue(), r.inSpec()));
            }
        }
        List<MillTest> out = new ArrayList<>();
        for (MillTest t : tests.values()) {
            List<Result> sorted = t.results().stream().sorted(Comparator.comparingInt(x -> ORDER.indexOf(x.parameter()))).toList();
            out.add(new MillTest(t.sampleId(), t.sampleNo(), t.subject(), t.point(), t.sampledAt(), t.status(), sorted));
        }
        return out;
    }
}
