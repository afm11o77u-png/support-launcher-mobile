package com.supportlauncher.mobile.emulator

import android.view.InputDevice
import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GamepadInputMapperTest {
    @Test
    fun isGamepadKey_recognizesButtonsAndGamepadDpad() {
        assertTrue(GamepadInputMapper.isGamepadKey(KeyEvent.KEYCODE_BUTTON_A, InputDevice.SOURCE_GAMEPAD))
        assertTrue(GamepadInputMapper.isGamepadKey(KeyEvent.KEYCODE_DPAD_LEFT, InputDevice.SOURCE_GAMEPAD))
        assertFalse(GamepadInputMapper.isGamepadKey(KeyEvent.KEYCODE_DPAD_LEFT, InputDevice.SOURCE_KEYBOARD))
        assertFalse(GamepadInputMapper.isGamepadKey(KeyEvent.KEYCODE_VOLUME_UP, InputDevice.SOURCE_ANY))
    }

    @Test
    fun mapKeyCode_mapsShoulderAndCenter() {
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L1, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R1, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(KeyEvent.KEYCODE_BUTTON_X, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_BUTTON_L2, EmulatorConsole.PS))
        assertEquals(KeyEvent.KEYCODE_BUTTON_R2, GamepadInputMapper.mapKeyCode(KeyEvent.KEYCODE_BUTTON_R2, EmulatorConsole.PS))
    }

    @Test
    fun resolvePort_handlesZeroAndPositiveControllerNumbers() {
        assertEquals(0, GamepadInputMapper.resolvePort(0))
        assertEquals(0, GamepadInputMapper.resolvePort(1))
        assertEquals(1, GamepadInputMapper.resolvePort(2))
    }

    @Test
    fun dpadKeysFromAxes_respectsDeadzone() {
        assertEquals(emptySet<Int>(), GamepadInputMapper.dpadKeysFromAxes(0.1f, -0.2f))
        assertEquals(
            setOf(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_DOWN),
            GamepadInputMapper.dpadKeysFromAxes(-0.8f, 0.9f),
        )
    }
}
