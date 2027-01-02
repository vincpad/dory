package io.github.vincpad.farouk.push

import android.app.Activity
import android.content.Context
import android.util.Log
import dagger.hilt.android.AndroidEntryPoint
import io.github.vincpad.farouk.data.remote.PocketBase
import io.github.vincpad.farouk.data.repo.DeviceRepository
import io.github.vincpad.farouk.data.sync.SyncScheduler
import io.github.vincpad.farouk.notify.Notifications
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.unifiedpush.android.connector.FailedReason
import org.unifiedpush.android.connector.PushService
import org.unifiedpush.android.connector.UnifiedPush
import org.unifiedpush.android.connector.data.PushEndpoint
import org.unifiedpush.android.connector.data.PushMessage
import javax.inject.Inject
import javax.inject.Singleton

private const val TAG = "FaroukPush"

/**
 * Sharing notifications through UnifiedPush (docs/decisions/0007): the
 * distributor (the ntfy app pointed at the self-hosted ntfy) hands us an
 * endpoint; the server posts encrypted Web Push messages to it.
 */
@AndroidEntryPoint
class FaroukPushService : PushService() {
    @Inject lateinit var devices: DeviceRepository

    @Inject lateinit var sync: SyncScheduler

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onNewEndpoint(
        endpoint: PushEndpoint,
        instance: String,
    ) {
        val keys = endpoint.pubKeySet
        if (keys == null) {
            Log.w(TAG, "endpoint without keys, ignored")
            return
        }
        scope.launch {
            devices.register(devices.subscription(endpoint.url, keys.pubKey, keys.auth))
            sync.syncNow()
        }
    }

    override fun onMessage(
        message: PushMessage,
        instance: String,
    ) {
        if (!message.decrypted) {
            Log.w(TAG, "unencrypted message dropped")
            return
        }
        val payload = runCatching { Json.parseToJsonElement(message.content.decodeToString()) as JsonObject }.getOrNull() ?: return

        fun field(name: String) = payload[name]?.jsonPrimitive?.content.orEmpty()
        val tag = field("tag").ifEmpty { field("title") }
        Notifications.ensureChannels(this, emptyList())
        Notifications.showSharing(this, tag.hashCode(), field("title"), field("body"))
        // The change behind the notification: fetch it now.
        sync.syncNow()
    }

    override fun onRegistrationFailed(
        reason: FailedReason,
        instance: String,
    ) {
        Log.w(TAG, "registration failed: $reason")
    }

    override fun onUnregistered(instance: String) {
        scope.launch {
            devices.forgetPush()
            sync.syncNow()
        }
    }
}

/** Registers with the user's UnifiedPush distributor, if one is installed. */
@Singleton
class PushRegistrar
    @Inject
    constructor(
        private val api: PocketBase,
    ) {
        /** From an activity: the connector may ask the user to pick a distributor. */
        suspend fun register(activity: Activity) {
            if (UnifiedPush.getDistributors(activity).isEmpty()) return
            // ntfy accepts unsigned messages, but distributors may require VAPID.
            val vapid = runCatching { api.pushPublicKey() }.getOrDefault("").ifEmpty { null }
            activity.runOnUiThread {
                UnifiedPush.tryUseCurrentOrDefaultDistributor(activity) { ok ->
                    if (ok) UnifiedPush.register(activity, INSTANCE, null, vapid)
                }
            }
        }

        fun unregister(context: Context) = UnifiedPush.unregister(context, INSTANCE)

        companion object {
            const val INSTANCE = "default"
        }
    }
