package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PsMenuLogicTest {

    @Test
    fun nextSpeedMultiplier_cycles1to2to3to1() {
        assertEquals(2, PsMenuLogic.nextSpeedMultiplier(1))
        assertEquals(3, PsMenuLogic.nextSpeedMultiplier(2))
        assertEquals(1, PsMenuLogic.nextSpeedMultiplier(3))
        assertEquals(1, PsMenuLogic.nextSpeedMultiplier(0))
        assertEquals(1, PsMenuLogic.nextSpeedMultiplier(99))
    }

    @Test
    fun buildStateFileName_usesSerialAndSlotInStandardDuckStationFormat() {
        assertEquals(
            "SLPS-01160_1.sav",
            PsMenuLogic.buildStateFileName("SLPS-01160", "Xenogears.m3u", 1),
        )
        assertEquals(
            "SLUS-00664_3.sav",
            PsMenuLogic.buildStateFileName(" SLUS-00664 ", "Xenogears (USA).m3u", 3),
        )
    }

    @Test
    fun buildStateFileName_fallsBackToSanitizedRomStemWhenSerialMissing() {
        assertEquals(
            "Xenogears_2.sav",
            PsMenuLogic.buildStateFileName(null, "Xenogears.m3u", 2),
        )
        assertEquals(
            "Game_1_1.sav",
            PsMenuLogic.buildStateFileName("   ", "Game:1.cue", 1),
        )
    }

    @Test
    fun buildStateFileName_rejectsOutOfRangeSlot() {
        assertThrows(IllegalArgumentException::class.java) {
            PsMenuLogic.buildStateFileName("SLPS-01160", "Xenogears.m3u", 0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            PsMenuLogic.buildStateFileName("SLPS-01160", "Xenogears.m3u", 11)
        }
    }

    @Test
    fun parseM3uDiscEntries_ignoresCommentsAndBlankLines() {
        val m3u = """
            #EXTM3U
            # Xenogears discs
            
            Xenogears (Disc 1).chd
              Xenogears (Disc 2).chd  
            # trailing comment
        """.trimIndent()

        assertEquals(
            listOf("Xenogears (Disc 1).chd", "Xenogears (Disc 2).chd"),
            PsMenuLogic.parseM3uDiscEntries(m3u),
        )
    }

    @Test
    fun formatDiscListLabels_marksCurrentDiscAndStripsPaths() {
        val labels = PsMenuLogic.formatDiscListLabels(
            listOf("discs/Xenogears (Disc 1).chd", "discs\\Xenogears (Disc 2).chd"),
            currentIndex = 1,
        )
        assertEquals(
            listOf(
                "ディスク 1: Xenogears (Disc 1).chd",
                "ディスク 2: Xenogears (Disc 2).chd [挿入中]",
            ),
            labels,
        )
    }

    @Test
    fun formatDiscMenuLabel_showsCurrentDiscNumberWhenMultiDisc() {
        assertEquals("ディスク交換 (現在: ディスク 1/2)", PsMenuLogic.formatDiscMenuLabel(2, 0))
        assertEquals("ディスク交換 (現在: ディスク 2/2)", PsMenuLogic.formatDiscMenuLabel(2, 1))
        assertEquals("ディスク交換 (単一ディスク)", PsMenuLogic.formatDiscMenuLabel(1, 0))
        assertEquals("ディスク交換 (単一ディスク)", PsMenuLogic.formatDiscMenuLabel(0, 0))
    }

    @Test
    fun formatPauseMenuLabel_togglesPauseAndResume() {
        assertEquals("一時停止", PsMenuLogic.formatPauseMenuLabel(false))
        assertEquals("再開", PsMenuLogic.formatPauseMenuLabel(true))
    }
}
