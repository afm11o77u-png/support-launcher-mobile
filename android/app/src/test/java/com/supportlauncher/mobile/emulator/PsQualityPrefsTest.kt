package com.supportlauncher.mobile.emulator

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PsQualityPrefsTest {

    private class FakeSharedPreferences : SharedPreferences {
        val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (data[key] as? String) ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues

        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply {
                if (key != null) pending[key] = value
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?) = apply {
                if (key != null) pending[key] = values?.toSet()
            }

            override fun putInt(key: String?, value: Int) = apply {
                if (key != null) pending[key] = value
            }

            override fun putLong(key: String?, value: Long) = apply {
                if (key != null) pending[key] = value
            }

            override fun putFloat(key: String?, value: Float) = apply {
                if (key != null) pending[key] = value
            }

            override fun putBoolean(key: String?, value: Boolean) = apply {
                if (key != null) pending[key] = value
            }

            override fun remove(key: String?) = apply {
                if (key != null) removals.add(key)
            }

            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                apply()
                return true
            }

            override fun apply() {
                if (clearAll) data.clear()
                for (k in removals) data.remove(k)
                for ((k, v) in pending) data[k] = v
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    @Test
    fun psShowFps_defaultsToTrueForNewUsers() {
        val prefs = FakeSharedPreferences()
        val runtimePrefs = FakeSharedPreferences()
        val emulatorPrefs = EmulatorPrefs(prefs, runtimePrefs)

        assertTrue(emulatorPrefs.psShowFps)
    }

    @Test
    fun psShowFps_migratesExistingFalseToTrueOnceAndRespectsSubsequentUserDisable() {
        val prefs = FakeSharedPreferences()
        val runtimePrefs = FakeSharedPreferences()
        // Simulate existing user who had ps_show_fps = false before migration.
        prefs.data["ps_show_fps"] = false

        val firstLaunch = EmulatorPrefs(prefs, runtimePrefs)
        assertTrue(firstLaunch.psShowFps)

        // User explicitly turns FPS display off.
        firstLaunch.psShowFps = false
        assertFalse(firstLaunch.psShowFps)

        // Next launch must NOT re-enable it.
        val secondLaunch = EmulatorPrefs(prefs, runtimePrefs)
        assertFalse(secondLaunch.psShowFps)
    }

    @Test
    fun psQualitySettings_haveExpectedDefaultsAndPersistAcrossInstances() {
        val prefs = FakeSharedPreferences()
        val runtimePrefs = FakeSharedPreferences()

        val initial = EmulatorPrefs(prefs, runtimePrefs)
        assertEquals(2, initial.psResolutionScale)
        assertTrue(initial.psPgxpEnabled)
        assertEquals(PsRendererLogic.TEXTURE_FILTER_NEAREST, initial.psTextureFilter)
        assertTrue(initial.psTrueColorEnabled)
        assertFalse(initial.psWidescreenHackEnabled)
        assertEquals(PsRendererLogic.ASPECT_RATIO_AUTO, initial.psAspectRatio)

        initial.psResolutionScale = 3
        initial.psPgxpEnabled = false
        initial.psTextureFilter = PsRendererLogic.TEXTURE_FILTER_XBR
        initial.psTrueColorEnabled = false
        initial.psWidescreenHackEnabled = true
        initial.psAspectRatio = PsRendererLogic.ASPECT_RATIO_16_9

        val reloaded = EmulatorPrefs(prefs, runtimePrefs)
        val quality = reloaded.getPsQualitySettings()
        assertEquals(3, quality.resolutionScale)
        assertFalse(quality.pgxpEnabled)
        assertEquals(PsRendererLogic.TEXTURE_FILTER_XBR, quality.textureFilter)
        assertFalse(quality.trueColorEnabled)
        assertTrue(quality.widescreenHackEnabled)
        assertEquals(PsRendererLogic.ASPECT_RATIO_16_9, quality.aspectRatio)
    }
}
