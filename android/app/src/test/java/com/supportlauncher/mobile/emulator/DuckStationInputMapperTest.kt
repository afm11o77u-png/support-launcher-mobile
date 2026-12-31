package com.supportlauncher.mobile.emulator

import android.view.KeyEvent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DuckStationInputMapperTest {
    @Test
    fun toDuckStationButtonIndex_mapsAllPsButtons() {
        assertEquals(DuckStationInputMapper.BTN_CIRCLE, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_A))
        assertEquals(DuckStationInputMapper.BTN_CROSS, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_B))
        assertEquals(DuckStationInputMapper.BTN_TRIANGLE, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(DuckStationInputMapper.BTN_SQUARE, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_Y))
        assertEquals(DuckStationInputMapper.BTN_L1, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_L1))
        assertEquals(DuckStationInputMapper.BTN_R1, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_R1))
        assertEquals(DuckStationInputMapper.BTN_L2, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_L2))
        assertEquals(DuckStationInputMapper.BTN_R2, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_R2))
        assertEquals(DuckStationInputMapper.BTN_START, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_START))
        assertEquals(DuckStationInputMapper.BTN_SELECT, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_BUTTON_SELECT))
        assertEquals(DuckStationInputMapper.BTN_UP, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_DPAD_UP))
        assertEquals(DuckStationInputMapper.BTN_DOWN, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_DPAD_DOWN))
        assertEquals(DuckStationInputMapper.BTN_LEFT, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_DPAD_LEFT))
        assertEquals(DuckStationInputMapper.BTN_RIGHT, DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_DPAD_RIGHT))
        assertNull(DuckStationInputMapper.toDuckStationButtonIndex(KeyEvent.KEYCODE_VOLUME_UP))
    }
}
