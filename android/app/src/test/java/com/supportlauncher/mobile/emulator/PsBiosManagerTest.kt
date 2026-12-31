package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PsBiosManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun isValidBiosSize_accepts512KbAndRejectsTooSmall() {
        assertFalse(PsBiosManager.isValidBiosSize(0L))
        assertFalse(PsBiosManager.isValidBiosSize(1024L))
        assertTrue(PsBiosManager.isValidBiosSize(512L * 1024L))
        assertTrue(PsBiosManager.isValidBiosSize(4L * 1024L * 1024L))
    }

    @Test
    fun hasAnyBios_and_formatBiosStatus_reflectDirectoryContents() {
        val filesDir = tempFolder.newFolder("files")
        assertFalse(PsBiosManager.hasAnyBios(filesDir))
        assertTrue(PsBiosManager.formatBiosStatus(filesDir).contains("未導入"))

        val biosDir = EmulatorPaths.psBiosDir(filesDir).apply { mkdirs() }
        File(biosDir, "scph5501.bin").writeBytes(ByteArray(512 * 1024))

        assertTrue(PsBiosManager.hasAnyBios(filesDir))
        val status = PsBiosManager.formatBiosStatus(filesDir)
        assertTrue(status.contains("導入済み"))
        assertTrue(status.contains("scph5501.bin"))
    }

    @Test
    fun sanitizeFileName_stripsPathsAndDefaultsOnInvalid() {
        assertEquals("scph5500.bin", PsBiosManager.sanitizeFileName("/storage/emulated/0/Download/scph5500.bin"))
        assertEquals("scph5501.bin", PsBiosManager.sanitizeFileName("../bad.bin"))
        assertEquals("scph5501.bin", PsBiosManager.sanitizeFileName("  "))
    }

    @Test
    fun emulatorConsole_recognizesPsExtensions() {
        assertEquals(EmulatorConsole.PS, EmulatorConsole.fromId("ps"))
        assertEquals(EmulatorConsole.PS, EmulatorConsole.fromFileName("game.cue"))
        assertEquals(EmulatorConsole.PS, EmulatorConsole.fromFileName("game.chd"))
        assertEquals(EmulatorConsole.PS, EmulatorConsole.fromFileName("game.iso"))
        assertEquals(EmulatorConsole.PS, EmulatorConsole.fromFileName("disc.m3u"))
    }
}
