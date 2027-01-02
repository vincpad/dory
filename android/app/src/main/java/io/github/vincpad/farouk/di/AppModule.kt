package io.github.vincpad.farouk.di

import android.content.Context
import androidx.room.Room
import androidx.work.WorkManager
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.repo.ProjectRepository
import io.github.vincpad.farouk.data.repo.TaskRepository
import io.github.vincpad.farouk.data.sync.SyncEngine
import io.github.vincpad.farouk.data.sync.SyncScheduler
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.HttpTimeout
import java.time.Clock
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object AppModule {
    @Provides @Singleton
    fun database(
        @ApplicationContext context: Context,
    ): AppDatabase =
        Room
            .databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .addMigrations(AppDatabase.MIGRATION_1_2)
            .build()

    @Provides @Singleton
    fun clock(): Clock = Clock.systemDefaultZone()

    @Provides
    fun workManager(
        @ApplicationContext context: Context,
    ): WorkManager = WorkManager.getInstance(context)

    @Provides @Singleton
    fun httpClient(): HttpClient =
        HttpClient(OkHttp) {
            install(HttpTimeout) {
                requestTimeoutMillis = 30_000
                connectTimeoutMillis = 10_000
            }
            expectSuccess = false
        }

    @Provides @Singleton
    fun pocketBase(
        http: HttpClient,
        session: SessionStore,
    ): PocketBase = PocketBase(http, { session.cached.serverUrl }, { session.cached.token })

    @Provides @Singleton
    fun syncEngine(
        db: AppDatabase,
        api: PocketBase,
    ): SyncEngine = SyncEngine(db, api)

    @Provides @Singleton
    fun taskRepository(
        db: AppDatabase,
        session: SessionStore,
        clock: Clock,
        scheduler: SyncScheduler,
    ): TaskRepository = TaskRepository(db, session, clock) { scheduler.syncNow() }

    @Provides
    @Singleton
    fun projectRepository(
        db: AppDatabase,
        session: SessionStore,
        clock: Clock,
        scheduler: SyncScheduler,
    ): ProjectRepository = ProjectRepository(db, session, clock) { scheduler.syncNow() }
}
