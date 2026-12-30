package com.supportlauncher.mobile.emulator

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Mesen2InputMapperTest {
    @Test
    fun `maps NES buttons and dpad keys to Mesen2 button indices`() {
        assertEquals(Mesen2InputMapper.BTN_A, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(Mesen2InputMapper.BTN_A, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_DPAD_CENTER))
        assertEquals(Mesen2InputMapper.BTN_B, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(Mesen2InputMapper.BTN_SELECT, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_BUTTON_SELECT))
        assertEquals(Mesen2InputMapper.BTN_START, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_BUTTON_START))
        assertEquals(Mesen2InputMapper.BTN_UP, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(Mesen2InputMapper.BTN_DOWN, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(Mesen2InputMapper.BTN_LEFT, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(Mesen2InputMapper.BTN_RIGHT, Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertNull(Mesen2InputMapper.toMesenButtonIndex(KeyEvent.KEYCODE_VOLUME_UP))
    }

    @Test
    fun `normalizes FC emulator engine with FCEUmm as default`() {
        assertEquals(EmulatorPrefs.ENGINE_FCEUMM, EmulatorPrefs.normalizeFcEmulatorEngine(null))
        assertEquals(EmulatorPrefs.ENGINE_FCEUMM, EmulatorPrefs.normalizeFcEmulatorEngine(""))
        assertEquals(EmulatorPrefs.ENGINE_FCEUMM, EmulatorPrefs.normalizeFcEmulatorEngine("fceumm"))
        assertEquals(EmulatorPrefs.ENGINE_FCEUMM, EmulatorPrefs.normalizeFcEmulatorEngine("unknown"))
        assertEquals(EmulatorPrefs.ENGINE_MESEN2, EmulatorPrefs.normalizeFcEmulatorEngine("mesen2"))
        assertEquals(EmulatorPrefs.ENGINE_MESEN2, EmulatorPrefs.normalizeFcEmulatorEngine("  MESEN2 "))
    }
}
