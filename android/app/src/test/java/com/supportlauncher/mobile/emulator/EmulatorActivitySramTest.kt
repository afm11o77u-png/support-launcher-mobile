package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class EmulatorActivitySramTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun writeSramAtomically_createsFileWithoutLeavingTempFile() {
        val savesDir = tempFolder.newFolder("saves")
        val sramFile = File(savesDir, "game.srm")
        val data = byteArrayOf(1, 2, 3, 4, 5)

        EmulatorActivity.writeSramAtomically(sramFile, data)

        assertTrue(sramFile.isFile)
        assertArrayEquals(data, sramFile.readBytes())
        assertFalse(File(savesDir, "game.srm.tmp").exists())
    }

    @Test
    fun writeSramAtomically_replacesExistingFileSafely() {
        val savesDir = tempFolder.newFolder("saves")
        val sramFile = File(savesDir, "game.srm")
        sramFile.writeBytes(byteArrayOf(9, 9, 9))
        val updated = byteArrayOf(10, 20, 30, 40)

        EmulatorActivity.writeSramAtomically(sramFile, updated)

        assertTrue(sramFile.isFile)
        assertArrayEquals(updated, sramFile.readBytes())
        assertFalse(File(savesDir, "game.srm.tmp").exists())
    }
}
