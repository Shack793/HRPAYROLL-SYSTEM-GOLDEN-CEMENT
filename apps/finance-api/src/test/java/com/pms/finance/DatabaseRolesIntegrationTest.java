package com.pms.finance;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.ActiveProfiles;

/**
 * The application's database login (finance_app) can work with rows but can't undo the protections:
 * it can't disable the ledger or audit triggers, change or delete audit rows, truncate tables or create
 * new ones. Needs the finance_app role (scripts/dev-postgres.sh, CI); skipped where it doesn't exist.
 */
@SpringBootTest
@ActiveProfiles("test")
class DatabaseRolesIntegrationTest {

    @Autowired
    JdbcClient jdbc;

    @Value("${spring.datasource.url}")
    String url;

    @Test
    void theApplicationLoginCannotWeakenTheBooks() throws SQLException {
        assumeTrue(jdbc.sql("SELECT count(*) FROM pg_roles WHERE rolname = 'finance_app'").query(Long.class).single() == 1,
                "finance_app role not present");
        try (Connection app = DriverManager.getConnection(url, "finance_app", System.getenv().getOrDefault("FINANCE_APP_DB_PASSWORD", "finance_app"));
             Statement st = app.createStatement()) {
            app.setAutoCommit(true);
            // Everyday work is allowed.
            assertThat(st.executeQuery("SELECT count(*) FROM platform.audit_log").next()).isTrue();
            assertThat(st.executeQuery("SELECT count(*) FROM ledger.journal_lines").next()).isTrue();
            // The protections are not.
            assertRefused(st, "ALTER TABLE ledger.journal_lines DISABLE TRIGGER ALL");
            assertRefused(st, "ALTER TABLE platform.audit_log DISABLE TRIGGER ALL");
            assertRefused(st, "UPDATE platform.audit_log SET action = action");
            assertRefused(st, "DELETE FROM platform.audit_log");
            assertRefused(st, "TRUNCATE ledger.journal_lines");
            assertRefused(st, "DROP TABLE ledger.journal_lines");
            assertRefused(st, "CREATE TABLE public.scratch (id int)");
            assertRefused(st, "CREATE TABLE ledger.scratch (id int)");
        }
    }

    private static void assertRefused(Statement st, String sql) {
        assertThatThrownBy(() -> st.execute(sql)).as(sql).isInstanceOf(SQLException.class)
                .satisfies(e -> assertThat(((SQLException) e).getSQLState()).as(sql).isIn("42501", "42P01", "0A000"));
    }
}
