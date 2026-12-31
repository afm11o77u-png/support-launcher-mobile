package com.supportlauncher.mobile.emulator

import android.view.InputDevice
import android.view.KeyEvent

object GamepadInputMapper {
    private val GAMEPAD_KEYCODES = setOf(
        KeyEvent.KEYCODE_DPAD_UP,
        KeyEvent.KEYCODE_DPAD_DOWN,
        KeyEvent.KEYCODE_DPAD_LEFT,
        KeyEvent.KEYCODE_DPAD_RIGHT,
        KeyEvent.KEYCODE_DPAD_CENTER,
        KeyEvent.KEYCODE_BUTTON_A,
        KeyEvent.KEYCODE_BUTTON_B,
        KeyEvent.KEYCODE_BUTTON_X,
        KeyEvent.KEYCODE_BUTTON_Y,
        KeyEvent.KEYCODE_BUTTON_L1,
        KeyEvent.KEYCODE_BUTTON_R1,
        KeyEvent.KEYCODE_BUTTON_L2,
        KeyEvent.KEYCODE_BUTTON_R2,
        KeyEvent.KEYCODE_BUTTON_SELECT,
        KeyEvent.KEYCODE_BUTTON_START,
        KeyEvent.KEYCODE_BUTTON_THUMBL,
        KeyEvent.KEYCODE_BUTTON_THUMBR,
    )

    fun isGamepadKey(keyCode: Int, source: Int): Boolean {
        if (keyCode !in GAMEPAD_KEYCODES) return false
        if (keyCode == KeyEvent.KEYCODE_DPAD_UP ||
            keyCode == KeyEvent.KEYCODE_DPAD_DOWN ||
            keyCode == KeyEvent.KEYCODE_DPAD_LEFT ||
            keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            keyCode == KeyEvent.KEYCODE_DPAD_CENTER
        ) {
            return (source and InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD ||
                (source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK ||
                (source and InputDevice.SOURCE_DPAD) == InputDevice.SOURCE_DPAD
        }
        return true
    }

    fun mapKeyCode(keyCode: Int): Int = mapKeyCode(keyCode, null)

    fun mapKeyCode(keyCode: Int, console: EmulatorConsole?): Int = when (keyCode) {
        KeyEvent.KEYCODE_DPAD_CENTER -> KeyEvent.KEYCODE_BUTTON_A
        KeyEvent.KEYCODE_BUTTON_L2 -> if (console == EmulatorConsole.PS) KeyEvent.KEYCODE_BUTTON_L2 else KeyEvent.KEYCODE_BUTTON_L1
        KeyEvent.KEYCODE_BUTTON_R2 -> if (console == EmulatorConsole.PS) KeyEvent.KEYCODE_BUTTON_R2 else KeyEvent.KEYCODE_BUTTON_R1
        else -> keyCode
    }

    fun resolvePort(controllerNumber: Int): Int =
        if (controllerNumber <= 0) 0 else (controllerNumber - 1).coerceIn(0, 3)

    fun dpadKeysFromAxes(axisX: Float, axisY: Float, deadzone: Float = 0.5f): Set<Int> {
        val keys = mutableSetOf<Int>()
        if (axisX <= -deadzone) keys.add(KeyEvent.KEYCODE_DPAD_LEFT)
        else if (axisX >= deadzone) keys.add(KeyEvent.KEYCODE_DPAD_RIGHT)
        if (axisY <= -deadzone) keys.add(KeyEvent.KEYCODE_DPAD_UP)
        else if (axisY >= deadzone) keys.add(KeyEvent.KEYCODE_DPAD_DOWN)
        return keys
    }
}
