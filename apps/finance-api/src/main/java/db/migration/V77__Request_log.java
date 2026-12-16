// The request log: every state-changing call and every refused call to the API, written once and never changed.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V77__Request_log extends BaseJavaMigration {

    private static final String[] SQL = {
            """
            CREATE TABLE platform.request_log (
              id          bigserial   PRIMARY KEY,
              at          timestamptz NOT NULL DEFAULT now(),
              actor_id    text,
              actor_name  text,
              roles       text,
              client_id   text,
              method      text        NOT NULL,
              path        text        NOT NULL CHECK (length(path) <= 300),
              status      integer     NOT NULL,
              duration_ms integer     NOT NULL,
              ip          text,
              user_agent  text        CHECK (length(user_agent) <= 200),
              request_id  text
            )
            """,
            "CREATE INDEX ix_request_log_at ON platform.request_log (at DESC)",
            "CREATE INDEX ix_request_log_actor ON platform.request_log (actor_id, at DESC)",
            """
            CREATE FUNCTION platform.request_log_keep() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION 'request log rows are never changed' USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TRIGGER trg_request_log_keep BEFORE UPDATE OR DELETE ON platform.request_log
              FOR EACH ROW EXECUTE FUNCTION platform.request_log_keep()
            """,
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
