package org.retrocs.retrohive

import android.util.Log
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import org.retrocs.retrohive.data.Session
import org.retrocs.retrohive.data.TokenStore
import org.retrocs.retrohive.net.ApiClient

/**
 * Receiving and sending FCM tokens.
 *
 * Two jobs: register the token the app gets from FCM, and handle incoming
 * messages when the app is foregrounded. Background messages are delivered by
 * the system tray and do not reach this service unless the payload carries
 * `priority: high`.
 */
class RetroHiveMessagingService : FirebaseMessagingService() {
    companion object {
        private const val TAG = "FCM"
        // The key the engine expects for the platform identifier.
        const val PLATFORM = "android"
    }

    /**
     * A new token arrived (first install, or the user revoked and recreated it).
     *
     * Fires on every token rotation - FCM rotates them periodically, and Android
     * does it on major OS upgrades too. Sending the new token is idempotent: the
     * backend overwrites the old one.
     */
    override fun onNewToken(token: String) {
        super.onNewToken(token)
        Log.d(TAG, "FCM token refreshed")
        TokenStore.storePushToken(this, token)
        // Register off the main thread: the API client does network I/O.
        CoroutineScope(Dispatchers.IO).launch { registerToken(token) }
    }

    /**
     * An incoming message while the app is in the foreground.
     *
     * The system tray handles background messages automatically when the payload
     * carries `notification` fields. This method receives them too - we log and
     * let the in-app notifications screen pick up the fresh data via sync.
     */
    override fun onMessageReceived(message: RemoteMessage) {
        super.onMessageReceived(message)
        Log.d(TAG, "Message received from: ${message.from}")
        message.notification?.let { notif ->
            Log.d(TAG, "Notification: ${notif.title} / ${notif.body}")
        }
        // No action needed here: the next sync (poll or foreground) will fetch
        // the notification row the engine created. The tray already showed it.
    }

    /**
     * Send the token to the RetroHive backend.
     *
     * The token is registered on the instance that owns it, so we read the
     * instance root from [TokenStore]. If the user is not signed in or the
     * root is empty, we skip silently: the next sign-in will register.
     */
    private suspend fun registerToken(token: String) {
        val root = TokenStore.instanceRoot(this)
            ?: run { Log.d(TAG, "No instance root - skipping token registration"); return }
        // Session uses SharedPreferences for the address and the encrypted store
        // for tokens, both of which work with application context.
        val session = Session(applicationContext)
        val currentServer = session.currentServerId
            ?: run { Log.d(TAG, "No current server - skipping token registration"); return }
        val apiToken = TokenStore(applicationContext).token(currentServer)
            ?: run { Log.d(TAG, "No API token - skipping token registration"); return }

        try {
            val client = ApiClient(root, apiToken)
            client.registerPushToken(ApiClient.PushTokenRequest(PLATFORM, token))
            Log.d(TAG, "Token registered successfully")
        } catch (e: Exception) {
            Log.e(TAG, "Failed to register token", e)
        }
    }
}
