package io.github.vincpad.farouk.data.sync

import androidx.room.withTransaction
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.CompletionEntity
import io.github.vincpad.farouk.data.local.LabelEntity
import io.github.vincpad.farouk.data.local.PendingChange
import io.github.vincpad.farouk.data.local.ProjectEntity
import io.github.vincpad.farouk.data.local.ProjectMemberEntity
import io.github.vincpad.farouk.data.local.ReminderEntity
import io.github.vincpad.farouk.data.local.SettingsEntity
import io.github.vincpad.farouk.data.local.SpaceEntity
import io.github.vincpad.farouk.data.local.SyncCursor
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.local.TaskLabelEntity
import io.github.vincpad.farouk.data.local.UserEntity
import io.github.vincpad.farouk.data.remote.ApiException
import io.github.vincpad.farouk.data.remote.PocketBase
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.File

/** Outcome of a sync run. */
enum class SyncResult { OK, OFFLINE, UNAUTHORIZED, RETRY }

/**
 * Local-first synchronisation (docs/decisions/0006-android.md):
 * 1. push: replay the outbox in order (creates, changed fields only, server
 *    completions); the server merges field by field, last write wins;
 * 2. pull: per collection, every record updated since the last cursor
 *    (soft-deleted ones included), except records that still have local
 *    changes waiting.
 */
class SyncEngine(
    private val db: AppDatabase,
    private val api: PocketBase,
) {
    private class Spec<T>(
        val name: String,
        val serializer: KSerializer<T>,
        val id: (T) -> String,
        val updatedAt: (T) -> String,
        val upsert: suspend (List<T>) -> Unit,
    )

    private val refs = db.refs()

    // Parents before children, so foreign references exist when shown.
    private val specs: List<Spec<*>> =
        listOf(
            Spec("spaces", SpaceEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertSpaces(it) },
            Spec("projects", ProjectEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertProjects(it) },
            Spec("project_members", ProjectMemberEntity.serializer(), { it.id }, { it.updatedAt }) { members ->
                // A project created here had a local owner row until the server's arrived.
                for (m in members) refs.deleteOtherMemberships(m.projectId, m.userId, m.id)
                refs.upsertMembers(members)
            },
            Spec("tasks", TaskEntity.serializer(), { it.id }, { it.updatedAt }) { db.tasks().upsertAll(it) },
            Spec("labels", LabelEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertLabels(it) },
            Spec("task_labels", TaskLabelEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertTaskLabels(it) },
            Spec("reminders", ReminderEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertReminders(it) },
            Spec("completions", CompletionEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertCompletions(it) },
            Spec("settings", SettingsEntity.serializer(), { it.id }, { it.updatedAt }) { refs.upsertSettings(it) },
        )

    suspend fun sync(): SyncResult =
        try {
            push()
            pull()
            SyncResult.OK
        } catch (e: ApiException) {
            when {
                e.unreachable -> SyncResult.OFFLINE
                e.unauthorized -> SyncResult.UNAUTHORIZED
                else -> SyncResult.RETRY
            }
        }

    /** Replays pending changes; stops at the first transient failure. */
    suspend fun push() {
        val sync = db.sync()
        for (change in sync.pending()) {
            try {
                send(change)
                sync.delete(change.seq)
            } catch (e: ApiException) {
                if (e.rejected) {
                    // Invalid or forbidden for the server: replaying it would
                    // block every later change. The next pull restores the
                    // server's version.
                    sync.delete(change.seq)
                } else {
                    sync.countAttempt(change.seq)
                    throw e
                }
            }
        }
    }

    private suspend fun send(change: PendingChange) {
        val payload = api.json.parseToJsonElement(change.payload).jsonObject
        when (change.op) {
            "create" ->
                try {
                    api.create(change.collection, payload)
                } catch (e: ApiException) {
                    // Already created (response lost before an app restart).
                    if (e.status != 400) throw e
                    api.update(change.collection, change.recordId, JsonObject(payload - "id"))
                }
            "update" ->
                try {
                    api.update(change.collection, change.recordId, payload)
                } catch (e: ApiException) {
                    if (!e.notFound) throw e // deleted or no longer shared
                }
            "photo_add" -> {
                // A photo taken here: the file is sent, then forgotten locally.
                val file = File(payload["path"]?.jsonPrimitive?.content.orEmpty())
                if (file.exists()) {
                    try {
                        api.uploadPhoto(change.recordId, file.readBytes(), file.name)
                    } catch (e: ApiException) {
                        if (!e.notFound) throw e // task deleted meanwhile
                    }
                    file.delete()
                }
            }
            "delete" ->
                try {
                    api.delete(change.collection, change.recordId)
                } catch (e: ApiException) {
                    if (!e.notFound) throw e // already gone
                }
            "complete" ->
                api.complete(
                    change.recordId,
                    payload["occurrence_date"]?.jsonPrimitive?.content.orEmpty(),
                    payload["device_id"]?.jsonPrimitive?.content.orEmpty(),
                )
            else -> error("unknown op ${change.op}")
        }
    }

    suspend fun pull() {
        val pendingIds = db.sync().pendingRecordIds().toSet()
        for (spec in specs) pullCollection(spec, pendingIds)
        refs.upsertUsers(api.users().map { api.json.decodeFromJsonElement(UserEntity.serializer(), it) })
    }

    private suspend fun <T> pullCollection(
        spec: Spec<T>,
        pendingIds: Set<String>,
    ) {
        val sync = db.sync()
        var cursor = sync.cursor(spec.name).orEmpty()
        val since = cursor
        var page = 1
        while (true) {
            val result = api.changedSince(spec.name, since, page)
            val records = result.items.map { api.json.decodeFromJsonElement(spec.serializer, it) }
            val fresh = records.filter { spec.id(it) !in pendingIds }
            db.withTransaction {
                if (fresh.isNotEmpty()) spec.upsert(fresh)
                records.maxOfOrNull(spec.updatedAt)?.let { if (it > cursor) cursor = it }
                sync.setCursor(SyncCursor(spec.name, cursor))
            }
            if (records.size < 200) break
            page++
        }
    }
}
