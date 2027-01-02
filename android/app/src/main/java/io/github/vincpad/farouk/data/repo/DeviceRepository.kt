package io.github.vincpad.farouk.data.repo

import android.os.Build
import io.github.vincpad.farouk.data.local.AppDatabase
import io.github.vincpad.farouk.data.local.PendingChange
import io.github.vincpad.farouk.data.remote.SessionStore
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Clock
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton

/**
 * This phone as a `devices` record: it rings reminders itself, so the server
 * sends it no reminder Web Push (docs/SPECS.md § Rappels), and it receives
 * sharing notifications on its UnifiedPush endpoint.
 */
@Singleton
class DeviceRepository
    @Inject
    constructor(
        private val db: AppDatabase,
        private val session: SessionStore,
        private val clock: Clock,
    ) {
        /**
         * Queues the create (first time) or an update of the device record.
         * [push]: UnifiedPush subscription to store in `web_push` (endpoint and
         * keys, the Web Push shape); JsonNull forgets it; null leaves it as is.
         */
        suspend fun register(push: JsonElement? = null) {
            val s = session.load()
            if (!s.loggedIn) return
            val id = session.deviceId()
            val first = !session.deviceRegistered(s.userId)
            val payload =
                buildJsonObject {
                    if (first) {
                        put("id", id)
                        put("user_id", s.userId)
                        put("platform", "android")
                        put("name", Build.MODEL.take(100))
                    }
                    put("handles_reminders", true)
                    put("last_seen_at", TaskRepository.PB_FORMAT.format(Instant.now(clock)))
                    if (push != null) put("web_push", push)
                }
            db.sync().insert(
                PendingChange(collection = "devices", recordId = id, op = if (first) "create" else "update", payload = payload.toString()),
            )
            if (first) session.setDeviceRegistered(s.userId)
        }

        /** The Web Push shape the server expects (notify.Subscription). */
        fun subscription(
            endpoint: String,
            p256dh: String,
            auth: String,
        ): JsonElement =
            buildJsonObject {
                put("endpoint", endpoint)
                put(
                    "keys",
                    buildJsonObject {
                        put("p256dh", p256dh)
                        put("auth", auth)
                    },
                )
            }

        suspend fun forgetPush() = register(JsonNull)
    }
