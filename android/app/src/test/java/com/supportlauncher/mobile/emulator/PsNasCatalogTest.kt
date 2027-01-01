package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class PsNasCatalogTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun buildCatalogFromFolders_buildsOneGamePerFolderWithJapaneseNamesAndBoxart() {
        val folders = listOf(
            NasFolderListing(
                folderName = "ゼノギアス",
                files = listOf(
                    NasRomFile("ゼノギアス (Disc 2).chd", 400_000_000L),
                    NasRomFile("ゼノギアス (Disc 1).chd", 420_000_000L),
                    NasRomFile("ゼノギアス.m3u", 128L),
                    NasRomFile("ゼノギアス.png", 150_000L),
                ),
            ),
            NasFolderListing(
                folderName = "アークザラッド",
                files = listOf(
                    NasRomFile("アークザラッド.chd", 310_000_000L),
                    NasRomFile("アークザラッド.png", 120_000L),
                ),
            ),
            NasFolderListing(
                folderName = "バイオハザード2 クレア編",
                files = listOf(
                    NasRomFile("バイオハザード2 クレア編.cue", 512L),
                    NasRomFile("バイオハザード2 クレア編.bin", 500_000_000L),
                    NasRomFile("バイオハザード2 クレア編.png", 130_000L),
                ),
            ),
            NasFolderListing(
                folderName = "YAKATA",
                files = listOf(
                    NasRomFile("YAKATA.iso", 350_000_000L),
                ),
            ),
            NasFolderListing(
                folderName = "@eaDir",
                files = listOf(NasRomFile("junk.chd", 100L)),
            ),
            NasFolderListing(
                folderName = "画像だけフォルダ",
                files = listOf(NasRomFile("画像だけフォルダ.png", 100_000L)),
            ),
        )

        val games = PsNasCatalog.buildCatalogFromFolders(folders)
        assertEquals(4, games.size)

        val xeno = games.first { it.gameId == "ゼノギアス" }
        assertEquals("ゼノギアス", xeno.title)
        assertEquals("ゼノギアス", xeno.folderName)
        assertEquals("ゼノギアス.m3u", xeno.launchFileName)
        assertEquals("ゼノギアス.png", xeno.boxartFileName)
        assertEquals(3, xeno.files.size)
        assertEquals(820_000_128L, xeno.totalSizeBytes)

        val arc = games.first { it.gameId == "アークザラッド" }
        assertEquals("アークザラッド.chd", arc.launchFileName)
        assertEquals("アークザラッド.png", arc.boxartFileName)
        assertEquals(1, arc.files.size)

        val bio2 = games.first { it.gameId == "バイオハザード2 クレア編" }
        assertEquals("バイオハザード2 クレア編.cue", bio2.launchFileName)
        assertEquals(2, bio2.files.size)

        val yakata = games.first { it.gameId == "YAKATA" }
        assertEquals("YAKATA.iso", yakata.launchFileName)
        assertNull(yakata.boxartFileName)
    }

    @Test
    fun selectLaunchFileName_prioritizesM3uThenChdThenCueThenIso() {
        assertEquals(
            "ゼノギアス.m3u",
            PsNasCatalog.selectLaunchFileName(
                listOf("ゼノギアス (Disc 1).chd", "ゼノギアス (Disc 2).chd", "ゼノギアス.m3u"),
                preferredStem = "ゼノギアス",
            ),
        )
        assertEquals(
            "バイオハザード.chd",
            PsNasCatalog.selectLaunchFileName(
                listOf("バイオハザード.cue", "バイオハザード.chd"),
                preferredStem = "バイオハザード",
            ),
        )
        assertEquals(
            "Game.cue",
            PsNasCatalog.selectLaunchFileName(
                listOf("Game.bin", "Game.iso", "Game.cue"),
                preferredStem = "Game",
            ),
        )
        assertEquals(
            "YAKATA.iso",
            PsNasCatalog.selectLaunchFileName(
                listOf("YAKATA.iso"),
                preferredStem = "YAKATA",
            ),
        )
        assertNull(PsNasCatalog.selectLaunchFileName(listOf("cover.png", "readme.txt")))
    }

    @Test
    fun serializeAndParseCatalog_roundTripsVersion2AndRejectsVersion1() {
        val input = listOf(
            NasPsGame(
                gameId = "ゼノギアス",
                title = "ゼノギアス",
                folderName = "ゼノギアス",
                files = listOf(
                    NasRomFile("ゼノギアス.m3u", 100L),
                    NasRomFile("ゼノギアス (Disc 1).chd", 1000L),
                    NasRomFile("ゼノギアス (Disc 2).chd", 2000L),
                ),
                boxartFileName = "ゼノギアス.png",
                launchFileName = "ゼノギアス.m3u",
                totalSizeBytes = 3100L,
            ),
        )
        val json = PsNasCatalog.serializeCatalog(input)
        val parsed = PsNasCatalog.parseCatalog(json)
        assertEquals(input, parsed)

        val legacyV1 = """{"version":1,"games":[{"gameId":"Old","title":"Old","files":[{"fileName":"Old.rar","sizeBytes":100}]}]}"""
        assertTrue(PsNasCatalog.parseCatalog(legacyV1).isEmpty())
    }

    @Test
    fun deleteLocalPsGame_deletesM3uCueAndBinsButPreservesSavesAndBoxarts() {
        val filesDir = tempFolder.newFolder("files")
        val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }
        val psSavesDir = EmulatorPaths.savesDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }
        val psBoxartsDir = EmulatorPaths.boxartsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }

        val mcd = File(psSavesDir, "shared_card_1.mcd").apply { writeText("save") }
        val boxart = File(psBoxartsDir, "ゼノギアス.png").apply { writeText("png") }
        val d1Chd = File(psRomsDir, "ゼノギアス (Disc 1).chd").apply { writeText("chd1") }
        val d2Chd = File(psRomsDir, "ゼノギアス (Disc 2).chd").apply { writeText("chd2") }
        val m3u = File(psRomsDir, "ゼノギアス.m3u").apply {
            writeText("ゼノギアス (Disc 1).chd\nゼノギアス (Disc 2).chd\n")
        }
        val otherChd = File(psRomsDir, "Other.chd").apply { writeText("other") }

        val deleted = PsNasCatalog.deleteLocalPsGame(filesDir, "ゼノギアス.m3u")
        assertTrue(deleted)
        assertFalse(m3u.exists())
        assertFalse(d1Chd.exists())
        assertFalse(d2Chd.exists())
        assertTrue(otherChd.exists())
        assertTrue(mcd.exists())
        assertTrue(boxart.exists())
    }

    @Test
    fun nasConfig_candidateHosts_ordersAndDeduplicates() {
        val cfg = NasConfig("192.168.1.3", "100.96.151.51", "Public", "整理済みROM", "user", "pass")
        assertEquals(listOf("192.168.1.3", "100.96.151.51"), cfg.candidateHosts())

        val dup = NasConfig("192.168.1.3", "192.168.1.3", "Public", "整理済みROM", "", "")
        assertEquals(listOf("192.168.1.3"), dup.candidateHosts())
    }
}
