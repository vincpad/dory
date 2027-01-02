package io.github.vincpad.farouk.data.repo

import android.content.Context
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.remote.ApiException
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.remote.Session
import io.github.vincpad.farouk.data.remote.SessionStore
import io.github.vincpad.farouk.data.sync.SyncScheduler
import io.github.vincpad.farouk.push.PushRegistrar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository
    @Inject
    constructor(
        private val api: PocketBase,
        private val session: SessionStore,
        private val db: AppDatabase,
        private val scheduler: SyncScheduler,
        private val workManager: dagger.Lazy<WorkManager>,
        private val devices: DeviceRepository,
        private val push: PushRegistrar,
        @ApplicationContext private val context: Context,
    ) {
        val sessions = session.session

        /** Throws [ApiException] (401: bad credentials, 0: unreachable). */
        suspend fun login(
            server: String,
            email: String,
            password: String,
        ) {
            val url = server.trim().trimEnd('/')
            val auth = api.login(url, email.trim(), password)
            val previous = session.load()
            if (previous.userId.isNotEmpty() && previous.userId != auth.record.id) clearLocalData()
            session.save(Session(url, auth.token, auth.record.id, auth.record.name.ifEmpty { auth.record.email }))
            devices.register()
            scheduler.schedulePeriodic()
            scheduler.syncNow()
        }

        /**
         * Startup: the stored token may have expired or belong to a deleted
         * account; a refused refresh logs out, a network error keeps the
         * session (offline use).
         */
        suspend fun resume() {
            val current = session.load()
            if (!current.loggedIn) return
            try {
                session.updateToken(api.refresh().token)
            } catch (e: ApiException) {
                if (e.unauthorized || e.notFound) session.clearToken()
            }
            devices.register()
            scheduler.schedulePeriodic()
            scheduler.syncNow()
        }

        fun syncNow() = scheduler.syncNow()

        suspend fun logout() {
            // The next account must not receive this one's sharing notifications.
            runCatching { push.unregister(context) }
            workManager.get().cancelAllWork()
            session.clearToken()
            clearLocalData()
        }

        private suspend fun clearLocalData() = withContext(Dispatchers.IO) { db.clearAllTables() }
    }
