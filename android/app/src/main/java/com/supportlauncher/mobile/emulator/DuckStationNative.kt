package com.supportlauncher.mobile.emulator

import android.view.Surface

object DuckStationNative {
    @Volatile
    private var loaded = false

    fun ensureLoaded() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("duckstation_android")
                    loaded = true
                }
            }
        }
    }

    external fun nativeInit(
        homeDir: String,
        biosDir: String,
        savesDir: String,
        statesDir: String,
        resourcesDir: String,
        logFilePath: String,
        fastCpuEnabled: Boolean,
        useHardwareRenderer: Boolean,
        resolutionScale: Int,
        pgxpEnabled: Boolean,
        textureFilter: String,
        trueColorEnabled: Boolean,
        widescreenHackEnabled: Boolean,
        aspectRatio: String,
    ): Boolean

    external fun nativeUpdateQualitySettings(
        resolutionScale: Int,
        pgxpEnabled: Boolean,
        textureFilter: String,
        trueColorEnabled: Boolean,
        widescreenHackEnabled: Boolean,
        aspectRatio: String,
    ): Boolean

    external fun nativeSetSurface(surface: Surface?, width: Int, height: Int)
    external fun nativeStart(romPath: String): Boolean
    external fun nativeStop()
    external fun nativeReset()
    external fun nativePause()
    external fun nativeResume()
    external fun nativeSetKeyState(port: Int, buttonIndex: Int, pressed: Boolean)
    external fun nativeGetActualFps(): Float
    external fun nativeGetEmulationSpeed(): Float
    external fun nativeGetRendererFallbackReason(): String
    external fun nativeIsUsingHardwareRenderer(): Boolean
    external fun nativeGetLastError(): String

    external fun nativeSetSpeed(multiplier: Int)
    external fun nativeGetStatePath(slot: Int): String?
    external fun nativeSaveState(statePath: String): Boolean
    external fun nativeLoadState(statePath: String): Boolean
    external fun nativeGetStateThumbnail(statePath: String): IntArray?

    external fun nativeGetDiscCount(): Int
    external fun nativeGetCurrentDiscIndex(): Int
    external fun nativeGetDiscTitle(index: Int): String?
    external fun nativeSwitchDisc(index: Int): Boolean
    external fun nativeGetDiscTrackWarning(): String
}
