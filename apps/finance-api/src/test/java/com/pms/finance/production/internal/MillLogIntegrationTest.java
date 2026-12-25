// The mill log: the control room logs each hour once with a mix of 100 %, corrects it only within a day and with a reason, readers can't write, and the Excel sheet follows the paper log.
package com.pms.finance.production.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.pms.finance.platform.FinanceClock;
import com.pms.finance.platform.error.BusinessRuleException;
import com.pms.finance.platform.security.CurrentUser;
import com.pms.finance.platform.security.CurrentUserProvider;
import com.pms.finance.platform.security.RoleGrants;
import com.pms.finance.platform.security.Roles;
import com.pms.finance.production.internal.MillLog.MillLogInput;
import com.pms.finance.production.internal.MillLog.MillLogView;
import java.io.ByteArrayInputStream;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Set;
import java.util.UUID;
import java.util.function.Supplier;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@ActiveProfiles("test")
@Transactional
class MillLogIntegrationTest {

    static final CurrentUser OPERATOR = person("t-mill-operator", "Yaw Agyeman", Roles.CONTROL_ROOM);
    static final CurrentUser ANALYST = person("t-mill-analyst", "Abena Sarpong", Roles.LAB_ANALYST);

    @Autowired MillLog log;
    @Autowired JdbcClient jdbc;
    @Autowired FinanceClock clock;

    UUID cement;
    LocalDate yesterday;

    @BeforeEach
    void cement() {
        cement = UUID.randomUUID();
        String sku = "TMILL" + System.nanoTime() % 1_000_000_000L;
        jdbc.sql("INSERT INTO inventory.items (id, code, name, kind, uom, sku, kg_per_unit) VALUES (:id, :code, :name, 'FINISHED_GOOD', 'BAG', :sku, 50)")
                .param("id", cement).param("code", sku).param("name", "Test cement 42.5R").param("sku", sku).update();
        yesterday = clock.today().minusDays(1);
    }

    @Test
    void theControlRoomLogsEachHourOnceWithAMixOf100() {
        MillLogView seven = as(OPERATOR, () -> log.record(reading(yesterday, 7, "82", "5", "8", "5", null)));
        assertThat(seven.totalFeed()).isEqualByComparingTo("120.00");
        assertThat(seven.product()).isEqualTo("Test cement 42.5R");
        assertThat(seven.operatorInitials()).isEqualTo("YA");
        assertThat(seven.enteredName()).isEqualTo("Yaw Agyeman");
        assertRule(() -> as(OPERATOR, () -> log.record(reading(yesterday, 7, "82", "5", "8", "5", null))), "HOUR_LOGGED");
        assertRule(() -> as(OPERATOR, () -> log.record(reading(yesterday, 8, "80", "5", "8", "5", null))), "MIX_NOT_100");
        assertRule(() -> as(OPERATOR, () -> log.record(reading(yesterday.minusDays(1), 8, "82", "5", "8", "5", null))), "BAD_DATE");
        assertRule(() -> as(OPERATOR, () -> log.record(reading(yesterday, 24, "82", "5", "8", "5", null))), "BAD_NUMBER");
        assertRule(() -> as(OPERATOR, () -> log.record(withBlaine(reading(yesterday, 8, "82", "5", "8", "5", null), "12000"))), "BAD_NUMBER");
        assertRule(() -> as(ANALYST, () -> log.record(reading(yesterday, 9, "82", "5", "8", "5", null))), "FORBIDDEN");
        if (clock.now().getHour() < 23) {
            assertRule(() -> as(OPERATOR, () -> log.record(reading(clock.today(), clock.now().getHour() + 1, "82", "5", "8", "5", null))), "FUTURE_HOUR");
        }
        as(OPERATOR, () -> log.record(reading(clock.today(), 0, "82", "5", "8", "5", "kwa")));
        MillLog.MillLogPage today = as(ANALYST, () -> log.entries(null, null));
        assertThat(today.entries()).extracting(MillLogView::hour).containsExactly(0);
        assertThat(today.entries().getFirst().operatorInitials()).isEqualTo("KWA");
        assertThat(today.missingHours()).doesNotContain(0).hasSize(clock.now().getHour());
        assertThat(as(ANALYST, () -> log.entries(yesterday, clock.today())).entries()).hasSize(2);
        assertRule(() -> as(ANALYST, () -> log.entries(clock.today(), yesterday)), "BAD_RANGE");
        assertRule(() -> as(ANALYST, () -> log.entries(clock.today().minusDays(MillLog.MAX_DAYS), clock.today())), "BAD_RANGE");
        assertThatThrownBy(() -> jdbc.sql("DELETE FROM production.mill_logs WHERE id = :id").param("id", seven.id()).update())
                .hasMessageContaining("never deleted");
    }

    @Test
    void aCorrectionNeedsAReasonAndComesWithinADay() {
        MillLogView ten = as(OPERATOR, () -> log.record(reading(yesterday, 10, "82", "5", "8", "5", null)));
        assertRule(() -> as(OPERATOR, () -> log.correct(ten.id(), reading(yesterday, 10, "82", "5", "8", "5", null))), "REQUIRED");
        MillLogView fixed = as(OPERATOR, () -> log.correct(ten.id(), withReason(withBlaine(reading(yesterday, 10, "82", "5", "8", "5", null), "3650"),
                "Blaine read from the wrong line")));
        assertThat(fixed.blaine()).isEqualByComparingTo("3650");
        assertThat(fixed.correctedName()).isEqualTo("Yaw Agyeman");
        assertThat(fixed.correctionReason()).isEqualTo("Blaine read from the wrong line");
        assertThat(fixed.hour()).isEqualTo(10);
        jdbc.sql("UPDATE production.mill_logs SET entered_at = now() - interval '25 hours' WHERE id = :id").param("id", ten.id()).update();
        assertRule(() -> as(OPERATOR, () -> log.correct(ten.id(), withReason(reading(yesterday, 10, "82", "5", "8", "5", null), "Again"))), "TOO_LATE");
    }

    @Test
    void theExcelSheetFollowsThePaperLog() throws Exception {
        as(OPERATOR, () -> log.record(reading(yesterday, 6, "82", "5", "8", "5", "YA")));
        byte[] xlsx = as(ANALYST, () -> log.excel(yesterday, yesterday)).body();
        try (XSSFWorkbook wb = new XSSFWorkbook(new ByteArrayInputStream(xlsx))) {
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getSheetName()).isEqualTo("Cement mill log");
            Row head = sheet.getRow(2);
            assertThat(head.getCell(0).getStringCellValue()).isEqualTo("Date");
            assertThat(head.getCell(1).getStringCellValue()).isEqualTo("Hour");
            assertThat(head.getCell(2).getStringCellValue()).isEqualTo("Product Type");
            assertThat(head.getCell(11).getStringCellValue()).isEqualTo("Total Feed (t/h)");
            assertThat(head.getCell(28).getStringCellValue()).isEqualTo("Bag Filter DP (mbar)");
            assertThat(head.getCell(29).getStringCellValue()).isEqualTo("Observations / Alarms / Corrective Action");
            assertThat(head.getCell(31).getStringCellValue()).isEqualTo("Supervisor Initials");
            Row first = sheet.getRow(3);
            assertThat(first.getCell(1).getStringCellValue()).isEqualTo("06:00");
            assertThat(first.getCell(3).getNumericCellValue()).isEqualTo(82.0);
            assertThat(first.getCell(11).getNumericCellValue()).isEqualTo(120.0);
        }
    }

    private MillLogInput reading(LocalDate day, int hour, String clinker, String gypsum, String limestone, String additive, String initials) {
        return new MillLogInput(day, hour, cement, new BigDecimal(clinker), new BigDecimal(gypsum), new BigDecimal(limestone), new BigDecimal(additive),
                new BigDecimal("98.4"), new BigDecimal("6"), new BigDecimal("9.6"), new BigDecimal("6"), new BigDecimal("92.5"), new BigDecimal("108.2"),
                new BigDecimal("61.0"), new BigDecimal("58.4"), new BigDecimal("57.9"), new BigDecimal("1120"), new BigDecimal("4.20"), new BigDecimal("312.5"),
                new BigDecimal("3150"), new BigDecimal("42.0"), new BigDecimal("185000"), new BigDecimal("3480"), new BigDecimal("8.50"), new BigDecimal("96.0"),
                new BigDecimal("118.00"), new BigDecimal("265.00"), new BigDecimal("12.5"), "Steady running", initials, null, null);
    }

    private static MillLogInput withBlaine(MillLogInput in, String blaine) {
        return new MillLogInput(in.logDate(), in.hour(), in.itemId(), in.clinkerPct(), in.gypsumPct(), in.limestonePct(), in.additivePct(), in.clinkerFeed(),
                in.gypsumFeed(), in.limestoneFeed(), in.additiveFeed(), in.inletTemp(), in.outletTemp(), in.outletBearingTemp(), in.deBearingTemp(),
                in.ndeBearingTemp(), in.separatorRpm(), in.vibration(), in.motorCurrent(), in.powerKw(), in.diffPressure(), in.airflow(),
                new BigDecimal(blaine), in.residue45(), in.cementTemp(), in.millOutput(), in.rejectRate(), in.bagFilterDp(), in.observations(),
                in.operatorInitials(), in.supervisorInitials(), in.correctionReason());
    }

    private static MillLogInput withReason(MillLogInput in, String reason) {
        return new MillLogInput(in.logDate(), in.hour(), in.itemId(), in.clinkerPct(), in.gypsumPct(), in.limestonePct(), in.additivePct(), in.clinkerFeed(),
                in.gypsumFeed(), in.limestoneFeed(), in.additiveFeed(), in.inletTemp(), in.outletTemp(), in.outletBearingTemp(), in.deBearingTemp(),
                in.ndeBearingTemp(), in.separatorRpm(), in.vibration(), in.motorCurrent(), in.powerKw(), in.diffPressure(), in.airflow(), in.blaine(),
                in.residue45(), in.cementTemp(), in.millOutput(), in.rejectRate(), in.bagFilterDp(), in.observations(), in.operatorInitials(),
                in.supervisorInitials(), reason);
    }

    private static CurrentUser person(String id, String name, String role) {
        Set<String> roles = Set.of(role);
        return new CurrentUser(id, id, name, null, roles, RoleGrants.permissionsFor(roles), Set.of(), null, "test", "2", false);
    }

    private static <T> T as(CurrentUser user, Supplier<T> work) {
        return CurrentUserProvider.runAs(user, work);
    }

    private static void assertRule(Runnable r, String code) {
        assertThatThrownBy(r::run).isInstanceOf(BusinessRuleException.class)
                .satisfies(e -> assertThat(((BusinessRuleException) e).code()).isEqualTo(code));
    }
}
