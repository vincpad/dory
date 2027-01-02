package io.github.vincpad.farouk.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.Session
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.data.sync.SyncEngine
import io.github.vincpad.farouk.data.sync.SyncResult
import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class SyncTest {
    private lateinit var db: AppDatabase
    private lateinit var server: FakePocketBase
    private lateinit var engine: SyncEngine
    private lateinit var repo: TaskRepository
    private var syncRequests = 0

    // Saturday 19 December 2026, 10:00 in Paris.
    private val clock = Clock.fixed(Instant.parse("2026-12-19T09:00:00Z"), ZoneId.of("Europe/Paris"))

    @Before
    fun setUp() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
            server = FakePocketBase()
            val session = SessionStore(context)
            session.save(Session("http://server", "token", "me", "Moi"))
            val api = PocketBase(HttpClient(server.engine), { "http://server" }, { "token" })
            engine = SyncEngine(db, api)
            repo = TaskRepository(db, session, clock) { syncRequests++ }
        }

    @After
    fun tearDown() = db.close()

    private fun task(
        title: String,
        extra: TaskEntity.() -> TaskEntity = { this },
    ) = TaskEntity(id = "", projectId = "inbox", title = title).extra()

    private fun writes() = server.requests.filter { !it.startsWith("GET") }

    @Test
    fun createdOfflineThenSent() =
        runTest {
            server.offline = true
            val t = repo.create(task("Acheter du pain"))
            assertEquals(1, syncRequests)
            assertEquals(SyncResult.OFFLINE, engine.sync())
            assertEquals(1, db.sync().pending().size)

            server.offline = false
            assertEquals(SyncResult.OK, engine.sync())
            assertEquals(0, db.sync().pending().size)
            val stored = server.records["tasks"]!![t.id]!!
            assertEquals("Acheter du pain", stored["title"]!!.jsonPrimitive.content)
            assertEquals("a0", stored["position"]!!.jsonPrimitive.content)
            // The pull brings back the server's updated_at.
            assertTrue(
                db
                    .tasks()
                    .get(t.id)!!
                    .updatedAt
                    .isNotEmpty(),
            )
        }

    @Test
    fun changesBeforeTheFirstPushAreFoldedIntoTheCreate() =
        runTest {
            val t = repo.create(task("Brouillon"))
            repo.update(t.id) { it.copy(title = "Titre final", priority = 1) }
            engine.push()
            assertEquals(1, writes().size)
            assertTrue(writes()[0], writes()[0].contains("\"title\":\"Titre final\"") && writes()[0].contains("\"priority\":1"))
        }

    @Test
    fun photosAreUploadedThenRemovedOneByOne() =
        runTest {
            val t = repo.create(task("Ticket de caisse"))
            engine.sync()
            server.requests.clear()
            val file =
                java.io.File
                    .createTempFile("photo", ".jpg")
                    .apply { writeBytes(byteArrayOf(1, 2, 3)) }
            repo.addPhoto(t.id, file)
            engine.sync()
            assertEquals(listOf("PATCH /api/collections/tasks/records/${t.id} multipart"), writes())
            assertTrue("the local file is gone once sent", !file.exists())
            // The pull brings the server's file name.
            assertEquals(listOf("photo_0.jpg"), db.tasks().get(t.id)!!.photos)

            server.requests.clear()
            repo.removePhoto(t.id, "photo_0.jpg")
            assertTrue(
                db
                    .tasks()
                    .get(t.id)!!
                    .photos
                    .isEmpty(),
            )
            engine.push()
            // Only this photo, never the whole list (a stale list could delete others).
            assertEquals(listOf("PATCH /api/collections/tasks/records/${t.id} {\"photos-\":[\"photo_0.jpg\"]}"), writes())
            // Other edits never carry the photos list.
            server.requests.clear()
            repo.update(t.id) { it.copy(title = "Ticket") }
            engine.push()
            assertTrue(writes().single(), !writes().single().contains("photos"))
        }

    @Test
    fun onlyChangedFieldsAreSentAndConsecutiveUpdatesMerge() =
        runTest {
            val t = repo.create(task("Courses"))
            engine.sync()
            server.requests.clear()
            repo.update(t.id) { it.copy(title = "Courses de Noël") }
            repo.update(t.id) { it.copy(dueDate = "2026-12-23") }
            engine.push()
            assertEquals(
                listOf("PATCH /api/collections/tasks/records/${t.id} {\"title\":\"Courses de Noël\",\"due_date\":\"2026-12-23\"}"),
                writes(),
            )
        }

    @Test
    fun pullIsIncrementalAndKeepsPendingLocalChanges() =
        runTest {
            server.put(
                "tasks",
                buildJsonObject {
                    put("id", "s1")
                    put("project_id", "inbox")
                    put("title", "Depuis le web")
                },
            )
            engine.pull()
            assertEquals("Depuis le web", db.tasks().get("s1")!!.title)
            val cursor = db.sync().cursor("tasks")!!

            // Local edit not pushed yet, server edit meanwhile: the local
            // version is kept until it is pushed.
            repo.update("s1") { it.copy(title = "Modifié sur le téléphone") }
            server.put(
                "tasks",
                buildJsonObject {
                    put("id", "s1")
                    put("project_id", "inbox")
                    put("title", "Modifié sur le web")
                },
            )
            server.requests.clear()
            engine.pull()
            assertTrue(server.requests.any { it.contains("updated_at >= \"$cursor\"") })
            assertEquals("Modifié sur le téléphone", db.tasks().get("s1")!!.title)

            // Push then pull: last write (the phone's) wins on the server.
            engine.sync()
            assertEquals("Modifié sur le téléphone", server.records["tasks"]!!["s1"]!!["title"]!!.jsonPrimitive.content)
        }

    @Test
    fun recurringTaskCompletedOfflineAdvancesAndReplaysTheCompletion() =
        runTest {
            val parent = repo.create(task("Sortir les poubelles") { copy(dueDate = "2026-12-21", rrule = "FREQ=WEEKLY;BYDAY=MO") })
            val child = repo.create(task("Tri") { copy(parentId = parent.id, status = "done") })
            engine.sync()
            server.offline = true

            repo.toggleComplete(parent.id)
            val local = db.tasks().get(parent.id)!!
            assertEquals("2026-12-28", local.dueDate)
            assertEquals("open", local.status)
            assertEquals("open", db.tasks().get(child.id)!!.status)

            server.offline = false
            engine.push()
            assertEquals(1, server.completions.size)
            val c = server.completions[0]
            assertEquals(parent.id, c["task_id"]!!.jsonPrimitive.content)
            assertEquals("2026-12-21", c["occurrence_date"]!!.jsonPrimitive.content)
            assertTrue(c["device_id"]!!.jsonPrimitive.content.isNotEmpty())
        }

    @Test
    fun oneOffTaskCompletedLocallyIsDone() =
        runTest {
            val t = repo.create(task("Payer"))
            repo.toggleComplete(t.id)
            assertEquals("done", db.tasks().get(t.id)!!.status)
        }

    @Test
    fun rejectedChangesAreDroppedAndDoNotBlockTheQueue() =
        runTest {
            val bad = repo.create(task("Refusée"))
            val good = repo.create(task("Acceptée"))
            server.failNextWrite[bad.id] = 400 // e.g. project no longer shared
            server.records["tasks"] = mutableMapOf()
            server.records["tasks"]!![bad.id] = buildJsonObject { put("id", JsonPrimitive(bad.id)) } // make create fall back to PATCH
            engine.push()
            assertEquals(0, db.sync().pending().size)
            assertTrue(good.id in server.records["tasks"]!!)
        }

    @Test
    fun updateOfARecordGoneOnTheServerIsDropped() =
        runTest {
            server.put(
                "tasks",
                buildJsonObject {
                    put("id", "gone")
                    put("project_id", "inbox")
                    put("title", "x")
                },
            )
            engine.pull()
            server.records["tasks"]!!.remove("gone")
            repo.update("gone") { it.copy(title = "y") }
            assertEquals(SyncResult.OK, engine.sync())
            assertEquals(0, db.sync().pending().size)
        }

    @Test
    fun softDeleteIncludesSubtasks() =
        runTest {
            val parent = repo.create(task("Parent"))
            val child = repo.create(task("Enfant") { copy(parentId = parent.id) })
            engine.sync()
            repo.delete(parent.id)
            engine.push()
            assertTrue(
                server.records["tasks"]!![parent.id]!!["deleted_at"]!!
                    .jsonPrimitive.content
                    .isNotEmpty(),
            )
            assertTrue(
                server.records["tasks"]!![child.id]!!["deleted_at"]!!
                    .jsonPrimitive.content
                    .isNotEmpty(),
            )
        }
}
