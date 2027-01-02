package io.github.vincpad.farouk.data

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.vincpad.farouk.data.local.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Upgrading the app keeps the local data and gets the task photos. */
@RunWith(AndroidJUnit4::class)
class MigrationTest {
    @get:Rule
    val helper = MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    fun v1ToV2AddsPhotosAndPullsTasksAgain() {
        helper.createDatabase("migration-test", 1).use { db ->
            db.execSQL(
                "INSERT INTO tasks (id, project_id, assignee_id, parent_id, title, description, priority, due_date, due_time, " +
                    "timezone, rrule, recurrence_mode, status, raw_input, position, completed_at, catch_up, created_at, " +
                    "updated_at, deleted_at) VALUES ('t1', 'p', '', '', 'Courses', '', 4, '', '', 'Europe/Paris', '', " +
                    "'fixed', 'open', '', 'a0', '', 0, '', '2026-12-20 10:00:00.000Z', '')",
            )
            db.execSQL("INSERT INTO sync_cursors (collection, cursor) VALUES ('tasks', '2026-12-20 10:00:00.000Z')")
            db.execSQL("INSERT INTO sync_cursors (collection, cursor) VALUES ('projects', '2026-12-20 10:00:00.000Z')")
        }
        helper.runMigrationsAndValidate("migration-test", 2, true, AppDatabase.MIGRATION_1_2).use { db ->
            db.query("SELECT title, photos FROM tasks").use {
                it.moveToFirst()
                assertEquals("Courses", it.getString(0))
                assertEquals("[]", it.getString(1))
            }
            db.query("SELECT collection FROM sync_cursors").use {
                it.moveToFirst()
                assertEquals(1, it.count)
                assertEquals("projects", it.getString(0))
            }
        }
    }
}
