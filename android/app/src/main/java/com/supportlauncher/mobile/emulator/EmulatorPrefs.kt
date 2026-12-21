package com.supportlauncher.mobile.emulator

import android.content.Context
import org.json.JSONObject

class EmulatorPrefs(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun isFavorite(console: EmulatorConsole, fileName: String): Boolean =
        gameKey(console, fileName) in getFavorites()

    fun toggleFavorite(console: EmulatorConsole, fileName: String): Boolean {
        val key = gameKey(console, fileName)
        val current = getFavorites().toMutableSet()
        val added = if (key in current) {
            current.remove(key)
            false
        } else {
            current.add(key)
            true
        }
        prefs.edit().putStringSet(KEY_FAVORITES, current).apply()
        return added
    }

    fun getFavorites(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()

    fun markPlayed(console: EmulatorConsole, fileName: String, timestampMs: Long = System.currentTimeMillis()) {
        val map = getRecentMap().toMutableMap()
        map[gameKey(console, fileName)] = timestampMs
        val trimmed = map.entries
            .sortedByDescending { it.value }
            .take(MAX_RECENT_ENTRIES)
        val obj = JSONObject()
        for ((k, v) in trimmed) {
            obj.put(k, v)
        }
        prefs.edit().putString(KEY_RECENT, obj.toString()).apply()
    }

    fun getRecentMap(): Map<String, Long> {
        val raw = prefs.getString(KEY_RECENT, null) ?: return emptyMap()
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return emptyMap()
        val out = mutableMapOf<String, Long>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optLong(k, 0L)
            if (v > 0L) out[k] = v
        }
        return out
    }

    var shaderMode: String
        get() = prefs.getString(KEY_SHADER, SHADER_SHARP) ?: SHADER_SHARP
        set(value) = prefs.edit().putString(KEY_SHADER, value).apply()

    var touchOpacityPercent: Int
        get() = prefs.getInt(KEY_TOUCH_OPACITY, 65).coerceIn(15, 100)
        set(value) = prefs.edit().putInt(KEY_TOUCH_OPACITY, value.coerceIn(15, 100)).apply()

    var virtualControllerEnabled: Boolean
        get() = prefs.getBoolean(KEY_VIRTUAL_PAD, true)
        set(value) = prefs.edit().putBoolean(KEY_VIRTUAL_PAD, value).apply()

    companion object {
        private const val PREFS_NAME = "slm_emulator_prefs"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_RECENT = "recent_played"
        private const val KEY_SHADER = "shader_mode"
        private const val KEY_TOUCH_OPACITY = "touch_opacity"
        private const val KEY_VIRTUAL_PAD = "virtual_pad_enabled"
        private const val MAX_RECENT_ENTRIES = 60

        const val SHADER_SHARP = "sharp"
        const val SHADER_DEFAULT = "default"
        const val SHADER_CRT = "crt"
        const val SHADER_LCD = "lcd"

        fun gameKey(console: EmulatorConsole, fileName: String): String = "${console.id}/$fileName"
    }
}
