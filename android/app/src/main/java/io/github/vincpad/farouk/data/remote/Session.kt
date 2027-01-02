package io.github.vincpad.farouk.data.remote

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

private val Context.sessionStore: DataStore<Preferences> by preferencesDataStore(name = "session")

data class Session(
    val serverUrl: String,
    val token: String,
    val userId: String,
    val userName: String,
) {
    val loggedIn get() = token.isNotEmpty() && serverUrl.isNotEmpty()
}

/** Server URL, auth token and device id, kept on the device (DataStore). */
@Singleton
class SessionStore
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
    ) {
        private object Keys {
            val url = stringPreferencesKey("server_url")
            val token = stringPreferencesKey("token")
            val userId = stringPreferencesKey("user_id")
            val userName = stringPreferencesKey("user_name")
            val deviceId = stringPreferencesKey("device_id")
            val spaceFilter = stringPreferencesKey("space_filter")
            val deviceUser = stringPreferencesKey("device_registered_for")
        }

        /** Last known session, for the HTTP client (read on every request). */
        @Volatile var cached: Session = Session("", "", "", "")
            private set

        /** Loads [cached]; call once at startup before any request. */
        suspend fun load(): Session = current().also { cached = it }

        val session: Flow<Session> =
            context.sessionStore.data.map {
                Session(it[Keys.url].orEmpty(), it[Keys.token].orEmpty(), it[Keys.userId].orEmpty(), it[Keys.userName].orEmpty())
            }

        val spaceFilter: Flow<String> = context.sessionStore.data.map { it[Keys.spaceFilter].orEmpty() }

        suspend fun current(): Session = session.first()

        suspend fun save(session: Session) {
            cached = session
            context.sessionStore.edit {
                it[Keys.url] = session.serverUrl
                it[Keys.token] = session.token
                it[Keys.userId] = session.userId
                it[Keys.userName] = session.userName
            }
        }

        suspend fun updateToken(token: String) {
            cached = cached.copy(token = token)
            context.sessionStore.edit { it[Keys.token] = token }
        }

        suspend fun clearToken() {
            cached = cached.copy(token = "")
            context.sessionStore.edit { it.remove(Keys.token) }
        }

        suspend fun setSpaceFilter(spaceId: String) {
            context.sessionStore.edit { it[Keys.spaceFilter] = spaceId }
        }

        suspend fun deviceRegistered(userId: String) = context.sessionStore.data.first()[Keys.deviceUser] == userId

        suspend fun setDeviceRegistered(userId: String) {
            context.sessionStore.edit { it[Keys.deviceUser] = userId }
        }

        /** Stable id of this installation, sent with completions. */
        suspend fun deviceId(): String {
            context.sessionStore.data
                .first()[Keys.deviceId]
                ?.let { return it }
            val id = UUID.randomUUID().toString()
            context.sessionStore.edit { it[Keys.deviceId] = id }
            return id
        }
    }
