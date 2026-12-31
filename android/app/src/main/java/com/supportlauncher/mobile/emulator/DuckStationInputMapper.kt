package com.supportlauncher.mobile.emulator

import android.view.KeyEvent

/**
 * Maps Android KeyEvent codes to DuckStation DigitalController::Button indices.
 * Must match DigitalController::Button in third_party/duckstation/src/core/digital_controller.h.
 */
object DuckStationInputMapper {
    const val BTN_SELECT = 0
    const val BTN_L3 = 1
    const val BTN_R3 = 2
    const val BTN_START = 3
    const val BTN_UP = 4
    const val BTN_RIGHT = 5
    const val BTN_DOWN = 6
    const val BTN_LEFT = 7
    const val BTN_L2 = 8
    const val BTN_R2 = 9
    const val BTN_L1 = 10
    const val BTN_R1 = 11
    const val BTN_TRIANGLE = 12
    const val BTN_CIRCLE = 13
    const val BTN_CROSS = 14
    const val BTN_SQUARE = 15

    fun toDuckStationButtonIndex(keyCode: Int): Int? = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_SELECT -> BTN_SELECT
        KeyEvent.KEYCODE_BUTTON_THUMBL -> BTN_L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> BTN_R3
        KeyEvent.KEYCODE_BUTTON_START -> BTN_START
        KeyEvent.KEYCODE_DPAD_UP -> BTN_UP
        KeyEvent.KEYCODE_DPAD_RIGHT -> BTN_RIGHT
        KeyEvent.KEYCODE_DPAD_DOWN -> BTN_DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> BTN_LEFT
        KeyEvent.KEYCODE_BUTTON_L2 -> BTN_L2
        KeyEvent.KEYCODE_BUTTON_R2 -> BTN_R2
        KeyEvent.KEYCODE_BUTTON_L1 -> BTN_L1
        KeyEvent.KEYCODE_BUTTON_R1 -> BTN_R1
        KeyEvent.KEYCODE_BUTTON_X -> BTN_TRIANGLE
        KeyEvent.KEYCODE_BUTTON_A -> BTN_CIRCLE
        KeyEvent.KEYCODE_BUTTON_B -> BTN_CROSS
        KeyEvent.KEYCODE_BUTTON_Y -> BTN_SQUARE
        else -> null
    }
}
