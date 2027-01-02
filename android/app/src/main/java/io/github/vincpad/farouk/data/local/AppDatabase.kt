package io.github.vincpad.farouk.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.serialization.json.Json

@Database(
    entities = [
        SpaceEntity::class, ProjectEntity::class, ProjectMemberEntity::class, TaskEntity::class,
        LabelEntity::class, TaskLabelEntity::class, ReminderEntity::class, CompletionEntity::class,
        SettingsEntity::class, UserEntity::class, PendingChange::class, SyncCursor::class,
    ],
    version = 2,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun tasks(): TaskDao

    abstract fun refs(): ReferenceDao

    abstract fun sync(): SyncDao

    companion object {
        const val NAME = "farouk.db"

        /** v2: task photos; tasks are pulled again to get the existing ones. */
        val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL("ALTER TABLE tasks ADD COLUMN photos TEXT NOT NULL DEFAULT '[]'")
                    db.execSQL("DELETE FROM sync_cursors WHERE collection = 'tasks'")
                }
            }
    }
}

class Converters {
    @TypeConverter
    fun fromList(value: List<String>): String = Json.encodeToString(value)

    @TypeConverter
    fun toList(value: String): List<String> = runCatching { Json.decodeFromString<List<String>>(value) }.getOrDefault(emptyList())
}
