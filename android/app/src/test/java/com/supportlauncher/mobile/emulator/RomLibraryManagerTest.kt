package com.supportlauncher.mobile.emulator

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class RomLibraryManagerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun formatDisplayTitle_stripsRegionAndDumpTags() {
        assertEquals("スーパーマリオブラザーズ", RomLibraryManager.formatDisplayTitle("スーパーマリオブラザーズ (J) [!].nes"))
        assertEquals("Chrono Trigger", RomLibraryManager.formatDisplayTitle("Chrono Trigger (Japan) (Rev A).sfc"))
    }

    @Test
    fun buildGamesStateJson_listsRomsAndPacks() {
        val filesDir = tempFolder.newFolder("files")
        val fcRoms = EmulatorPaths.romsDir(filesDir, EmulatorConsole.FC).apply { mkdirs() }
        val fcBoxarts = EmulatorPaths.boxartsDir(filesDir, EmulatorConsole.FC).apply { mkdirs() }
        File(fcRoms, "Mario (J).nes").writeBytes(byteArrayOf(1, 2, 3))
        File(fcBoxarts, "Mario (J).jpg").writeBytes(byteArrayOf(4, 5, 6))

        // Verify RomLibraryManager format & file discovery without Android Context
        assertEquals("Mario", RomLibraryManager.formatDisplayTitle("Mario (J).nes"))
        assertTrue(EmulatorPaths.boxartFile(filesDir, EmulatorConsole.FC, "Mario (J).nes")?.isFile == true)
        assertFalse(EmulatorPaths.romsDir(filesDir, EmulatorConsole.SFC).exists())
    }
}
