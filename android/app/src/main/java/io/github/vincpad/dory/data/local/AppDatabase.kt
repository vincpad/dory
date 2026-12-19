package io.github.vincpad.dory.data.local

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        SpaceEntity::class, ProjectEntity::class, ProjectMemberEntity::class, TaskEntity::class,
        LabelEntity::class, TaskLabelEntity::class, ReminderEntity::class, CompletionEntity::class,
        SettingsEntity::class, UserEntity::class, PendingChange::class, SyncCursor::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao

    abstract fun refs(): ReferenceDao

    abstract fun sync(): SyncDao

    companion object {
        const val NAME = "dory.db"
    }
}
