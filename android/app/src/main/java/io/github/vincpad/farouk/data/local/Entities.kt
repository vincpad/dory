package io.github.vincpad.farouk.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

// Local copies of the server collections (server/migrations). Each entity is
// both a Room row and the PocketBase JSON record (same snake_case names), so
// pulled records are stored as is. Dates are local calendar strings
// (YYYY-MM-DD, HH:MM); timestamps are PocketBase strings ("2026-12-19
// 10:00:00.000Z") compared as text, which sorts chronologically.

@Serializable
@Entity(tableName = "spaces")
data class SpaceEntity(
    @PrimaryKey val id: String,
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    val name: String = "",
    val color: String = "",
    val position: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey val id: String,
    @SerialName("owner_id") @ColumnInfo(name = "owner_id") val ownerId: String = "",
    val name: String = "",
    val color: String = "",
    @SerialName("is_inbox") @ColumnInfo(name = "is_inbox") val isInbox: Boolean = false,
    val position: String = "",
    val archived: Boolean = false,
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "project_members", indices = [Index("project_id"), Index("user_id")])
data class ProjectMemberEntity(
    @PrimaryKey val id: String,
    @SerialName("project_id") @ColumnInfo(name = "project_id") val projectId: String = "",
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    @SerialName("space_id") @ColumnInfo(name = "space_id") val spaceId: String = "",
    val role: String = "member",
    val position: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "tasks", indices = [Index("project_id"), Index("parent_id"), Index("due_date")])
data class TaskEntity(
    @PrimaryKey val id: String,
    @SerialName("project_id") @ColumnInfo(name = "project_id") val projectId: String = "",
    @SerialName("assignee_id") @ColumnInfo(name = "assignee_id") val assigneeId: String = "",
    @SerialName("parent_id") @ColumnInfo(name = "parent_id") val parentId: String = "",
    val title: String = "",
    val description: String = "",
    val priority: Int = 4,
    @SerialName("due_date") @ColumnInfo(name = "due_date") val dueDate: String = "",
    @SerialName("due_time") @ColumnInfo(name = "due_time") val dueTime: String = "",
    val timezone: String = "Europe/Paris",
    val rrule: String = "",
    @SerialName("recurrence_mode") @ColumnInfo(name = "recurrence_mode") val recurrenceMode: String = "fixed",
    val status: String = "open",
    @SerialName("raw_input") @ColumnInfo(name = "raw_input") val rawInput: String = "",
    val position: String = "",
    @SerialName("completed_at") @ColumnInfo(name = "completed_at") val completedAt: String = "",
    @SerialName("catch_up") @ColumnInfo(name = "catch_up") val catchUp: Boolean = false,
    /** Photo file names on the server (protected files). */
    val photos: List<String> = emptyList(),
    @SerialName("created_at") @ColumnInfo(name = "created_at") val createdAt: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "labels")
data class LabelEntity(
    @PrimaryKey val id: String,
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    val name: String = "",
    val color: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "task_labels", indices = [Index("task_id")])
data class TaskLabelEntity(
    @PrimaryKey val id: String,
    @SerialName("task_id") @ColumnInfo(name = "task_id") val taskId: String = "",
    @SerialName("label_id") @ColumnInfo(name = "label_id") val labelId: String = "",
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "reminders", indices = [Index("task_id")])
data class ReminderEntity(
    @PrimaryKey val id: String,
    @SerialName("task_id") @ColumnInfo(name = "task_id") val taskId: String = "",
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    val type: String = "offset",
    @SerialName("offset_minutes") @ColumnInfo(name = "offset_minutes") val offsetMinutes: Int = 0,
    @SerialName("remind_at") @ColumnInfo(name = "remind_at") val remindAt: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "completions", indices = [Index("task_id")])
data class CompletionEntity(
    @PrimaryKey val id: String,
    @SerialName("task_id") @ColumnInfo(name = "task_id") val taskId: String = "",
    @SerialName("occurrence_date") @ColumnInfo(name = "occurrence_date") val occurrenceDate: String = "",
    @SerialName("completed_at") @ColumnInfo(name = "completed_at") val completedAt: String = "",
    @SerialName("completed_by") @ColumnInfo(name = "completed_by") val completedBy: String = "",
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "settings")
data class SettingsEntity(
    @PrimaryKey val id: String,
    @SerialName("user_id") @ColumnInfo(name = "user_id") val userId: String = "",
    @SerialName("default_space_id") @ColumnInfo(name = "default_space_id") val defaultSpaceId: String = "",
    @SerialName("default_reminder_enabled") @ColumnInfo(name = "default_reminder_enabled") val defaultReminderEnabled: Boolean = false,
    @SerialName("default_reminder_minutes") @ColumnInfo(name = "default_reminder_minutes") val defaultReminderMinutes: Int = 15,
    @SerialName("updated_at") @ColumnInfo(name = "updated_at") val updatedAt: String = "",
    @SerialName("deleted_at") @ColumnInfo(name = "deleted_at") val deletedAt: String = "",
)

@Serializable
@Entity(tableName = "users")
data class UserEntity(
    @PrimaryKey val id: String,
    val name: String = "",
    val updated: String = "",
)

/**
 * Outbox: local changes not yet accepted by the server, replayed in order.
 * op = create (full record), update (changed fields only, merged), delete,
 * complete ({occurrence_date, device_id} for POST /api/tasks/{id}/complete).
 */
@Entity(tableName = "pending_changes", indices = [Index("record_id")])
data class PendingChange(
    @PrimaryKey(autoGenerate = true) val seq: Long = 0,
    val collection: String,
    @ColumnInfo(name = "record_id") val recordId: String,
    val op: String,
    /** JSON object. */
    val payload: String,
    val attempts: Int = 0,
)

/** Last updated_at pulled per collection. */
@Entity(tableName = "sync_cursors")
data class SyncCursor(
    @PrimaryKey val collection: String,
    val cursor: String,
)
