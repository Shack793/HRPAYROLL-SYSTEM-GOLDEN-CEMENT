package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

/**
 * Distributors can register themselves. A sign-up waits in {@code sales.registrations} until the
 * e-mailed link is confirmed (only the link's SHA-256 is stored); it then becomes a submitted
 * application with no sales officer, and the sales manager names the officer when approving it.
 * Unconfirmed sign-ups are removed when they expire.
 */
public class V35__Distributor_self_registration extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE sales.applications ALTER COLUMN officer_id DROP NOT NULL",
            "ALTER TABLE sales.applications ALTER COLUMN officer_name DROP NOT NULL",
            "ALTER TABLE sales.applications ADD COLUMN source text NOT NULL DEFAULT 'OFFICER'",
            "ALTER TABLE sales.applications ADD CONSTRAINT applications_source_check CHECK (source IN ('OFFICER','SELF'))",
            "ALTER TABLE sales.applications ADD CONSTRAINT applications_officer_check CHECK (source = 'SELF' OR officer_id IS NOT NULL)",
            """
            CREATE TABLE sales.registrations (
              id             uuid        PRIMARY KEY,
              email          text        NOT NULL,
              token_hash     char(64)    NOT NULL UNIQUE,
              details        jsonb       NOT NULL,
              ip             text,
              created_at     timestamptz NOT NULL DEFAULT now(),
              expires_at     timestamptz NOT NULL,
              verified_at    timestamptz,
              application_id uuid        REFERENCES sales.applications (id),
              CHECK (expires_at > created_at),
              CHECK ((verified_at IS NULL) = (application_id IS NULL))
            )
            """,
            "CREATE INDEX ix_registrations_email ON sales.registrations (lower(email), created_at DESC)",
            "CREATE INDEX ix_registrations_ip ON sales.registrations (ip, created_at DESC)",
            "CREATE INDEX ix_registrations_expiry ON sales.registrations (expires_at) WHERE verified_at IS NULL",
            """
            CREATE TABLE sales.registration_files (
              id              uuid        PRIMARY KEY,
              registration_id uuid        NOT NULL REFERENCES sales.registrations (id) ON DELETE CASCADE,
              kind            text        NOT NULL CHECK (kind IN ('REGISTRATION','TIN','GHANA_CARD','OTHER')),
              filename        text        NOT NULL,
              content_type    text        NOT NULL,
              bytes           bytea       NOT NULL CHECK (octet_length(bytes) BETWEEN 1 AND 5242880),
              uploaded_at     timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_registration_files_registration ON sales.registration_files (registration_id)",
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement st = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                st.execute(sql);
            }
        }
    }
}
