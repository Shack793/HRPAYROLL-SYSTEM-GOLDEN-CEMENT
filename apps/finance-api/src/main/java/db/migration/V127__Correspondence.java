// Correspondence: the incoming and outgoing letter registers, the general manager's minutes, routing to staff, responses,
// scans and the append-only trail of every letter.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V127__Correspondence extends BaseJavaMigration {

    private static final String[] SQL = {
            "CREATE SCHEMA IF NOT EXISTS correspondence",
            """
            CREATE FUNCTION correspondence.refuse_delete() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE FUNCTION correspondence.refuse_change() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              RAISE EXCEPTION '% records are never changed or deleted', replace(TG_TABLE_NAME, '_', ' ') USING ERRCODE = 'P0001';
            END $$
            """,
            """
            CREATE TABLE correspondence.letters (
              id                      uuid        PRIMARY KEY,
              reference_no            text        NOT NULL UNIQUE CHECK (length(reference_no) <= 40),
              direction               text        NOT NULL CHECK (direction IN ('IN','OUT')),
              subject                 text        NOT NULL CHECK (length(subject) BETWEEN 3 AND 300),
              category                text        NOT NULL CHECK (length(category) BETWEEN 2 AND 80),
              priority                text        NOT NULL DEFAULT 'NORMAL' CHECK (priority IN ('NORMAL','URGENT','CONFIDENTIAL')),
              status                  text        NOT NULL,
              correspondent           text        NOT NULL CHECK (length(correspondent) BETWEEN 2 AND 200),
              correspondent_ref       text        CHECK (correspondent_ref IS NULL OR length(correspondent_ref) <= 120),
              letter_date             date        NOT NULL,
              received_on             date,
              due_on                  date,
              signatory               text        CHECK (signatory IS NULL OR length(signatory) <= 160),
              body                    text        CHECK (body IS NULL OR length(body) <= 20000),
              notes                   text        CHECK (notes IS NULL OR length(notes) <= 4000),
              created_by              text        NOT NULL,
              created_name            text        NOT NULL,
              created_at              timestamptz NOT NULL DEFAULT now(),
              updated_at              timestamptz NOT NULL DEFAULT now(),
              version                 integer     NOT NULL DEFAULT 0,
              submitted_to_gm_by      text,
              submitted_to_gm_name    text,
              submitted_to_gm_at      timestamptz,
              minuted_by              text,
              minuted_name            text,
              minuted_at              timestamptz,
              minute_note             text,
              returned_by             text,
              returned_name           text,
              returned_at             timestamptz,
              return_reason           text,
              submitted_approval_by   text,
              submitted_approval_name text,
              submitted_approval_at   timestamptz,
              approved_by             text,
              approved_name           text,
              approved_at             timestamptz,
              approval_note           text,
              dispatched_by           text,
              dispatched_name         text,
              dispatched_at           timestamptz,
              dispatch_note           text,
              closed_by               text,
              closed_name             text,
              closed_at               timestamptz,
              close_note              text,
              CHECK (
                (direction = 'IN' AND status IN ('RECEIVED','PENDING_GM_REVIEW','RETURNED_TO_SECRETARY','MINUTED',
                  'FORWARDED_FOR_ACTION','FORWARDED_FOR_INFORMATION','UNDER_REVIEW','RESPONSE_SUBMITTED','ACTION_COMPLETED','CLOSED'))
                OR
                (direction = 'OUT' AND status IN ('DRAFT','PENDING_APPROVAL','RETURNED','APPROVED','DISPATCHED','CLOSED'))
              ),
              CHECK (direction = 'IN' OR (body IS NOT NULL AND length(body) BETWEEN 5 AND 20000)),
              CHECK (status <> 'CLOSED' OR (closed_at IS NOT NULL AND closed_by IS NOT NULL AND close_note IS NOT NULL)),
              CHECK (status <> 'RETURNED_TO_SECRETARY' OR return_reason IS NOT NULL),
              CHECK (status <> 'RETURNED' OR return_reason IS NOT NULL),
              CHECK (status <> 'DISPATCHED' OR dispatched_at IS NOT NULL),
              CHECK (status NOT IN ('MINUTED','FORWARDED_FOR_ACTION','FORWARDED_FOR_INFORMATION','UNDER_REVIEW','RESPONSE_SUBMITTED','ACTION_COMPLETED')
                     OR minuted_at IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_correspondence_letters_dir ON correspondence.letters (direction, status, letter_date DESC)",
            "CREATE INDEX ix_correspondence_letters_due ON correspondence.letters (due_on) WHERE due_on IS NOT NULL AND status <> 'CLOSED'",
            "CREATE INDEX ix_correspondence_letters_raised ON correspondence.letters (created_at DESC)",
            "CREATE TRIGGER letters_keep BEFORE DELETE ON correspondence.letters FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_delete()",
            """
            CREATE TABLE correspondence.letter_routes (
              id              uuid        PRIMARY KEY,
              letter_id       uuid        NOT NULL REFERENCES correspondence.letters (id),
              kind            text        NOT NULL DEFAULT 'PRIMARY' CHECK (kind IN ('PRIMARY','CC')),
              staff_id        text        NOT NULL,
              staff_name      text        NOT NULL,
              action_required text        NOT NULL DEFAULT 'FOR_INFORMATION'
                                          CHECK (action_required IN ('FOR_ACTION','FOR_INFORMATION','REVIEW','FOLLOW_UP')),
              instructions    text        CHECK (instructions IS NULL OR length(instructions) <= 2000),
              due_on          date,
              status          text        NOT NULL DEFAULT 'PENDING'
                                          CHECK (status IN ('PENDING','UNDER_REVIEW','RESPONSE_SUBMITTED','ACTION_COMPLETED')),
              assigned_by     text        NOT NULL,
              assigned_name   text        NOT NULL,
              assigned_at     timestamptz NOT NULL DEFAULT now(),
              started_at      timestamptz,
              submitted_at    timestamptz,
              completed_by    text,
              completed_name  text,
              completed_at    timestamptz,
              completion_note text        CHECK (completion_note IS NULL OR length(completion_note) <= 4000),
              UNIQUE (letter_id, staff_id, kind),
              CHECK (status <> 'ACTION_COMPLETED' OR completed_at IS NOT NULL)
            )
            """,
            "CREATE INDEX ix_correspondence_routes_letter ON correspondence.letter_routes (letter_id, kind)",
            "CREATE INDEX ix_correspondence_routes_staff ON correspondence.letter_routes (staff_id, status)",
            "CREATE TRIGGER routes_keep BEFORE DELETE ON correspondence.letter_routes FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_delete()",
            """
            CREATE FUNCTION correspondence.check_route() RETURNS trigger LANGUAGE plpgsql AS $$
            BEGIN
              IF NEW.kind = 'CC' AND (SELECT priority FROM correspondence.letters WHERE id = NEW.letter_id) = 'CONFIDENTIAL' THEN
                RAISE EXCEPTION 'A confidential letter is never copied to anyone' USING ERRCODE = 'P0001';
              END IF;
              RETURN NEW;
            END $$
            """,
            "CREATE TRIGGER routes_confidential BEFORE INSERT OR UPDATE ON correspondence.letter_routes FOR EACH ROW EXECUTE FUNCTION correspondence.check_route()",
            """
            CREATE TABLE correspondence.letter_entries (
              id         uuid        PRIMARY KEY,
              letter_id  uuid        NOT NULL REFERENCES correspondence.letters (id),
              route_id   uuid        REFERENCES correspondence.letter_routes (id),
              kind       text        NOT NULL CHECK (kind IN ('COMMENT','RESPONSE','MINUTE','RETURN','APPROVAL_RETURN','CLOSE','DISPATCH','APPROVAL')),
              body       text        NOT NULL CHECK (length(body) BETWEEN 1 AND 8000),
              actor_id   text        NOT NULL,
              actor_name text        NOT NULL,
              at         timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_correspondence_entries_letter ON correspondence.letter_entries (letter_id, at)",
            "CREATE TRIGGER entries_keep BEFORE UPDATE OR DELETE ON correspondence.letter_entries FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_change()",
            """
            CREATE TABLE correspondence.letter_files (
              id            uuid        PRIMARY KEY,
              letter_id     uuid        NOT NULL REFERENCES correspondence.letters (id),
              route_id      uuid        REFERENCES correspondence.letter_routes (id),
              kind          text        NOT NULL DEFAULT 'ATTACHMENT' CHECK (kind IN ('SCAN','ATTACHMENT','RESPONSE','MINUTE')),
              file_name     text        NOT NULL CHECK (length(file_name) BETWEEN 1 AND 120),
              content_type  text        NOT NULL CHECK (content_type IN ('application/pdf','image/jpeg','image/png','image/webp')),
              size_bytes    integer     NOT NULL CHECK (size_bytes BETWEEN 1 AND 5242880),
              sha256        text        NOT NULL,
              data          bytea       NOT NULL,
              uploaded_by   text        NOT NULL,
              uploaded_name text        NOT NULL,
              uploaded_at   timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_correspondence_files_letter ON correspondence.letter_files (letter_id, uploaded_at)",
            "CREATE TRIGGER files_keep BEFORE UPDATE OR DELETE ON correspondence.letter_files FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_change()",
            """
            CREATE TABLE correspondence.letter_views (
              letter_id       uuid        NOT NULL REFERENCES correspondence.letters (id),
              staff_id        text        NOT NULL,
              first_viewed_at timestamptz NOT NULL DEFAULT now(),
              PRIMARY KEY (letter_id, staff_id)
            )
            """,
            "CREATE TRIGGER views_keep BEFORE DELETE ON correspondence.letter_views FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_delete()",
            """
            CREATE TABLE correspondence.letter_events (
              id         uuid        PRIMARY KEY,
              letter_id  uuid        NOT NULL REFERENCES correspondence.letters (id),
              step       text        NOT NULL,
              note       text,
              actor_id   text        NOT NULL,
              actor_name text        NOT NULL,
              at         timestamptz NOT NULL DEFAULT now()
            )
            """,
            "CREATE INDEX ix_correspondence_events_letter ON correspondence.letter_events (letter_id, at)",
            "CREATE TRIGGER events_keep BEFORE UPDATE OR DELETE ON correspondence.letter_events FOR EACH ROW EXECUTE FUNCTION correspondence.refuse_change()",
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
