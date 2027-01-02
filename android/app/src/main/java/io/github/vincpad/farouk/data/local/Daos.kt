package io.github.vincpad.farouk.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface TaskDao {
    @Query("SELECT * FROM tasks WHERE deleted_at = ''")
    fun observeAll(): Flow<List<TaskEntity>>

    /** The trash: tasks deleted but not purged yet. */
    @Query("SELECT * FROM tasks WHERE deleted_at != ''")
    fun observeDeleted(): Flow<List<TaskEntity>>

    /** After the trash was emptied on the server. */
    @Query("DELETE FROM tasks WHERE deleted_at != ''")
    suspend fun purgeDeleted()

    @Query("SELECT * FROM tasks WHERE deleted_at = ''")
    suspend fun all(): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE id = :id")
    suspend fun get(id: String): TaskEntity?

    @Query("SELECT * FROM tasks WHERE project_id = :projectId AND deleted_at = ''")
    suspend fun inProject(projectId: String): List<TaskEntity>

    @Query("DELETE FROM tasks WHERE project_id = :projectId")
    suspend fun forgetProject(projectId: String)

    @Query("SELECT * FROM tasks WHERE id = :id")
    fun observe(id: String): Flow<TaskEntity?>

    @Query("SELECT * FROM tasks WHERE parent_id = :parentId AND deleted_at = '' ORDER BY position")
    suspend fun children(parentId: String): List<TaskEntity>

    @Query("SELECT * FROM tasks WHERE project_id = :projectId AND parent_id = :parentId AND deleted_at = ''")
    suspend fun siblings(
        projectId: String,
        parentId: String,
    ): List<TaskEntity>

    @Upsert suspend fun upsert(task: TaskEntity)

    @Upsert suspend fun upsertAll(tasks: List<TaskEntity>)
}

@Dao
interface ReferenceDao {
    @Query("SELECT * FROM spaces WHERE deleted_at = '' ORDER BY position")
    fun observeSpaces(): Flow<List<SpaceEntity>>

    @Query("SELECT * FROM projects WHERE deleted_at = ''")
    fun observeProjects(): Flow<List<ProjectEntity>>

    @Query("SELECT * FROM project_members WHERE deleted_at = ''")
    fun observeMembers(): Flow<List<ProjectMemberEntity>>

    @Query("SELECT * FROM users")
    fun observeUsers(): Flow<List<UserEntity>>

    @Query("SELECT * FROM settings LIMIT 1")
    fun observeSettings(): Flow<SettingsEntity?>

    @Query("SELECT * FROM settings LIMIT 1")
    suspend fun settings(): SettingsEntity?

    @Query("SELECT * FROM project_members WHERE deleted_at = ''")
    suspend fun members(): List<ProjectMemberEntity>

    @Query("SELECT * FROM projects WHERE deleted_at = ''")
    suspend fun projects(): List<ProjectEntity>

    @Upsert suspend fun upsertSpaces(items: List<SpaceEntity>)

    @Upsert suspend fun upsertProjects(items: List<ProjectEntity>)

    @Upsert suspend fun upsertMembers(items: List<ProjectMemberEntity>)

    /** The server's row for (project, user) replaces a local placeholder with another id. */
    @Query("DELETE FROM project_members WHERE project_id = :projectId AND user_id = :userId AND id != :keepId")
    suspend fun deleteOtherMemberships(
        projectId: String,
        userId: String,
        keepId: String,
    )

    @Query("SELECT * FROM projects WHERE id = :id")
    suspend fun project(id: String): ProjectEntity?

    @Query("SELECT * FROM project_members WHERE project_id = :projectId AND user_id = :userId AND deleted_at = '' LIMIT 1")
    suspend fun membership(
        projectId: String,
        userId: String,
    ): ProjectMemberEntity?

    /** Leaving a project: nothing of it stays on this device. */
    @Query("DELETE FROM projects WHERE id = :projectId")
    suspend fun forgetProject(projectId: String)

    @Query("DELETE FROM project_members WHERE project_id = :projectId")
    suspend fun forgetMembers(projectId: String)

    @Upsert suspend fun upsertLabels(items: List<LabelEntity>)

    @Upsert suspend fun upsertTaskLabels(items: List<TaskLabelEntity>)

    @Upsert suspend fun upsertReminders(items: List<ReminderEntity>)

    @Upsert suspend fun upsertReminder(item: ReminderEntity)

    @Query("SELECT * FROM reminders WHERE deleted_at = ''")
    fun observeReminders(): Flow<List<ReminderEntity>>

    @Query("SELECT * FROM reminders WHERE deleted_at = ''")
    suspend fun reminders(): List<ReminderEntity>

    @Query("SELECT * FROM spaces WHERE deleted_at = '' ORDER BY position")
    suspend fun spaces(): List<SpaceEntity>

    @Upsert suspend fun upsertCompletions(items: List<CompletionEntity>)

    @Upsert suspend fun upsertSettings(items: List<SettingsEntity>)

    @Upsert suspend fun upsertUsers(items: List<UserEntity>)
}

@Dao
interface SyncDao {
    @Insert suspend fun insert(change: PendingChange): Long

    /** Photos taken here and not sent yet (op photo_add, payload {"path": …}). */
    @Query("SELECT * FROM pending_changes WHERE record_id = :taskId AND op = 'photo_add' ORDER BY seq")
    fun observePendingPhotos(taskId: String): Flow<List<PendingChange>>

    @Query("SELECT * FROM pending_changes ORDER BY seq")
    suspend fun pending(): List<PendingChange>

    @Query("SELECT * FROM pending_changes WHERE record_id = :recordId AND op = 'update' ORDER BY seq DESC LIMIT 1")
    suspend fun lastUpdate(recordId: String): PendingChange?

    @Query("SELECT * FROM pending_changes WHERE record_id = :recordId AND op = 'create' LIMIT 1")
    suspend fun pendingCreate(recordId: String): PendingChange?

    @Query("UPDATE pending_changes SET payload = :payload WHERE seq = :seq")
    suspend fun updatePayload(
        seq: Long,
        payload: String,
    )

    @Query("UPDATE pending_changes SET attempts = attempts + 1 WHERE seq = :seq")
    suspend fun countAttempt(seq: Long)

    @Query("DELETE FROM pending_changes WHERE seq = :seq")
    suspend fun delete(seq: Long)

    @Query("SELECT COUNT(*) FROM pending_changes")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT DISTINCT record_id FROM pending_changes")
    suspend fun pendingRecordIds(): List<String>

    @Query("SELECT cursor FROM sync_cursors WHERE collection = :collection")
    suspend fun cursor(collection: String): String?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCursor(cursor: SyncCursor)
}
