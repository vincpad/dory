package io.github.vincpad.farouk.data.repo

import androidx.room.withTransaction
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.PendingChange
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.ProjectMemberEntity
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.domain.FractionalIndex
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Instant
import java.util.UUID

/**
 * Projects, local-first like tasks (Room, outbox, sync). Sharing is done
 * from the web (invitation by e-mail needs the server).
 */
class ProjectRepository(
    private val db: AppDatabase,
    private val session: SessionStore,
    private val clock: Clock,
    private val requestSync: () -> Unit,
) {
    private val refs = db.refs()
    private val outbox = db.sync()

    /**
     * Creates a project filed in [spaceId]. The owner membership is created
     * by the server (create request's space_id); a local placeholder shows
     * the project at once and is replaced by the server's row on pull.
     */
    suspend fun create(
        name: String,
        color: String,
        spaceId: String,
    ): ProjectEntity {
        val me = session.load().userId
        val project =
            db.withTransaction {
                val mine =
                    refs
                        .members()
                        .filter { it.userId == me && it.spaceId == spaceId }
                        .map { it.projectId }
                        .toSet()
                val siblings = refs.projects().filter { it.id in mine }.sortedBy { it.position }
                val project =
                    ProjectEntity(
                        id = UUID.randomUUID().toString(),
                        ownerId = me,
                        name = name.trim(),
                        color = color,
                        position = FractionalIndex.keyBetween(siblings.lastOrNull()?.position, null),
                    )
                refs.upsertProjects(listOf(project))
                refs.upsertMembers(
                    listOf(
                        ProjectMemberEntity(
                            id = UUID.randomUUID().toString(),
                            projectId = project.id,
                            userId = me,
                            spaceId = spaceId,
                            role = "owner",
                        ),
                    ),
                )
                enqueue(
                    "projects",
                    project.id,
                    "create",
                    buildJsonObject {
                        put("id", project.id)
                        put("owner_id", me)
                        put("name", project.name)
                        put("color", color)
                        put("position", project.position)
                        put("space_id", spaceId)
                    },
                )
                project
            }
        requestSync()
        return project
    }

    /** Name and colour (any member), archive (owner: the server refuses others). */
    suspend fun update(
        id: String,
        name: String? = null,
        color: String? = null,
        archived: Boolean? = null,
    ) {
        db.withTransaction {
            val before = refs.project(id) ?: return@withTransaction
            val after =
                before.copy(
                    name = name?.trim() ?: before.name,
                    color = color ?: before.color,
                    archived = archived ?: before.archived,
                )
            if (after == before) return@withTransaction
            refs.upsertProjects(listOf(after))
            queue(
                "projects",
                id,
                buildJsonObject {
                    if (after.name != before.name) put("name", after.name)
                    if (after.color != before.color) put("color", after.color)
                    if (after.archived != before.archived) put("archived", after.archived)
                },
            )
        }
        requestSync()
    }

    /** Files the project in another of my spaces (my membership row only). */
    suspend fun moveToSpace(
        projectId: String,
        spaceId: String,
    ) {
        val me = session.load().userId
        db.withTransaction {
            val mine = refs.membership(projectId, me) ?: return@withTransaction
            if (mine.spaceId == spaceId) return@withTransaction
            refs.upsertMembers(listOf(mine.copy(spaceId = spaceId)))
            // Project not sent yet: the create carries the space.
            val create = outbox.pendingCreate(projectId)
            if (create != null && create.collection == "projects") {
                val merged = Json.parseToJsonElement(create.payload).jsonObject + ("space_id" to JsonPrimitive(spaceId))
                outbox.updatePayload(create.seq, JsonObject(merged).toString())
            } else {
                queue("project_members", mine.id, buildJsonObject { put("space_id", spaceId) })
            }
        }
        requestSync()
    }

    /** Owner: deletes the project and its tasks (soft delete, like the server). */
    suspend fun delete(projectId: String) {
        val stamp = TaskRepository.PB_FORMAT.format(Instant.now(clock))
        db.withTransaction {
            val project = refs.project(projectId) ?: return@withTransaction
            refs.upsertProjects(listOf(project.copy(deletedAt = stamp)))
            db.tasks().upsertAll(db.tasks().inProject(projectId).map { it.copy(deletedAt = stamp) })
            queue("projects", projectId, buildJsonObject { put("deleted_at", stamp) })
        }
        requestSync()
    }

    /** Member: leaves the shared project; nothing of it stays here. */
    suspend fun leave(projectId: String) {
        val me = session.load().userId
        db.withTransaction {
            val mine = refs.membership(projectId, me) ?: return@withTransaction
            enqueue("project_members", mine.id, "delete", JsonObject(emptyMap()))
            db.tasks().forgetProject(projectId)
            refs.forgetMembers(projectId)
            refs.forgetProject(projectId)
        }
        requestSync()
    }

    /** An update, folded into a pending create of the same record when there is one. */
    private suspend fun queue(
        collection: String,
        id: String,
        changed: JsonObject,
    ) {
        if (changed.isEmpty()) return
        val create = outbox.pendingCreate(id)
        if (create != null && create.collection == collection) {
            val merged = Json.parseToJsonElement(create.payload).jsonObject + changed
            outbox.updatePayload(create.seq, JsonObject(merged).toString())
        } else {
            enqueue(collection, id, "update", changed)
        }
    }

    private suspend fun enqueue(
        collection: String,
        id: String,
        op: String,
        payload: JsonObject,
    ) {
        outbox.insert(PendingChange(collection = collection, recordId = id, op = op, payload = payload.toString()))
    }
}
