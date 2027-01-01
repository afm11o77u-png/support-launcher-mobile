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
        resourcesDir: String,
        logFilePath: String,
        fastCpuEnabled: Boolean,
    ): Boolean

    external fun nativeSetSurface(surface: Surface?)
    external fun nativeStart(romPath: String): Boolean
    external fun nativeStop()
    external fun nativeReset()
    external fun nativePause()
    external fun nativeResume()
    external fun nativeSetKeyState(port: Int, buttonIndex: Int, pressed: Boolean)
    external fun nativeGetActualFps(): Float
    external fun nativeGetLastError(): String
}
