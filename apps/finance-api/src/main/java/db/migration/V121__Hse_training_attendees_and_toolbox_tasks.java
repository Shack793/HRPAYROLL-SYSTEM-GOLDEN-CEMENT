// Training records: how each session was given, who attended by name and department, and a toolbox talk's tasks with their hazards and controls.
package db.migration;

import java.sql.Statement;
import org.flywaydb.core.api.migration.BaseJavaMigration;
import org.flywaydb.core.api.migration.Context;

public class V121__Hse_training_attendees_and_toolbox_tasks extends BaseJavaMigration {

    private static final String[] SQL = {
            "ALTER TABLE hse.trainings ADD COLUMN method text CHECK (method IS NULL OR method IN ('CLASSROOM','PRACTICAL','ON_THE_JOB','BRIEFING','ONLINE'))",
            """
            CREATE TABLE hse.training_attendees (
              id           uuid    PRIMARY KEY,
              training_id  uuid    NOT NULL REFERENCES hse.trainings (id),
              person_ref   text    CHECK (person_ref IS NULL OR length(person_ref) <= 64),
              name         text    NOT NULL CHECK (length(name) BETWEEN 2 AND 120),
              department   text    CHECK (department IS NULL OR length(department) <= 120),
              UNIQUE (training_id, name)
            )
            """,
            "CREATE INDEX ix_training_attendees_training ON hse.training_attendees (training_id)",
            """
            CREATE TABLE hse.toolbox_tasks (
              id           uuid       PRIMARY KEY,
              training_id  uuid       NOT NULL REFERENCES hse.trainings (id),
              seq          smallint   NOT NULL CHECK (seq BETWEEN 1 AND 20),
              task         text       NOT NULL CHECK (length(task) BETWEEN 2 AND 200),
              hazards      text       NOT NULL CHECK (length(hazards) BETWEEN 2 AND 500),
              controls     text       NOT NULL CHECK (length(controls) BETWEEN 2 AND 500),
              UNIQUE (training_id, seq)
            )
            """,
    };

    @Override
    public void migrate(Context context) throws Exception {
        try (Statement s = context.getConnection().createStatement()) {
            for (String sql : SQL) {
                s.execute(sql);
            }
        }
    }
}
