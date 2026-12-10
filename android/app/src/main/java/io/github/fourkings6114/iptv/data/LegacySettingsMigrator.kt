package io.github.fourkings6114.iptv.data

import android.content.SharedPreferences

/**
 * One-time migration of ordinary preference values into the allowlisted settings file.
 * Callers supply secret keys so they can remain in a separate, non-backed-up store.
 */
internal object LegacySettingsMigrator {
    fun migrate(
        legacyPreferences: SharedPreferences,
        targetPreferences: SharedPreferences,
        secretKeys: Set<String>,
        completionMarker: String,
    ): Boolean {
        if (targetPreferences.getBoolean(completionMarker, false)) return true

        val editor = targetPreferences.edit()
        for ((key, value) in legacyPreferences.all) {
            if (key in secretKeys) continue
            when (value) {
                is Boolean -> editor.putBoolean(key, value)
                is Float -> editor.putFloat(key, value)
                is Int -> editor.putInt(key, value)
                is Long -> editor.putLong(key, value)
                is String -> editor.putString(key, value)
                is Set<*> -> {
                    if (value.all { it is String }) {
                        @Suppress("UNCHECKED_CAST")
                        editor.putStringSet(key, (value as Set<String>).toSet())
                    }
                }
                else -> Unit
            }
        }
        editor.putBoolean(completionMarker, true)
        return editor.commit()
    }
}
