package org.retrocs.retrohive.data

import android.content.SharedPreferences
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import org.retrocs.retrohive.net.ApiClient

internal class LocalDraft(private val prefs: SharedPreferences, private val key: String) {
    private val serializer = MapSerializer(String.serializer(), String.serializer())

    fun read(): Map<String, String> = runCatching {
        prefs.getString(key, null)?.let { ApiClient.json.decodeFromString(serializer, it) }.orEmpty()
    }.getOrDefault(emptyMap())

    fun write(values: Map<String, String>) {
        if (values.isEmpty()) {
            if (prefs.contains(key)) prefs.edit().remove(key).apply()
        } else {
            val encoded = ApiClient.json.encodeToString(serializer, values)
            if (encoded != prefs.getString(key, null)) prefs.edit().putString(key, encoded).apply()
        }
    }
}
