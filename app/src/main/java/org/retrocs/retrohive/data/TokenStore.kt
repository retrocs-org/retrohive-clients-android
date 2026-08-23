package org.retrocs.retrohive.data

import android.content.Context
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
