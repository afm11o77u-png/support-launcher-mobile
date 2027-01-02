package com.supportlauncher.mobile.emulator

import android.content.Context
import android.content.SharedPreferences
import com.supportlauncher.mobile.sync.FavoriteEntry
import org.json.JSONObject
import java.time.Instant

class EmulatorPrefs internal constructor(
    // Main-process preferences (favorites & recent played).
    private val prefs: SharedPreferences,
    // Separate file for :emulator process settings so writes never clobber main-process state.
    private val runtimePrefs: SharedPreferences,
) {
    constructor(context: Context) : this(
        prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        runtimePrefs = context.getSharedPreferences(RUNTIME_PREFS_NAME, Context.MODE_PRIVATE),
    )

    init {
        migratePsShowFpsDefaultIfNeeded()
    }

    internal fun migratePsShowFpsDefaultIfNeeded() {
        if (!prefs.getBoolean(KEY_PS_SHOW_FPS_MIGRATED_V1, false)) {
            prefs.edit()
                .putBoolean(KEY_PS_SHOW_FPS, true)
                .putBoolean(KEY_PS_SHOW_FPS_MIGRATED_V1, true)
                .commit()
        }
    }

    fun isFavorite(console: EmulatorConsole, fileName: String): Boolean =
        gameKey(console, fileName) in getFavorites()

    fun toggleFavorite(
        console: EmulatorConsole,
        fileName: String,
        nowIso: String = Instant.now().toString(),
    ): Boolean {
        val key = gameKey(console, fileName)
        val current = getFavorites().toMutableSet()
        val added = if (key in current) {
            current.remove(key)
            false
        } else {
            current.add(key)
            true
        }
        val entries = getFavoriteEntries(nowIso).toMutableMap()
        entries[key] = FavoriteEntry(favorite = added, updatedAt = nowIso)
        prefs.edit()
            .putStringSet(KEY_FAVORITES, current)
            .putString(KEY_FAVORITE_ENTRIES, serializeFavoriteEntries(entries))
            .apply()
        return added
    }

    fun getFavorites(): Set<String> =
        prefs.getStringSet(KEY_FAVORITES, emptySet())?.toSet() ?: emptySet()

    fun getFavoriteEntries(fallbackUpdatedAt: String = Instant.now().toString()): Map<String, FavoriteEntry> {
        val out = linkedMapOf<String, FavoriteEntry>()
        val raw = prefs.getString(KEY_FAVORITE_ENTRIES, null)
        if (!raw.isNullOrBlank()) {
            val obj = runCatching { JSONObject(raw) }.getOrNull()
            if (obj != null) {
                val keys = obj.keys()
                while (keys.hasNext()) {
                    val key = keys.next().trim()
                    if (key.isEmpty()) continue
                    val entryObj = obj.optJSONObject(key) ?: continue
                    out[key] = FavoriteEntry(
                        favorite = entryObj.optBoolean("favorite", false),
                        updatedAt = entryObj.optString("updatedAt", ""),
                    )
                }
            }
        }
        var migrated = false
        for (favKey in getFavorites()) {
            if (favKey !in out) {
                out[favKey] = FavoriteEntry(favorite = true, updatedAt = fallbackUpdatedAt)
                migrated = true
            }
        }
        if (migrated) {
            prefs.edit().putString(KEY_FAVORITE_ENTRIES, serializeFavoriteEntries(out)).apply()
        }
        return out
    }

    fun applySyncedFavoriteEntries(entries: Map<String, FavoriteEntry>) {
        val activeKeys = entries.filterValues { it.favorite }.keys.toSet()
        prefs.edit()
            .putStringSet(KEY_FAVORITES, activeKeys)
            .putString(KEY_FAVORITE_ENTRIES, serializeFavoriteEntries(entries))
            .apply()
    }

    private fun serializeFavoriteEntries(entries: Map<String, FavoriteEntry>): String {
        val obj = JSONObject()
        for ((key, entry) in entries) {
            obj.put(
                key,
                JSONObject().apply {
                    put("favorite", entry.favorite)
                    put("updatedAt", entry.updatedAt)
                },
            )
        }
        return obj.toString()
    }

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
        get() = readRuntimeString(KEY_SHADER, SHADER_SHARP)
        set(value) {
            runtimePrefs.edit().putString(KEY_SHADER, value).commit()
        }

    var touchOpacityPercent: Int
        get() = readRuntimeInt(KEY_TOUCH_OPACITY, 65).coerceIn(15, 100)
        set(value) {
            runtimePrefs.edit().putInt(KEY_TOUCH_OPACITY, value.coerceIn(15, 100)).commit()
        }

    var dpadMode: String
        get() = normalizeDpadMode(readRuntimeString(KEY_DPAD_MODE, DPAD_MODE_4WAY_LATEST))
        set(value) {
            runtimePrefs.edit().putString(KEY_DPAD_MODE, normalizeDpadMode(value)).commit()
        }

    var touchScalePercent: Int
        get() = readRuntimeInt(KEY_TOUCH_SCALE, DEFAULT_TOUCH_SCALE).coerceIn(MIN_TOUCH_SCALE, MAX_TOUCH_SCALE)
        set(value) {
            runtimePrefs.edit().putInt(KEY_TOUCH_SCALE, value.coerceIn(MIN_TOUCH_SCALE, MAX_TOUCH_SCALE)).commit()
        }

    var virtualControllerEnabled: Boolean
        get() = readRuntimeBoolean(KEY_VIRTUAL_PAD, true)
        set(value) {
            runtimePrefs.edit().putBoolean(KEY_VIRTUAL_PAD, value).commit()
        }

    var fcEmulatorEngine: String
        get() = normalizeFcEmulatorEngine(prefs.getString(KEY_FC_EMULATOR_ENGINE, ENGINE_FCEUMM))
        set(value) {
            prefs.edit().putString(KEY_FC_EMULATOR_ENGINE, normalizeFcEmulatorEngine(value)).commit()
        }

    var mesenShowFps: Boolean
        get() = prefs.getBoolean(KEY_MESEN_SHOW_FPS, true)
        set(value) {
            prefs.edit().putBoolean(KEY_MESEN_SHOW_FPS, value).commit()
        }

    var sfcRunAheadFrames: Int
        get() = normalizeSfcRunAheadFrames(prefs.getInt(KEY_SFC_RUN_AHEAD_FRAMES, RUN_AHEAD_OFF))
        set(value) {
            prefs.edit().putInt(KEY_SFC_RUN_AHEAD_FRAMES, normalizeSfcRunAheadFrames(value)).commit()
        }

    var psFastCpuEnabled: Boolean
        get() = prefs.getBoolean(KEY_PS_FAST_CPU_ENABLED, false)
        set(value) {
            prefs.edit().putBoolean(KEY_PS_FAST_CPU_ENABLED, value).commit()
        }

    var psLrLatchEnabled: Boolean
        get() = prefs.getBoolean(KEY_PS_LR_LATCH_ENABLED, DEFAULT_PS_LR_LATCH_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_PS_LR_LATCH_ENABLED, value).commit()
        }

    var psRendererMode: String
        get() = PsRendererLogic.normalizeRendererMode(prefs.getString(KEY_PS_RENDERER_MODE, PsRendererLogic.RENDERER_HARDWARE))
        set(value) {
            prefs.edit().putString(KEY_PS_RENDERER_MODE, PsRendererLogic.normalizeRendererMode(value)).commit()
        }

    var psResolutionScale: Int
        get() = PsRendererLogic.normalizeResolutionScale(
            prefs.getInt(KEY_PS_RESOLUTION_SCALE, PsRendererLogic.DEFAULT_RESOLUTION_SCALE),
        )
        set(value) {
            prefs.edit().putInt(KEY_PS_RESOLUTION_SCALE, PsRendererLogic.normalizeResolutionScale(value)).commit()
        }

    var psShowFps: Boolean
        get() {
            migratePsShowFpsDefaultIfNeeded()
            return prefs.getBoolean(KEY_PS_SHOW_FPS, true)
        }
        set(value) {
            prefs.edit()
                .putBoolean(KEY_PS_SHOW_FPS, value)
                .putBoolean(KEY_PS_SHOW_FPS_MIGRATED_V1, true)
                .commit()
        }

    var psPgxpEnabled: Boolean
        get() = prefs.getBoolean(KEY_PS_PGXP_ENABLED, PsRendererLogic.DEFAULT_PGXP_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_PS_PGXP_ENABLED, value).commit()
        }

    var psTextureFilter: String
        get() = PsRendererLogic.normalizeTextureFilter(
            prefs.getString(KEY_PS_TEXTURE_FILTER, PsRendererLogic.DEFAULT_TEXTURE_FILTER),
        )
        set(value) {
            prefs.edit()
                .putString(KEY_PS_TEXTURE_FILTER, PsRendererLogic.normalizeTextureFilter(value))
                .commit()
        }

    var psTrueColorEnabled: Boolean
        get() = prefs.getBoolean(KEY_PS_TRUE_COLOR_ENABLED, PsRendererLogic.DEFAULT_TRUE_COLOR_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_PS_TRUE_COLOR_ENABLED, value).commit()
        }

    var psWidescreenHackEnabled: Boolean
        get() = prefs.getBoolean(KEY_PS_WIDESCREEN_HACK_ENABLED, PsRendererLogic.DEFAULT_WIDESCREEN_HACK_ENABLED)
        set(value) {
            prefs.edit().putBoolean(KEY_PS_WIDESCREEN_HACK_ENABLED, value).commit()
        }

    var psAspectRatio: String
        get() = PsRendererLogic.normalizeAspectRatio(
            prefs.getString(KEY_PS_ASPECT_RATIO, PsRendererLogic.DEFAULT_ASPECT_RATIO),
        )
        set(value) {
            prefs.edit()
                .putString(KEY_PS_ASPECT_RATIO, PsRendererLogic.normalizeAspectRatio(value))
                .commit()
        }

    fun getPsQualitySettings(): PsRendererLogic.PsQualitySettings = PsRendererLogic.PsQualitySettings(
        resolutionScale = psResolutionScale,
        pgxpEnabled = psPgxpEnabled,
        textureFilter = psTextureFilter,
        trueColorEnabled = psTrueColorEnabled,
        widescreenHackEnabled = psWidescreenHackEnabled,
        aspectRatio = psAspectRatio,
    )

    private fun readRuntimeString(key: String, default: String): String {
        if (runtimePrefs.contains(key)) {
            return runtimePrefs.getString(key, default) ?: default
        }
        return prefs.getString(key, default) ?: default
    }

    private fun readRuntimeInt(key: String, default: Int): Int {
        if (runtimePrefs.contains(key)) {
            return runtimePrefs.getInt(key, default)
        }
        return prefs.getInt(key, default)
    }

    private fun readRuntimeBoolean(key: String, default: Boolean): Boolean {
        if (runtimePrefs.contains(key)) {
            return runtimePrefs.getBoolean(key, default)
        }
        return prefs.getBoolean(key, default)
    }

    companion object {
        private const val PREFS_NAME = "slm_emulator_prefs"
        private const val RUNTIME_PREFS_NAME = "slm_emulator_runtime_prefs"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_FAVORITE_ENTRIES = "favorite_entries_json"
        private const val KEY_RECENT = "recent_played"
        private const val KEY_SHADER = "shader_mode"
        private const val KEY_TOUCH_OPACITY = "touch_opacity"
        private const val KEY_DPAD_MODE = "dpad_mode"
        private const val KEY_TOUCH_SCALE = "touch_scale_percent"
        private const val KEY_VIRTUAL_PAD = "virtual_pad_enabled"
        private const val KEY_FC_EMULATOR_ENGINE = "fc_emulator_engine"
        private const val KEY_MESEN_SHOW_FPS = "mesen_show_fps"
        private const val KEY_SFC_RUN_AHEAD_FRAMES = "sfc_run_ahead_frames"
        private const val KEY_PS_FAST_CPU_ENABLED = "ps_fast_cpu_enabled"
        private const val KEY_PS_LR_LATCH_ENABLED = "ps_lr_latch_enabled"
        const val DEFAULT_PS_LR_LATCH_ENABLED = true
        private const val KEY_PS_RENDERER_MODE = "ps_renderer_mode"
        private const val KEY_PS_RESOLUTION_SCALE = "ps_resolution_scale"
        private const val KEY_PS_SHOW_FPS = "ps_show_fps"
        private const val KEY_PS_SHOW_FPS_MIGRATED_V1 = "ps_show_fps_migrated_v1"
        private const val KEY_PS_PGXP_ENABLED = "ps_pgxp_enabled"
        private const val KEY_PS_TEXTURE_FILTER = "ps_texture_filter"
        private const val KEY_PS_TRUE_COLOR_ENABLED = "ps_true_color_enabled"
        private const val KEY_PS_WIDESCREEN_HACK_ENABLED = "ps_widescreen_hack_enabled"
        private const val KEY_PS_ASPECT_RATIO = "ps_aspect_ratio"
        private const val MAX_RECENT_ENTRIES = 60

        const val RUN_AHEAD_OFF = 0
        const val RUN_AHEAD_1_FRAME = 1
        const val RUN_AHEAD_2_FRAMES = 2

        fun normalizeSfcRunAheadFrames(frames: Int): Int =
            frames.coerceIn(RUN_AHEAD_OFF, RUN_AHEAD_2_FRAMES)

        fun runAheadLabel(frames: Int): String = when (normalizeSfcRunAheadFrames(frames)) {
            RUN_AHEAD_1_FRAME -> "1フレーム"
            RUN_AHEAD_2_FRAMES -> "2フレーム"
            else -> "オフ"
        }

        const val ENGINE_FCEUMM = "fceumm"
        const val ENGINE_MESEN2 = "mesen2"

        fun normalizeFcEmulatorEngine(engine: String?): String = when (engine?.trim()?.lowercase()) {
            ENGINE_MESEN2 -> ENGINE_MESEN2
            else -> ENGINE_FCEUMM
        }

        const val SHADER_SHARP = "sharp"
        const val SHADER_DEFAULT = "default"
        const val SHADER_CRT = "crt"
        const val SHADER_LCD = "lcd"

        const val DPAD_MODE_4WAY_LATEST = "4way_latest"
        const val DPAD_MODE_8WAY = "8way"

        const val MIN_TOUCH_SCALE = 70
        const val MAX_TOUCH_SCALE = 150
        const val DEFAULT_TOUCH_SCALE = 100

        fun normalizeDpadMode(mode: String?): String = when (mode) {
            DPAD_MODE_8WAY -> DPAD_MODE_8WAY
            else -> DPAD_MODE_4WAY_LATEST
        }

        fun gameKey(console: EmulatorConsole, fileName: String): String = "${console.id}/$fileName"
    }
}
