package com.timeflow.postgres;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.flywaydb.core.Flyway;
import org.flywaydb.core.api.MigrationInfo;
import org.flywaydb.core.api.MigrationState;
import org.flywaydb.core.api.configuration.FluentConfiguration;
import org.flywaydb.core.api.output.MigrateResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfEnvironmentVariable;

/**
 * Issue 26: runs the real Flyway migrations (V1..latest, exactly as the application does) against a real
 * PostgreSQL database and checks the resulting schema and constraint behaviour with plain JDBC.
 *
 * <p>Opt-in: skipped unless {@code TIMEFLOW_TEST_DATABASE_URL} is set (see {@link PostgresTestDatabase}).
 * Every test starts from an empty database. All data is synthetic; every statement auto-commits, so rows
 * are committed before they are deleted, as in production.
 */
@EnabledIfEnvironmentVariable(named = PostgresTestDatabase.URL_ENV, matches = ".+")
class PostgresMigrationTest {

    /** {table, column, referenced table} for the Fix 16 / V6 foreign keys. */
    private static final String[][] V6_FOREIGN_KEYS = {
            {"time_records", "task_id", "tasks"},
            {"time_records", "timetable_entry_id", "timetable_entries"},
            {"active_timers", "task_id", "tasks"},
            {"active_timers", "timetable_entry_id", "timetable_entries"},
            {"tasks", "roadmap_topic_id", "roadmap_topics"},
            {"tasks", "learning_area_id", "learning_areas"},
            {"roadmaps", "learning_area_id", "learning_areas"},
    };

    /** Tables whose category_id already had an ON DELETE SET NULL foreign key before V6. */
    private static final String[] TABLES_WITH_CATEGORY_FK = {
            "timetable_entries", "active_timers", "time_records", "tasks",
            "roadmap_topics", "learning_areas", "weekday_pattern_items", "holiday_schedule_entries",
    };

    @BeforeEach
    void startFromAnEmptyDatabase() throws SQLException {
        PostgresTestDatabase.wipe();
    }

    // ---------------------------------------------------------------- Flyway on an empty database

    @Test
    void emptyDatabaseMigratesToTheLatestVersionAndValidates() {
        Flyway flyway = flyway(null);
        MigrateResult result = flyway.migrate();
        assertTrue(result.success, "Flyway reported an unsuccessful migration");

        List<String> applied = new ArrayList<>();
        for (MigrationInfo info : flyway.info().all()) {
            if (info.getVersion() == null) {
                continue; // not a versioned migration
            }
            assertEquals(MigrationState.SUCCESS, info.getState(), "state of V" + info.getVersion());
            applied.add(info.getVersion().getVersion());
        }
        assertTrue(applied.containsAll(List.of("1", "2", "3", "4", "5", "6")), "applied versions: " + applied);
        assertEquals(applied.size(), result.migrationsExecuted);
        assertNotNull(flyway.info().current());
        flyway.validate(); // checksums of every applied migration still match the files on the classpath
    }

    @Test
    void restartAgainstAnAlreadyMigratedDatabaseIsANoOp() {
        assertTrue(flyway(null).migrate().success);

        Flyway restarted = flyway(null); // a new Flyway instance behaves like an application restart
        MigrateResult second = restarted.migrate();
        assertTrue(second.success);
        assertEquals(0, second.migrationsExecuted);
        restarted.validate();
    }

    // ---------------------------------------------------------------- schema: constraints really exist

    @Test
    void latestSchemaHasTheV6ForeignKeysWithOnDeleteSetNull() throws SQLException {
        flyway(null).migrate();

        for (String[] fk : V6_FOREIGN_KEYS) {
            assertEquals("n:true:" + fk[2], foreignKey(fk[0], fk[1]), fk[0] + "." + fk[1]);
        }
        for (String table : TABLES_WITH_CATEGORY_FK) {
            assertEquals("n:true:categories", foreignKey(table, "category_id"), table + ".category_id");
        }
    }

    // ---------------------------------------------------------------- constraint behaviour

    @Test
    void deletingReferencedRowsSetsReferencesToNullAndKeepsTheReferencingRows() throws SQLException {
        flyway(null).migrate();
        UUID user = UUID.randomUUID(), category = UUID.randomUUID(), month = UUID.randomUUID();
        UUID entry1 = UUID.randomUUID(), entry2 = UUID.randomUUID(), area = UUID.randomUUID();
        UUID roadmap = UUID.randomUUID(), topic = UUID.randomUUID();
        UUID task1 = UUID.randomUUID(), task2 = UUID.randomUUID();
        UUID record1 = UUID.randomUUID(), record2 = UUID.randomUUID(), timer = UUID.randomUUID();
        UUID otherUser = UUID.randomUUID(); // owns no timer, so the active_timers probes below can only fail on the reference

        run("INSERT INTO users (id, email, username, password_hash, created_at) VALUES ('%s','fk@example.test','fkuser','x', now())", user);
        run("INSERT INTO users (id, email, username, password_hash, created_at) VALUES ('%s','fk2@example.test','fkuser2','x', now())", otherUser);
        run("INSERT INTO categories (id, user_id, name, color, created_at) VALUES ('%s','%s','Work','#ffffff', now())", category, user);
        run("INSERT INTO timetable_months (id, user_id, month, updated_at) VALUES ('%s','%s','2026-10', now())", month, user);
        run("INSERT INTO timetable_entries (id, timetable_month_id, entry_date, day_of_week, title, start_time, end_time, category_id) "
                + "VALUES ('%s','%s',DATE '2026-10-05',1,'Deep work','09:00','10:00','%s')", entry1, month, category);
        run("INSERT INTO timetable_entries (id, timetable_month_id, entry_date, day_of_week, title, start_time, end_time, category_id) "
                + "VALUES ('%s','%s',DATE '2026-10-05',1,'Reading','10:00','11:00','%s')", entry2, month, category);
        run("INSERT INTO learning_areas (id, user_id, title, category_id, created_at) VALUES ('%s','%s','Java','%s', now())", area, user, category);
        run("INSERT INTO roadmaps (id, user_id, title, learning_area_id, month, created_at) VALUES ('%s','%s','Roadmap','%s','2026-10', now())", roadmap, user, area);
        run("INSERT INTO roadmap_topics (id, roadmap_id, title, month, original_month) VALUES ('%s','%s','Topic','2026-10','2026-10')", topic, roadmap);
        run("INSERT INTO tasks (id, user_id, title, task_date, category_id, roadmap_topic_id, learning_area_id, created_at) "
                + "VALUES ('%s','%s','Task 1',DATE '2026-10-05','%s','%s','%s', now())", task1, user, category, topic, area);
        run("INSERT INTO tasks (id, user_id, title, task_date, category_id, created_at) "
                + "VALUES ('%s','%s','Task 2',DATE '2026-10-06','%s', now())", task2, user, category);
        run("INSERT INTO time_records (id, user_id, title, task_id, timetable_entry_id, category_id, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','rec1','%s','%s','%s',30, now(), now(), DATE '2026-10-05', now())", record1, user, task1, entry1, category);
        run("INSERT INTO time_records (id, user_id, title, task_id, timetable_entry_id, category_id, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','rec2','%s','%s','%s',15, now(), now(), DATE '2026-10-06', now())", record2, user, task2, entry2, category);
        run("INSERT INTO active_timers (id, user_id, title, task_id, timetable_entry_id, category_id, start_time) "
                + "VALUES ('%s','%s','timer','%s','%s','%s', now())", timer, user, task1, entry1, category);

        // 1. the constraints are enforced: a reference to a row that does not exist is rejected (SQLSTATE 23503)
        //    by exactly the V6 constraint under test (every other reference in these rows is valid)
        String missing = UUID.randomUUID().toString();
        assertRejectedByForeignKey("fk_time_records_task", String.format(
                "INSERT INTO time_records (id, user_id, title, task_id, actual_minutes, start_time, end_time, date, created_at) "
                        + "VALUES ('%s','%s','x','%s',1, now(), now(), DATE '2026-10-05', now())", UUID.randomUUID(), user, missing));
        assertRejectedByForeignKey("fk_time_records_timetable_entry", String.format(
                "INSERT INTO time_records (id, user_id, title, timetable_entry_id, actual_minutes, start_time, end_time, date, created_at) "
                        + "VALUES ('%s','%s','x','%s',1, now(), now(), DATE '2026-10-05', now())", UUID.randomUUID(), user, missing));
        assertRejectedByForeignKey("fk_active_timers_task", String.format(
                "INSERT INTO active_timers (id, user_id, title, task_id, start_time) "
                        + "VALUES ('%s','%s','x','%s', now())", UUID.randomUUID(), otherUser, missing));
        assertRejectedByForeignKey("fk_active_timers_timetable_entry", String.format(
                "INSERT INTO active_timers (id, user_id, title, timetable_entry_id, start_time) "
                        + "VALUES ('%s','%s','x','%s', now())", UUID.randomUUID(), otherUser, missing));
        assertRejectedByForeignKey("fk_tasks_roadmap_topic", String.format(
                "INSERT INTO tasks (id, user_id, title, task_date, roadmap_topic_id, created_at) "
                        + "VALUES ('%s','%s','x',DATE '2026-10-05','%s', now())", UUID.randomUUID(), user, missing));
        assertRejectedByForeignKey("fk_tasks_learning_area", String.format(
                "INSERT INTO tasks (id, user_id, title, task_date, learning_area_id, created_at) "
                        + "VALUES ('%s','%s','x',DATE '2026-10-05','%s', now())", UUID.randomUUID(), user, missing));
        assertRejectedByForeignKey("fk_roadmaps_learning_area", String.format(
                "INSERT INTO roadmaps (id, user_id, title, learning_area_id, created_at) "
                        + "VALUES ('%s','%s','x','%s', now())", UUID.randomUUID(), user, missing));

        // 2. delete a task -> time_records.task_id and active_timers.task_id become NULL, the rows survive
        run("DELETE FROM tasks WHERE id = '%s'", task1);
        assertNullReference("time_records", "task_id", record1);
        assertNullReference("active_timers", "task_id", timer);
        assertEquals("30", value("time_records", "actual_minutes", record1), "record data intact");
        assertEquals(task2.toString(), value("time_records", "task_id", record2), "unrelated record untouched");

        // 3. delete a timetable entry -> both timetable_entry_id references become NULL
        run("DELETE FROM timetable_entries WHERE id = '%s'", entry1);
        assertNullReference("time_records", "timetable_entry_id", record1);
        assertNullReference("active_timers", "timetable_entry_id", timer);
        assertEquals(entry2.toString(), value("time_records", "timetable_entry_id", record2), "unrelated record untouched");

        // 4. delete a roadmap topic -> tasks.roadmap_topic_id becomes NULL (learning area link is kept)
        run("UPDATE tasks SET roadmap_topic_id = '%s', learning_area_id = '%s' WHERE id = '%s'", topic, area, task2);
        run("DELETE FROM roadmap_topics WHERE id = '%s'", topic);
        assertNullReference("tasks", "roadmap_topic_id", task2);
        assertEquals(area.toString(), value("tasks", "learning_area_id", task2));

        // 5. delete a learning area -> tasks.learning_area_id and roadmaps.learning_area_id become NULL
        run("DELETE FROM learning_areas WHERE id = '%s'", area);
        assertNullReference("tasks", "learning_area_id", task2);
        assertNullReference("roadmaps", "learning_area_id", roadmap);

        // 6. delete a category -> category_id becomes NULL everywhere it is referenced (V1 foreign keys)
        run("DELETE FROM categories WHERE id = '%s'", category);
        assertNullReference("tasks", "category_id", task2);
        assertNullReference("time_records", "category_id", record1);
        assertNullReference("active_timers", "category_id", timer);
        assertNullReference("timetable_entries", "category_id", entry2);
    }

    // ---------------------------------------------------------------- upgrade path

    @Test
    void upgradeFromV4ThroughV5ToV6KeepsLegacyDataAndClearsDanglingReferences() throws SQLException {
        assertEquals(4, flyway("4").migrate().migrationsExecuted);

        // V4-era data: learning_areas has no progress/type/target columns yet
        UUID user = UUID.randomUUID();
        UUID areaDone = UUID.randomUUID(), areaTarget = UUID.randomUUID(), areaFree = UUID.randomUUID();
        run("INSERT INTO users (id, email, username, password_hash, created_at) VALUES ('%s','legacy@example.test','legacy','x', now())", user);
        run("INSERT INTO learning_areas (id, user_id, title, goal, status, created_at) VALUES ('%s','%s','done course',NULL,'completed', now())", areaDone, user);
        run("INSERT INTO learning_areas (id, user_id, title, goal, status, created_at) VALUES ('%s','%s','has target','Target: 2026-12-31','active', now())", areaTarget, user);
        run("INSERT INTO learning_areas (id, user_id, title, goal, status, created_at) VALUES ('%s','%s','free text','Learn Java well. Target: soon','active', now())", areaFree, user);

        assertEquals(1, flyway("5").migrate().migrationsExecuted); // V5 over legacy rows
        assertEquals("100", value("learning_areas", "progress_percentage", areaDone));
        assertEquals("course", value("learning_areas", "type", areaDone));
        assertEquals("2026-12-31", value("learning_areas", "target_completion_date", areaTarget));
        assertEquals("Target: 2026-12-31", value("learning_areas", "goal", areaTarget));
        assertEquals("0", value("learning_areas", "progress_percentage", areaTarget));
        assertNull(value("learning_areas", "target_completion_date", areaFree));
        assertEquals("Learn Java well. Target: soon", value("learning_areas", "goal", areaFree));

        // V5-era data, including references that point at rows that never existed: legal before V6
        UUID month = UUID.randomUUID(), entry = UUID.randomUUID(), roadmapOk = UUID.randomUUID(), roadmapBad = UUID.randomUUID();
        UUID topic = UUID.randomUUID(), taskOk = UUID.randomUUID(), taskBad = UUID.randomUUID(), taskNone = UUID.randomUUID();
        UUID recordOk = UUID.randomUUID(), recordBad = UUID.randomUUID(), recordNone = UUID.randomUUID(), timerBad = UUID.randomUUID();
        run("INSERT INTO timetable_months (id, user_id, month, updated_at) VALUES ('%s','%s','2026-10', now())", month, user);
        run("INSERT INTO timetable_entries (id, timetable_month_id, entry_date, day_of_week, title, start_time, end_time) "
                + "VALUES ('%s','%s',DATE '2026-10-05',1,'valid entry','09:00','10:00')", entry, month);
        run("INSERT INTO roadmaps (id, user_id, title, learning_area_id, month, created_at) VALUES ('%s','%s','valid area','%s','2026-10', now())", roadmapOk, user, areaDone);
        run("INSERT INTO roadmaps (id, user_id, title, learning_area_id, month, created_at) VALUES ('%s','%s','dangling area','%s','2026-10', now())", roadmapBad, user, UUID.randomUUID());
        run("INSERT INTO roadmap_topics (id, roadmap_id, title, month, original_month) VALUES ('%s','%s','valid topic','2026-10','2026-10')", topic, roadmapOk);
        run("INSERT INTO tasks (id, user_id, title, task_date, roadmap_topic_id, learning_area_id, created_at) "
                + "VALUES ('%s','%s','valid refs',DATE '2026-10-05','%s','%s', now())", taskOk, user, topic, areaTarget);
        run("INSERT INTO tasks (id, user_id, title, task_date, roadmap_topic_id, learning_area_id, created_at) "
                + "VALUES ('%s','%s','dangling refs',DATE '2026-10-05','%s','%s', now())", taskBad, user, UUID.randomUUID(), UUID.randomUUID());
        run("INSERT INTO tasks (id, user_id, title, task_date, created_at) VALUES ('%s','%s','no refs',DATE '2026-10-05', now())", taskNone, user);
        run("INSERT INTO time_records (id, user_id, title, task_id, timetable_entry_id, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','rec valid','%s','%s',30, now(), now(), DATE '2026-10-05', now())", recordOk, user, taskOk, entry);
        run("INSERT INTO time_records (id, user_id, title, task_id, timetable_entry_id, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','rec dangling','%s','%s',20, now(), now(), DATE '2026-10-05', now())", recordBad, user, UUID.randomUUID(), UUID.randomUUID());
        run("INSERT INTO time_records (id, user_id, title, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','rec none',10, now(), now(), DATE '2026-10-05', now())", recordNone, user);
        run("INSERT INTO active_timers (id, user_id, title, task_id, timetable_entry_id, start_time) "
                + "VALUES ('%s','%s','timer dangling','%s','%s', now())", timerBad, user, UUID.randomUUID(), UUID.randomUUID());

        MigrateResult v6 = flyway(null).migrate(); // V6 over data that contains dangling references
        assertTrue(v6.success);
        assertTrue(v6.migrationsExecuted >= 1);

        assertEquals(3, PostgresTestDatabase.count("SELECT count(*) FROM tasks"), "no task deleted");
        assertEquals(3, PostgresTestDatabase.count("SELECT count(*) FROM time_records"), "no time record deleted");
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM active_timers"), "no timer deleted");
        assertEquals(2, PostgresTestDatabase.count("SELECT count(*) FROM roadmaps"), "no roadmap deleted");

        assertEquals(taskOk.toString(), value("time_records", "task_id", recordOk));
        assertEquals(entry.toString(), value("time_records", "timetable_entry_id", recordOk));
        assertNullReference("time_records", "task_id", recordBad);
        assertNullReference("time_records", "timetable_entry_id", recordBad);
        assertEquals("20", value("time_records", "actual_minutes", recordBad), "dangling record keeps its data");
        assertNullReference("active_timers", "task_id", timerBad);
        assertNullReference("active_timers", "timetable_entry_id", timerBad);
        assertEquals(topic.toString(), value("tasks", "roadmap_topic_id", taskOk));
        assertEquals(areaTarget.toString(), value("tasks", "learning_area_id", taskOk));
        assertNullReference("tasks", "roadmap_topic_id", taskBad);
        assertNullReference("tasks", "learning_area_id", taskBad);
        assertEquals(areaDone.toString(), value("roadmaps", "learning_area_id", roadmapOk));
        assertNullReference("roadmaps", "learning_area_id", roadmapBad);

        for (String[] fk : V6_FOREIGN_KEYS) {
            assertEquals("n:true:" + fk[2], foreignKey(fk[0], fk[1]), fk[0] + "." + fk[1]);
        }
        assertEquals(0, PostgresTestDatabase.orphanRowCount());
    }

    // ---------------------------------------------------------------- data lifecycle

    @Test
    void resetStyleDeletesRemoveProductivityDataKeepConfigurationAndLeaveNoOrphans() throws SQLException {
        flyway(null).migrate();
        UUID user = seedFullUser("reset");
        assertTrue(PostgresTestDatabase.totalRowCount() >= 20, "seed data should populate every table");

        // same statement order as DataController.reset()
        run("DELETE FROM active_timers WHERE user_id = '%s'", user);
        run("DELETE FROM time_records WHERE user_id = '%s'", user);
        run("DELETE FROM tasks WHERE user_id = '%s'", user);
        run("DELETE FROM roadmap_topics WHERE roadmap_id IN (SELECT id FROM roadmaps WHERE user_id = '%s')", user);
        run("DELETE FROM roadmaps WHERE user_id = '%s'", user);
        run("DELETE FROM learning_areas WHERE user_id = '%s'", user);

        for (String table : new String[] {"active_timers", "time_records", "tasks", "roadmap_topics", "roadmaps",
                "monthly_roadmap_selections", "learning_areas"}) {
            assertEquals(0, PostgresTestDatabase.count("SELECT count(*) FROM " + table), table + " cleared by reset");
        }
        for (String table : new String[] {"users", "profiles", "user_settings", "categories", "timetable_months",
                "weekday_patterns", "weekday_pattern_items", "timetable_entries", "holiday_schedules",
                "holiday_schedule_entries", "holiday_overrides", "designated_holiday_dates", "working_days"}) {
            assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM " + table), table + " preserved by reset");
        }
        assertEquals(0, PostgresTestDatabase.orphanRowCount());
    }

    @Test
    void deletingAFullyPopulatedUserRemovesEveryRowWithoutForeignKeyErrorsOrOrphans() throws SQLException {
        flyway(null).migrate();
        UUID user = seedFullUser("account");
        assertTrue(PostgresTestDatabase.totalRowCount() >= 20, "seed data should populate every table");

        run("DELETE FROM users WHERE id = '%s'", user); // what DataController.account() issues

        assertEquals(0, PostgresTestDatabase.totalRowCount(), "every user-owned row (and child row) is gone");
        assertEquals(0, PostgresTestDatabase.orphanRowCount());
    }

    // ---------------------------------------------------------------- helpers

    private static Flyway flyway(String targetVersion) {
        FluentConfiguration configuration = Flyway.configure()
                .dataSource(PostgresTestDatabase.url(), PostgresTestDatabase.username(), PostgresTestDatabase.password())
                .locations("classpath:db/migration");
        if (targetVersion != null) {
            configuration = configuration.target(targetVersion);
        }
        return configuration.load();
    }

    /** Runs a formatted statement ({@code %s} placeholders) on its own auto-commit connection. */
    private static void run(String template, Object... args) throws SQLException {
        PostgresTestDatabase.exec(String.format(template, args));
    }

    /** "{ON DELETE code}:{validated}:{referenced table}" of the foreign key on table.column, e.g. n:true:tasks. */
    private static String foreignKey(String table, String column) throws SQLException {
        return PostgresTestDatabase.scalar(
                "SELECT c.confdeltype::text || ':' || c.convalidated::text || ':' "
                        + "|| (SELECT relname FROM pg_class WHERE oid = c.confrelid) "
                        + "FROM pg_constraint c "
                        + "JOIN pg_attribute a ON a.attrelid = c.conrelid AND a.attnum = c.conkey[1] "
                        + "WHERE c.contype = 'f' AND c.conrelid = 'public." + table + "'::regclass "
                        + "AND a.attname = '" + column + "'");
    }

    private static String value(String table, String column, UUID id) throws SQLException {
        return PostgresTestDatabase.scalar("SELECT " + column + " FROM " + table + " WHERE id = '" + id + "'");
    }

    /** The row must still exist and its reference column must now be NULL. */
    private static void assertNullReference(String table, String column, UUID id) throws SQLException {
        assertEquals(1, PostgresTestDatabase.count("SELECT count(*) FROM " + table + " WHERE id = '" + id + "'"),
                table + " row must survive the delete");
        assertNull(value(table, column, id), table + "." + column + " must be NULL");
    }

    private static void assertRejectedByForeignKey(String constraint, String sql) {
        SQLException error = assertThrows(SQLException.class, () -> PostgresTestDatabase.exec(sql));
        assertEquals("23503", error.getSQLState(), sql);
        assertTrue(error.getMessage().contains("\"" + constraint + "\""),
                "expected a violation of " + constraint + " but got: " + error.getMessage());
    }

    /** One user with a row in every table that holds user-owned data. Returns the user id. */
    private static UUID seedFullUser(String tag) throws SQLException {
        UUID user = UUID.randomUUID(), category = UUID.randomUUID(), month = UUID.randomUUID();
        UUID pattern = UUID.randomUUID(), entry = UUID.randomUUID(), schedule = UUID.randomUUID();
        UUID area = UUID.randomUUID(), roadmap = UUID.randomUUID(), topic = UUID.randomUUID(), task = UUID.randomUUID();

        run("INSERT INTO users (id, email, username, password_hash, created_at) VALUES ('%s','%s@example.test','%s','x', now())", user, tag, tag);
        run("INSERT INTO profiles (user_id, updated_at) VALUES ('%s', now())", user);
        run("INSERT INTO user_settings (user_id) VALUES ('%s')", user);
        run("INSERT INTO categories (id, user_id, name, color, created_at) VALUES ('%s','%s','Cat','#000000', now())", category, user);
        run("INSERT INTO timetable_months (id, user_id, month, updated_at) VALUES ('%s','%s','2026-10', now())", month, user);
        run("INSERT INTO weekday_patterns (id, timetable_month_id, day_of_week) VALUES ('%s','%s',1)", pattern, month);
        run("INSERT INTO weekday_pattern_items (id, pattern_id, title, start_time, end_time, category_id) "
                + "VALUES ('%s','%s','pattern','09:00','10:00','%s')", UUID.randomUUID(), pattern, category);
        run("INSERT INTO timetable_entries (id, timetable_month_id, entry_date, day_of_week, title, start_time, end_time, category_id) "
                + "VALUES ('%s','%s',DATE '2026-10-05',1,'entry','09:00','10:00','%s')", entry, month, category);
        run("INSERT INTO holiday_schedules (id, user_id, updated_at) VALUES ('%s','%s', now())", schedule, user);
        run("INSERT INTO holiday_schedule_entries (id, schedule_id, title, start_time, end_time, category_id) "
                + "VALUES ('%s','%s','holiday','09:00','10:00','%s')", UUID.randomUUID(), schedule, category);
        run("INSERT INTO holiday_overrides (id, user_id, holiday_date, use_holiday_schedule) VALUES ('%s','%s',DATE '2026-10-02', true)", UUID.randomUUID(), user);
        run("INSERT INTO designated_holiday_dates (id, user_id, holiday_date) VALUES ('%s','%s',DATE '2026-10-03')", UUID.randomUUID(), user);
        run("INSERT INTO working_days (id, user_id, day_of_week) VALUES ('%s','%s',1)", UUID.randomUUID(), user);
        run("INSERT INTO learning_areas (id, user_id, title, category_id, created_at) VALUES ('%s','%s','area','%s', now())", area, user, category);
        run("INSERT INTO roadmaps (id, user_id, title, learning_area_id, month, created_at) VALUES ('%s','%s','roadmap','%s','2026-10', now())", roadmap, user, area);
        run("INSERT INTO roadmap_topics (id, roadmap_id, title, month, original_month, category_id) "
                + "VALUES ('%s','%s','topic','2026-10','2026-10','%s')", topic, roadmap, category);
        run("INSERT INTO monthly_roadmap_selections (id, user_id, month, roadmap_id) VALUES ('%s','%s','2026-10','%s')", UUID.randomUUID(), user, roadmap);
        run("INSERT INTO tasks (id, user_id, title, task_date, category_id, roadmap_topic_id, learning_area_id, created_at) "
                + "VALUES ('%s','%s','task',DATE '2026-10-05','%s','%s','%s', now())", task, user, category, topic, area);
        run("INSERT INTO time_records (id, user_id, title, task_id, timetable_entry_id, category_id, actual_minutes, start_time, end_time, date, created_at) "
                + "VALUES ('%s','%s','record','%s','%s','%s',30, now(), now(), DATE '2026-10-05', now())", UUID.randomUUID(), user, task, entry, category);
        run("INSERT INTO active_timers (id, user_id, title, task_id, timetable_entry_id, category_id, start_time) "
                + "VALUES ('%s','%s','timer','%s','%s','%s', now())", UUID.randomUUID(), user, task, entry, category);
        return user;
    }
}
