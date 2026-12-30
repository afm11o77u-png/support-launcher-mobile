package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Test

class EmulatorPrefsRunAheadTest {

    @Test
    fun normalizeSfcRunAheadFramesClampsToSupportedRange() {
        assertEquals(EmulatorPrefs.RUN_AHEAD_OFF, EmulatorPrefs.normalizeSfcRunAheadFrames(-1))
        assertEquals(EmulatorPrefs.RUN_AHEAD_OFF, EmulatorPrefs.normalizeSfcRunAheadFrames(0))
        assertEquals(EmulatorPrefs.RUN_AHEAD_1_FRAME, EmulatorPrefs.normalizeSfcRunAheadFrames(1))
        assertEquals(EmulatorPrefs.RUN_AHEAD_2_FRAMES, EmulatorPrefs.normalizeSfcRunAheadFrames(2))
        assertEquals(EmulatorPrefs.RUN_AHEAD_2_FRAMES, EmulatorPrefs.normalizeSfcRunAheadFrames(3))
        assertEquals(EmulatorPrefs.RUN_AHEAD_2_FRAMES, EmulatorPrefs.normalizeSfcRunAheadFrames(99))
    }

    @Test
    fun runAheadLabelReturnsExpectedJapaneseLabels() {
        assertEquals("オフ", EmulatorPrefs.runAheadLabel(EmulatorPrefs.RUN_AHEAD_OFF))
        assertEquals("1フレーム", EmulatorPrefs.runAheadLabel(EmulatorPrefs.RUN_AHEAD_1_FRAME))
        assertEquals("2フレーム", EmulatorPrefs.runAheadLabel(EmulatorPrefs.RUN_AHEAD_2_FRAMES))
        assertEquals("オフ", EmulatorPrefs.runAheadLabel(-5))
        assertEquals("2フレーム", EmulatorPrefs.runAheadLabel(5))
    }
}
