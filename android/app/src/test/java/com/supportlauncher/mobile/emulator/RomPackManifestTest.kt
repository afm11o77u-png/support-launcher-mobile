package com.supportlauncher.mobile.emulator

import org.junit.Assert.assertEquals
import org.junit.Test

class RomPackManifestTest {
    @Test
    fun parseLatestJson_readsAllPacks() {
        val json = """
            {
              "romPack": {
                "fileName": "fc-roms-v2.7z",
                "fileId": "fc_id_2",
                "sha256": "AA11",
                "size": 12345,
                "count": 100,
                "console": "FC"
              },
              "boxartPack": {
                "fileName": "fc-boxarts-v2.zip",
                "fileId": "fc_box_2",
                "sha256": "BB22",
                "size": 2345,
                "count": 90,
                "console": "FC"
              },
              "sfcRomPack": {
                "fileName": "sfc-roms-v2.7z",
                "fileId": "sfc_id_2",
                "sha256": "CC33",
                "size": 99999,
                "count": 200,
                "console": "SFC"
              },
              "sfcBoxartPack": {
                "fileName": "sfc-boxarts-v2.zip",
                "fileId": "sfc_box_2",
                "sha256": "DD44",
                "size": 4567,
                "count": 180,
                "console": "SFC"
              }
            }
        """.trimIndent()

        val catalog = RomPackManifest.parseLatestJson(json)
        assertEquals("fc_id_2", catalog.fcRom.fileId)
        assertEquals("aa11", catalog.fcRom.sha256)
        assertEquals(EmulatorConsole.FC, catalog.fcRom.console)
        assertEquals("sfc_id_2", catalog.sfcRom.fileId)
        assertEquals(200, catalog.sfcRom.count)
        assertEquals("sfc_box_2", catalog.sfcBoxart.fileId)
    }

    @Test
    fun parseLatestJson_fallsBackOnMalformedJson() {
        val catalog = RomPackManifest.parseLatestJson("not-json")
        assertEquals("1ichow5uBUJvlpH_0nUuf5Q_S2yiGrNj8", catalog.fcRom.fileId)
        assertEquals("1Z0rF1XY30FCvuu5zVehiIuvM9dJy0YuB", catalog.fcBoxart.fileId)
        assertEquals("1qYKBXAWjtA5xTOAkVOU7_WrbpIxLPUi2", catalog.sfcRom.fileId)
        assertEquals("1a-NC3_q3R_Pungv7QDmaBPTDzH2zFBPm", catalog.sfcBoxart.fileId)
    }

    @Test
    fun buildPublicDownloadUrl_usesUsercontentEndpoint() {
        val url = RomPackManifest.buildPublicDownloadUrl("FILE123")
        assertEquals("https://drive.usercontent.google.com/download?id=FILE123&export=download&confirm=t", url)
    }
}
