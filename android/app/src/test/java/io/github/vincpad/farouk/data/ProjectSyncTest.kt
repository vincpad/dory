package io.github.vincpad.farouk.data

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.ProjectMemberEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.Session
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.ProjectRepository
import io.github.vincpad.farouk.data.sync.SyncEngine
import io.ktor.client.HttpClient
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

@RunWith(AndroidJUnit4::class)
class ProjectSyncTest {
    private lateinit var db: AppDatabase
    private lateinit var server: FakePocketBase
    private lateinit var engine: SyncEngine
    private lateinit var projects: ProjectRepository
    private val clock = Clock.fixed(Instant.parse("2026-12-19T09:00:00Z"), ZoneId.of("Europe/Paris"))

    @Before
    fun setUp() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<android.content.Context>()
            db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).allowMainThreadQueries().build()
            server = FakePocketBase()
            SessionStore(context).save(Session("http://server", "token", "me", "Moi"))
            val api = PocketBase(HttpClient(server.engine), { "http://server" }, { "token" })
            engine = SyncEngine(db, api)
            projects = ProjectRepository(db, SessionStore(context), clock) {}
        }

    @After
    fun tearDown() = db.close()

    private fun writes() = server.requests.filter { !it.startsWith("GET") }

    @Test
    fun createdOfflineWithItsSpaceThenTheServerOwnerRowReplacesThePlaceholder() =
        runTest {
            val p = projects.create("Vacances", "#4073ff", "perso")
            assertEquals("perso", db.refs().membership(p.id, "me")!!.spaceId)
            // Changed before the first push: folded into the create.
            projects.moveToSpace(p.id, "pro")
            projects.update(p.id, name = "Vacances été")
            engine.push()
            assertEquals(1, writes().size)
            assertTrue(writes()[0], writes()[0].contains("\"space_id\":\"pro\"") && writes()[0].contains("\"name\":\"Vacances été\""))

            // The server created the owner row (its own id) in that space.
            server.put(
                "project_members",
                buildJsonObject {
                    put("id", "server-row")
                    put("project_id", p.id)
                    put("user_id", "me")
                    put("space_id", "pro")
                    put("role", "owner")
                },
            )
            engine.pull()
            val rows = db.refs().members().filter { it.projectId == p.id }
            assertEquals(listOf("server-row"), rows.map { it.id })
        }

    @Test
    fun deleteCascadesLocallyAndLeaveForgetsTheProject() =
        runTest {
            db.refs().upsertProjects(
                listOf(ProjectEntity(id = "mine", ownerId = "me", name = "A"), ProjectEntity(id = "theirs", ownerId = "bob", name = "B")),
            )
            db.refs().upsertMembers(
                listOf(
                    ProjectMemberEntity(id = "m1", projectId = "mine", userId = "me", spaceId = "perso", role = "owner"),
                    ProjectMemberEntity(id = "m2", projectId = "theirs", userId = "me", spaceId = "perso"),
                ),
            )
            db.tasks().upsertAll(
                listOf(TaskEntity(id = "t1", projectId = "mine", title = "x"), TaskEntity(id = "t2", projectId = "theirs", title = "y")),
            )
            server.put("projects", buildJsonObject { put("id", "mine") })
            server.put("project_members", buildJsonObject { put("id", "m2") })

            projects.delete("mine")
            assertTrue(
                db
                    .tasks()
                    .get("t1")!!
                    .deletedAt
                    .isNotEmpty(),
            )
            projects.leave("theirs")
            assertNull(db.refs().project("theirs"))
            assertNull(db.tasks().get("t2"))

            engine.push()
            assertEquals(
                listOf(
                    "PATCH /api/collections/projects/records/mine {\"deleted_at\":\"2026-12-19 09:00:00.000Z\"}",
                    "DELETE /api/collections/project_members/records/m2 ",
                ),
                writes(),
            )
            assertNull(server.records["project_members"]!!["m2"])
            assertEquals(
                "2026-12-19 09:00:00.000Z",
                server.records["projects"]
                    ?.get("mine")
                    ?.get("deleted_at")
                    ?.jsonPrimitive
                    ?.content,
            )
        }
}
