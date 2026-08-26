package org.retrocs.retrohive.data

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * Tokens, encrypted at rest.
 *
 * The Keychain equivalent: the key lives in the hardware-backed store rather than
 * in the file, so a preferences file lifted off a rooted device or out of a backup
 * is not a token. Plain SharedPreferences is XML anybody can read.
 */
class TokenStore(context: Context) {
    companion object {
        private const val KEY_INSTANCE_ROOT = "instance_root"
        private const val KEY_PUSH_TOKEN = "push_token"

        private fun getEncryptedPrefs(context: Context): EncryptedSharedPreferences {
            val key = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            @Suppress("DEPRECATION")
            return EncryptedSharedPreferences.create(
                context,
                "retrohive.tokens",
                key,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            ) as EncryptedSharedPreferences
        }

        private fun getPrefs(context: Context): SharedPreferences {
            return context.getSharedPreferences("retrohive", Context.MODE_PRIVATE)
        }

        fun instanceRoot(context: Context): String? =
            getPrefs(context).getString(KEY_INSTANCE_ROOT, null)

        fun pushToken(context: Context): String? =
            getEncryptedPrefs(context).getString(KEY_PUSH_TOKEN, null)

        fun storePushToken(context: Context, token: String) {
            getEncryptedPrefs(context).edit()
                .putString(KEY_PUSH_TOKEN, token)
                .apply()
        }

        fun forgetPushToken(context: Context) {
            getEncryptedPrefs(context).edit()
                .remove(KEY_PUSH_TOKEN)
                .apply()
        }

        fun storeInstanceRoot(context: Context, root: String) {
            getPrefs(context).edit()
                .putString(KEY_INSTANCE_ROOT, root)
                .apply()
        }
    }

    private val prefs = run {
        val key = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "retrohive.tokens",
            key,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    fun store(instanceId: String, token: String) =
        prefs.edit().putString(instanceId, token).apply()

    fun token(instanceId: String): String? = prefs.getString(instanceId, null)

    fun forget(instanceId: String) = prefs.edit().remove(instanceId).apply()
}
