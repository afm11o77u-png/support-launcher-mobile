package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PsNasCatalogTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun groupNasPsFiles_groupsMultiDiscAndSupportsArchivesAndRawFormats() {
        val files = listOf(
            NasRomFile("Xenogears (J) (Disc 2) [SLPS-01161].rar", 400_000_000L),
            NasRomFile("Xenogears (J) (Disc 1) [SLPS-01160].rar", 420_000_000L),
            NasRomFile("Arc the Lad (J) [SCPS-10008].rar", 350_000_000L),
            NasRomFile("Biohazard (J).chd", 310_000_000L),
            NasRomFile("Track01.bin", 300_000_000L),
            NasRomFile(".DS_Store", 4096L),
        )

        val games = PsNasCatalog.groupNasPsFiles(files)
        assertEquals(3, games.size)

        val arc = games.first { it.title == "Arc the Lad" }
        assertEquals(1, arc.files.size)
        assertEquals(350_000_000L, arc.totalSizeBytes)
        assertTrue(arc.hasArchive)

        val bio = games.first { it.title == "Biohazard" }
        assertEquals(1, bio.files.size)
        assertFalse(bio.hasArchive)

        val xeno = games.first { it.title == "Xenogears" }
        assertEquals(2, xeno.files.size)
        assertEquals("Xenogears (J) (Disc 1) [SLPS-01160].rar", xeno.files[0].fileName)
        assertEquals("Xenogears (J) (Disc 2) [SLPS-01161].rar", xeno.files[1].fileName)
        assertEquals(820_000_000L, xeno.totalSizeBytes)
    }

    @Test
    fun serializeAndParseCatalog_roundTrips() {
        val input = listOf(
            NasPsGame(
                gameId = "Xenogears (J)",
                title = "Xenogears",
                files = listOf(
                    NasRomFile("Xenogears (J) (Disc 1).rar", 1000L),
                    NasRomFile("Xenogears (J) (Disc 2).rar", 2000L),
                ),
                totalSizeBytes = 3000L,
                hasArchive = true,
            ),
        )
        val json = PsNasCatalog.serializeCatalog(input)
        val parsed = PsNasCatalog.parseCatalog(json)
        assertEquals(input, parsed)
    }

    @Test
    fun deleteLocalPsGame_deletesM3uCueAndBinsButPreservesSaves() {
        val filesDir = tempFolder.newFolder("files")
        val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }
        val psSavesDir = EmulatorPaths.savesDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }

        val mcd = File(psSavesDir, "shared_card_1.mcd").apply { writeText("save") }
        val d1Bin = File(psRomsDir, "Xeno Disc 1.bin").apply { writeText("bin1") }
        val d2Bin = File(psRomsDir, "Xeno Disc 2.bin").apply { writeText("bin2") }
        val d1Cue = File(psRomsDir, "Xeno Disc 1.cue").apply {
            writeText("FILE \"Xeno Disc 1.bin\" BINARY\n  TRACK 01 MODE2/2352\n")
        }
        val d2Cue = File(psRomsDir, "Xeno Disc 2.cue").apply {
            writeText("FILE \"Xeno Disc 2.bin\" BINARY\n  TRACK 01 MODE2/2352\n")
        }
        val m3u = File(psRomsDir, "Xeno.m3u").apply {
            writeText("Xeno Disc 1.cue\nXeno Disc 2.cue\n")
        }
        val otherChd = File(psRomsDir, "Other.chd").apply { writeText("other") }

        val deleted = PsNasCatalog.deleteLocalPsGame(filesDir, "Xeno.m3u")
        assertTrue(deleted)
        assertFalse(m3u.exists())
        assertFalse(d1Cue.exists())
        assertFalse(d2Cue.exists())
        assertFalse(d1Bin.exists())
        assertFalse(d2Bin.exists())
        assertTrue(otherChd.exists())
        assertTrue(mcd.exists())
    }

    @Test
    fun nasConfig_candidateHosts_ordersAndDeduplicates() {
        val cfg = NasConfig("192.168.1.3", "100.96.151.51", "Public", "ROM(PS)", "user", "pass")
        assertEquals(listOf("192.168.1.3", "100.96.151.51"), cfg.candidateHosts())

        val dup = NasConfig("192.168.1.3", "192.168.1.3", "Public", "ROM(PS)", "", "")
        assertEquals(listOf("192.168.1.3"), dup.candidateHosts())
    }
}
