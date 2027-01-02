package io.github.vincpad.farouk.data.repo

import androidx.room.withTransaction
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.PendingChange
import io.github.vincpad.farouk.data.local.ReminderEntity
import io.github.vincpad.farouk.data.local.TaskEntity
import io.github.vincpad.farouk.data.local.TaskLabelEntity
import io.github.vincpad.farouk.data.remote.Draft
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.domain.FractionalIndex
import io.github.vincpad.farouk.domain.Recurrence
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID

/**
 * Local-first writes: Room first (the UI updates at once, offline included),
 * then the outbox, then a sync request.
 */
class TaskRepository(
    private val db: AppDatabase,
    private val session: SessionStore,
    private val clock: Clock,
    private val requestSync: () -> Unit,
) {
    private val json = Json { encodeDefaults = true }
    private val tasks = db.tasks()
    private val outbox = db.sync()

    fun observeTasks() = tasks.observeAll()

    fun observeTask(id: String) = tasks.observe(id)

    /** Open tasks per due day (dots of the date panel's calendar). */
    fun observeDueCounts(): Flow<Map<LocalDate, Int>> =
        tasks.observeAll().map { all ->
            all
                .filter { it.deletedAt.isEmpty() && it.status != "done" && it.dueDate.isNotEmpty() }
                .groupingBy { LocalDate.parse(it.dueDate) }
                .eachCount()
        }

    /** Photo prepared in the app's files: sent by the next sync (op photo_add). */
    suspend fun addPhoto(
        taskId: String,
        file: java.io.File,
    ) {
        enqueue("tasks", taskId, "photo_add", buildJsonObject { put("path", file.absolutePath) })
        requestSync()
    }

    /** Removes a server photo ("photos-": only this one, whatever the local list). */
    suspend fun removePhoto(
        taskId: String,
        name: String,
    ) {
        db.withTransaction {
            val task = tasks.get(taskId) ?: return@withTransaction
            tasks.upsert(task.copy(photos = task.photos - name))
            enqueue("tasks", taskId, "update", buildJsonObject { put("photos-", JsonArray(listOf(JsonPrimitive(name)))) })
        }
        requestSync()
    }

    /** A photo not sent yet: dropped from the queue, file deleted. */
    suspend fun removePendingPhoto(change: PendingChange) {
        outbox.delete(change.seq)
        Json
            .parseToJsonElement(change.payload)
            .jsonObject["path"]
            ?.jsonPrimitive
            ?.content
            ?.let { java.io.File(it).delete() }
    }

    fun observePendingPhotos(taskId: String) = outbox.observePendingPhotos(taskId)

    // --- Trash -------------------------------------------------------------------

    fun observeDeleted() = tasks.observeDeleted()

    /** Back from the trash, with the subtasks deleted with it (and its parent if still deleted). */
    suspend fun restore(item: io.github.vincpad.farouk.domain.TrashItem) {
        for (t in item.restoreSet) update(t.id) { it.copy(deletedAt = "") }
    }

    /** Local purge once the server emptied the trash. */
    suspend fun purgeDeleted() = tasks.purgeDeleted()

    // --- Selection (bulk actions) -------------------------------------------------

    /** One date (time, repetition) for every selected task; no date clears them. */
    suspend fun bulkSetDue(
        ids: List<String>,
        due: io.github.vincpad.farouk.domain.Due,
    ) {
        for (id in ids) {
            update(id) {
                it.copy(
                    dueDate = due.date?.toString().orEmpty(),
                    dueTime = if (due.date == null) "" else due.time,
                    rrule = if (due.date == null) "" else due.rrule,
                )
            }
        }
    }

    /** Top-level tasks go to [projectId], after its tasks; their subtasks follow. */
    suspend fun bulkMove(
        ids: List<String>,
        projectId: String,
    ): Int {
        val moving =
            io.github.vincpad.farouk.domain.BulkPlan
                .movable(ids.mapNotNull { tasks.get(it) })
        val last = tasks.siblings(projectId, "").maxOfOrNull { it.position }
        val keys = if (moving.isEmpty()) emptyList() else FractionalIndex.keysBetween(last, null, moving.size)
        moving.forEachIndexed { i, task ->
            update(task.id) { it.copy(projectId = projectId, position = keys[i]) }
            for (child in tasks.children(task.id)) update(child.id) { it.copy(projectId = projectId) }
        }
        return moving.size
    }

    /**
     * Groups the selection under [parentId], or under a new task titled
     * [newTitle] in the first selected task's project. Returns the tasks left
     * in place (they already have subtasks).
     */
    suspend fun groupUnder(
        ids: List<String>,
        parentId: String,
        newTitle: String,
    ): List<TaskEntity> {
        val selected = ids.mapNotNull { tasks.get(it) }
        val parent =
            tasks.get(parentId)
                ?: create(TaskEntity(id = "", projectId = selected.firstOrNull()?.projectId ?: defaultInboxId(), title = newTitle.trim()))
        val plan =
            io.github.vincpad.farouk.domain.BulkPlan
                .group(selected, parent, tasks.all())
        for (m in plan.moves) update(m.id) { it.copy(parentId = m.parentId, projectId = m.projectId, position = m.position) }
        return plan.blocked
    }

    /** Drag and drop: new parent ("" = top level) and a position between two siblings. */
    suspend fun moveTo(
        id: String,
        parentId: String,
        before: String?,
        after: String?,
    ) = update(id) { it.copy(parentId = parentId, position = FractionalIndex.keyBetween(before, after)) }

    /** Creates a task at the end of its siblings. */
    suspend fun create(draft: TaskEntity): TaskEntity {
        val siblings = tasks.siblings(draft.projectId, draft.parentId)
        val task =
            draft.copy(
                id = draft.id.ifEmpty { UUID.randomUUID().toString() },
                position = draft.position.ifEmpty { FractionalIndex.keyAfterLast(siblings.map { it.position }) },
                createdAt = draft.createdAt.ifEmpty { pbNow() },
            )
        db.withTransaction {
            tasks.upsert(task)
            val body = json.encodeToJsonElement(TaskEntity.serializer(), task).jsonObject
            enqueue("tasks", task.id, "create", JsonObject(body - SERVER_FIELDS))
        }
        requestSync()
        return task
    }

    /** Applies [change] locally and queues only the fields that changed. */
    suspend fun update(
        id: String,
        change: (TaskEntity) -> TaskEntity,
    ) {
        db.withTransaction {
            val before = tasks.get(id) ?: return@withTransaction
            val after = change(before)
            if (after == before) return@withTransaction
            tasks.upsert(after)
            queueDiff(before, after)
        }
        requestSync()
    }

    /**
     * Completes (or reopens) a task. A recurring task moves to its next
     * occurrence computed locally (lib-recur, same rules as the server) and
     * its subtasks are unchecked; the server replays the completion
     * (idempotent) and stays authoritative.
     */
    suspend fun toggleComplete(id: String) {
        db.withTransaction {
            val task = tasks.get(id) ?: return@withTransaction
            if (task.status == "done") {
                val reopened = task.copy(status = "open", completedAt = "")
                tasks.upsert(reopened)
                queueDiff(task, reopened)
                return@withTransaction
            }
            val today = LocalDate.now(clock.withZone(zone(task)))
            val occurrence = task.dueDate.ifEmpty { today.toString() }
            val next =
                if (task.rrule.isNotEmpty() && task.dueDate.isNotEmpty()) {
                    Recurrence.next(task.rrule, task.recurrenceMode, task.catchUp, LocalDate.parse(task.dueDate), today, today)
                } else {
                    null
                }
            if (next == null || next.ended) {
                tasks.upsert(task.copy(status = "done", completedAt = pbNow()))
            } else {
                tasks.upsert(task.copy(dueDate = next.nextDueDate.toString(), rrule = next.rrule))
                for (child in tasks.children(task.id).filter { it.status == "done" }) {
                    tasks.upsert(child.copy(status = "open", completedAt = ""))
                }
            }
            enqueue(
                "tasks",
                task.id,
                "complete",
                buildJsonObject {
                    put("occurrence_date", occurrence)
                    put("device_id", session.deviceId())
                },
            )
        }
        requestSync()
    }

    /**
     * Saves a reviewed natural-language draft: the task, its subtasks, the
     * user's reminders and labels.
     */
    suspend fun createFromDraft(
        draft: Draft,
        rawText: String,
    ): TaskEntity {
        val me = session.cached.userId
        val task =
            create(
                TaskEntity(
                    id = "",
                    projectId = draft.projectId.ifEmpty { defaultInboxId() },
                    title = draft.title,
                    priority = draft.priority,
                    dueDate = draft.dueDate,
                    dueTime = if (draft.dueDate.isEmpty()) "" else draft.dueTime,
                    rrule = draft.rrule,
                    recurrenceMode = draft.recurrenceMode.ifEmpty { Recurrence.MODE_FIXED },
                    rawInput = rawText,
                ),
            )
        for (sub in draft.subtasks) {
            create(TaskEntity(id = "", projectId = task.projectId, parentId = task.id, title = sub.title, dueDate = sub.dueDate))
        }
        for (r in draft.reminders) {
            val reminder = ReminderEntity(id = UUID.randomUUID().toString(), taskId = task.id, userId = me, offsetMinutes = r.offsetMinutes)
            db.withTransaction {
                db.refs().upsertReminder(reminder)
                enqueue("reminders", reminder.id, "create", record(ReminderEntity.serializer(), reminder))
            }
        }
        for (l in draft.labels) {
            val link = TaskLabelEntity(id = UUID.randomUUID().toString(), taskId = task.id, labelId = l.id, userId = me)
            db.withTransaction {
                db.refs().upsertTaskLabels(listOf(link))
                enqueue("task_labels", link.id, "create", record(TaskLabelEntity.serializer(), link))
            }
        }
        requestSync()
        return task
    }

    /** Parse impossible (offline, provider down): keep the raw sentence. */
    suspend fun createToParse(text: String): TaskEntity =
        create(TaskEntity(id = "", projectId = defaultInboxId(), title = text, rawInput = text, status = "to_parse"))

    /** Inbox of the user's default space. */
    suspend fun defaultInboxId(): String {
        val me = session.cached.userId
        val settings = db.refs().settings()
        val projects = db.refs().projects().associateBy { it.id }
        val mine = db.refs().members().filter { it.userId == me && projects[it.projectId]?.isInbox == true }
        return (mine.firstOrNull { it.spaceId == settings?.defaultSpaceId } ?: mine.firstOrNull())?.projectId.orEmpty()
    }

    private fun <T> record(
        serializer: kotlinx.serialization.KSerializer<T>,
        value: T,
    ): JsonObject = JsonObject(json.encodeToJsonElement(serializer, value).jsonObject - SERVER_FIELDS)

    /** Soft delete, subtasks included (sync-friendly). */
    suspend fun delete(id: String) {
        val stamp = pbNow()
        db.withTransaction {
            val task = tasks.get(id) ?: return@withTransaction
            for (t in tasks.children(id) + task) {
                val deleted = t.copy(deletedAt = stamp)
                tasks.upsert(deleted)
                queueDiff(t, deleted)
            }
        }
        requestSync()
    }

    /** Moves a task between two siblings (manual order). */
    suspend fun move(
        id: String,
        before: String?,
        after: String?,
    ) = update(id) { it.copy(position = FractionalIndex.keyBetween(before, after)) }

    private suspend fun queueDiff(
        before: TaskEntity,
        after: TaskEntity,
    ) {
        val a = json.encodeToJsonElement(TaskEntity.serializer(), before).jsonObject
        val b = json.encodeToJsonElement(TaskEntity.serializer(), after).jsonObject
        val changed = JsonObject(b.filter { (k, v) -> a[k] != v && k !in SERVER_FIELDS && k != "id" })
        if (changed.isEmpty()) return
        // Not sent yet: fold the change into the pending create.
        outbox.pendingCreate(after.id)?.let { create ->
            val merged = Json.parseToJsonElement(create.payload).jsonObject + changed
            outbox.updatePayload(create.seq, JsonObject(merged).toString())
            return
        }
        // Merge consecutive updates of the same record into one request.
        val last = outbox.lastUpdate(after.id)
        val newest = outbox.pending().lastOrNull()
        if (last != null && newest?.seq == last.seq) {
            val merged = Json.parseToJsonElement(last.payload).jsonObject + changed
            outbox.updatePayload(last.seq, JsonObject(merged).toString())
        } else {
            enqueue("tasks", after.id, "update", changed)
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

    private fun zone(task: TaskEntity): ZoneId = runCatching { ZoneId.of(task.timezone) }.getOrDefault(ZoneId.of("Europe/Paris"))

    /** PocketBase datetime format. */
    private fun pbNow(): String = PB_FORMAT.format(Instant.now(clock))

    companion object {
        /**
         * Never sent in JSON writes: managed by the server, or (photos) only
         * through photo_add and "photos-", so a stale list cannot delete a
         * photo added elsewhere.
         */
        val SERVER_FIELDS = setOf("created_at", "updated_at", "photos")
        val PB_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS'Z'").withZone(ZoneId.of("UTC"))
    }
}
