package com.supportlauncher.mobile.emulator

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

object RomLibraryManager {
    private val TAG_BRACKET_REGEX = Regex("""\s*[\(\[][^\)\]]*[\)\]]""")
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")

    fun formatDisplayTitle(fileName: String): String {
        val stem = fileName.substringBeforeLast('.').trim()
        if (stem.isEmpty()) return ""
        val cleaned = TAG_BRACKET_REGEX.replace(stem, " ")
        val collapsed = MULTI_SPACE_REGEX.replace(cleaned, " ").trim()
        return collapsed.ifEmpty { stem }
    }

    fun buildGamesStateJson(filesDir: File, prefs: EmulatorPrefs): String {
        val favorites = prefs.getFavorites()
        val recent = prefs.getRecentMap()

        val packsObj = JSONObject()
        val romsArray = JSONArray()

        for (console in EmulatorConsole.entries) {
            val romDir = EmulatorPaths.romsDir(filesDir, console)
            val boxartDir = EmulatorPaths.boxartsDir(filesDir, console)
            val marker = EmulatorPaths.romMarkerFile(filesDir, console)
            val romFiles = if (romDir.isDirectory) {
                romDir.listFiles()
                    ?.filter { f ->
                        f.isFile && f.extension.lowercase() in console.romExtensions
                    }
                    ?.sortedBy { formatDisplayTitle(it.name) }
                    ?: emptyList()
            } else {
                emptyList()
            }

            val boxartFiles = if (boxartDir.isDirectory) {
                boxartDir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: emptyList()
            } else {
                emptyList()
            }
            val boxartByStem = boxartFiles.associateBy { it.nameWithoutExtension }

            val packInfo = JSONObject().apply {
                put("installed", romFiles.isNotEmpty())
                put("romCount", romFiles.size)
                put("boxartCount", boxartFiles.size)
                put("sha256", if (marker.isFile) marker.readText(Charsets.UTF_8).trim() else "")
            }
            packsObj.put(console.id, packInfo)

            for (romFile in romFiles) {
                val stem = romFile.nameWithoutExtension
                val boxart = boxartByStem[stem]
                val boxartUrl = if (boxart != null) {
                    "https://appassets.androidplatform.net/boxarts/${console.id}/${Uri.encode(boxart.name)}"
                } else {
                    ""
                }
                val key = EmulatorPrefs.gameKey(console, romFile.name)
                val lastPlayed = recent[key] ?: 0L
                val sramExists = if (console == EmulatorConsole.PS) {
                    val psSaveDir = EmulatorPaths.savesDir(filesDir, console)
                    psSaveDir.listFiles()?.any { it.isFile && it.extension.equals("mcd", ignoreCase = true) } == true
                } else {
                    EmulatorPaths.sramFile(filesDir, console, romFile.name).isFile
                }

                romsArray.put(
                    JSONObject().apply {
                        put("console", console.id)
                        put("fileName", romFile.name)
                        put("title", formatDisplayTitle(romFile.name))
                        put("boxartUrl", boxartUrl)
                        put("isFavorite", key in favorites)
                        put("lastPlayedAt", lastPlayed)
                        put("hasSave", sramExists)
                    },
                )
            }
        }

        return JSONObject().apply {
            put("packs", packsObj)
            put("roms", romsArray)
        }.toString()
    }
}
