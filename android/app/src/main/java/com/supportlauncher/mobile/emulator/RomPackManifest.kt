package com.supportlauncher.mobile.emulator

import org.json.JSONObject

data class RomPackEntry(
    val fileName: String,
    val fileId: String,
    val sha256: String,
    val size: Long,
    val count: Int,
    val console: EmulatorConsole,
)

data class RomPackCatalog(
    val fcRom: RomPackEntry,
    val fcBoxart: RomPackEntry,
    val sfcRom: RomPackEntry,
    val sfcBoxart: RomPackEntry,
    val psRom: RomPackEntry? = null,
    val psBoxart: RomPackEntry? = null,
)

object RomPackManifest {
    const val LATEST_JSON_FILE_ID = "1RdlI17Z2Wn98R_ZRcZxjbsB55RFn_JA7"

    val FALLBACK_CATALOG = RomPackCatalog(
        fcRom = RomPackEntry(
            fileName = "fc-roms-pack.7z",
            fileId = "1ichow5uBUJvlpH_0nUuf5Q_S2yiGrNj8",
            sha256 = "bb8627437ad4d8f9a675d4642dde7c75ff6a26c85c648ef076b199ebf95eedd5",
            size = 93054123L,
            count = 1059,
            console = EmulatorConsole.FC,
        ),
        fcBoxart = RomPackEntry(
            fileName = "fc-boxarts-pack.zip",
            fileId = "1Z0rF1XY30FCvuu5zVehiIuvM9dJy0YuB",
            sha256 = "cb859c96068efbd1d534afb58494815dda24250b534fcafa61b18c5b5d0b3090",
            size = 9932474L,
            count = 1009,
            console = EmulatorConsole.FC,
        ),
        sfcRom = RomPackEntry(
            fileName = "sfc-roms-pack.7z",
            fileId = "1qYKBXAWjtA5xTOAkVOU7_WrbpIxLPUi2",
            sha256 = "15342991ea4bf64490768bbcc35b353e9b23aa35fa09b7105d5cb9463c41c333",
            size = 1153020982L,
            count = 1448,
            console = EmulatorConsole.SFC,
        ),
        sfcBoxart = RomPackEntry(
            fileName = "sfc-boxarts-pack.zip",
            fileId = "1a-NC3_q3R_Pungv7QDmaBPTDzH2zFBPm",
            sha256 = "0bf37997cde941ae6798ecd0a99455c80576da05a630b2ec72400abfc982b709",
            size = 10285252L,
            count = 1436,
            console = EmulatorConsole.SFC,
        ),
    )

    fun buildPublicDownloadUrl(fileId: String): String =
        "https://drive.usercontent.google.com/download?id=$fileId&export=download&confirm=t"

    fun parseLatestJson(json: String): RomPackCatalog {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return FALLBACK_CATALOG
        return RomPackCatalog(
            fcRom = parseEntry(root.optJSONObject("romPack"), FALLBACK_CATALOG.fcRom),
            fcBoxart = parseEntry(root.optJSONObject("boxartPack"), FALLBACK_CATALOG.fcBoxart),
            sfcRom = parseEntry(root.optJSONObject("sfcRomPack"), FALLBACK_CATALOG.sfcRom),
            sfcBoxart = parseEntry(root.optJSONObject("sfcBoxartPack"), FALLBACK_CATALOG.sfcBoxart),
            psRom = parseOptionalEntry(root.optJSONObject("psRomPack"), EmulatorConsole.PS),
            psBoxart = parseOptionalEntry(root.optJSONObject("psBoxartPack"), EmulatorConsole.PS),
        )
    }

    private fun parseOptionalEntry(obj: JSONObject?, defaultConsole: EmulatorConsole): RomPackEntry? {
        if (obj == null) return null
        val fileId = obj.optString("fileId").trim()
        val sha256 = obj.optString("sha256").trim().lowercase()
        val fileName = obj.optString("fileName").trim()
        if (fileId.isEmpty() || sha256.isEmpty() || fileName.isEmpty()) return null
        return RomPackEntry(
            fileName = fileName,
            fileId = fileId,
            sha256 = sha256,
            size = obj.optLong("size", 0L).coerceAtLeast(0L),
            count = obj.optInt("count", 0).coerceAtLeast(0),
            console = EmulatorConsole.fromId(obj.optString("console")) ?: defaultConsole,
        )
    }

    private fun parseEntry(obj: JSONObject?, fallback: RomPackEntry): RomPackEntry {
        if (obj == null) return fallback
        val fileName = obj.optString("fileName").trim().ifEmpty { fallback.fileName }
        val fileId = obj.optString("fileId").trim().ifEmpty { fallback.fileId }
        val sha256 = obj.optString("sha256").trim().lowercase().ifEmpty { fallback.sha256 }
        val size = obj.optLong("size", fallback.size).takeIf { it > 0L } ?: fallback.size
        val count = obj.optInt("count", fallback.count).takeIf { it >= 0 } ?: fallback.count
        val console = EmulatorConsole.fromId(obj.optString("console")) ?: fallback.console
        return RomPackEntry(
            fileName = fileName,
            fileId = fileId,
            sha256 = sha256,
            size = size,
            count = count,
            console = console,
        )
    }
}
