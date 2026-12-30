package com.supportlauncher.mobile.emulator

import android.view.KeyEvent

object Mesen2Native {
    @Volatile
    private var loaded = false

    fun ensureLoaded() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("mesen2_android")
                    loaded = true
                }
            }
        }
    }

    external fun nativeInit(homeDir: String, saveDir: String): Boolean
    external fun nativeLoadRom(romPath: String): Boolean
    external fun nativeSetSurface(surface: android.view.Surface?)
    external fun nativeSetKeyState(port: Int, buttonIndex: Int, pressed: Boolean)
    external fun nativePause()
    external fun nativeResume()
    external fun nativeReset()
    external fun nativeSetSpeed(multiplier: Int)
    external fun nativeGetActualFps(): Float
    external fun nativeGetMesenVersion(): Int
    external fun nativeStop()
}

object Mesen2InputMapper {
    const val BTN_A = 0
    const val BTN_B = 1
    const val BTN_SELECT = 2
    const val BTN_START = 3
    const val BTN_UP = 4
    const val BTN_DOWN = 5
    const val BTN_LEFT = 6
    const val BTN_RIGHT = 7

    fun toMesenButtonIndex(androidKeyCode: Int): Int? = when (GamepadInputMapper.mapKeyCode(androidKeyCode)) {
        KeyEvent.KEYCODE_BUTTON_A -> BTN_A
        KeyEvent.KEYCODE_BUTTON_B -> BTN_B
        KeyEvent.KEYCODE_BUTTON_SELECT -> BTN_SELECT
        KeyEvent.KEYCODE_BUTTON_START -> BTN_START
        KeyEvent.KEYCODE_DPAD_UP -> BTN_UP
        KeyEvent.KEYCODE_DPAD_DOWN -> BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> BTN_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> BTN_RIGHT
        else -> null
    }
}
