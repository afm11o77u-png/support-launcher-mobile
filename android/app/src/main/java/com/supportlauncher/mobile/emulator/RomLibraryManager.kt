package com.supportlauncher.mobile.emulator

import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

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

    fun buildGamesStateJson(
        filesDir: File,
        prefs: EmulatorPrefs,
        nasPsGames: List<NasPsGame> = emptyList(),
    ): String {
        val favorites = prefs.getFavorites()
        val recent = prefs.getRecentMap()

        val packsObj = JSONObject()
        val romsArray = JSONArray()

        for (console in EmulatorConsole.entries) {
            val romDir = EmulatorPaths.romsDir(filesDir, console)
            val boxartDir = EmulatorPaths.boxartsDir(filesDir, console)
            val marker = EmulatorPaths.romMarkerFile(filesDir, console)
            val rawRomFiles = if (romDir.isDirectory) {
                romDir.listFiles()
                    ?.filter { f ->
                        f.isFile && f.extension.lowercase() in console.romExtensions
                    }
                    ?.sortedBy { formatDisplayTitle(it.name) }
                    ?: emptyList()
            } else {
                emptyList()
            }

            // For PS, hide individual disc files (.cue/.chd/.iso) that are already grouped into an .m3u playlist.
            val romFiles = if (console == EmulatorConsole.PS) {
                val m3uReferenced = rawRomFiles
                    .filter { it.extension.equals("m3u", ignoreCase = true) }
                    .flatMap { PsNasCatalog.parseM3uEntries(it) }
                    .toSet()
                rawRomFiles.filter {
                    it.extension.equals("m3u", ignoreCase = true) || it.name !in m3uReferenced
                }
            } else {
                rawRomFiles
            }

            val boxartFiles = if (boxartDir.isDirectory) {
                boxartDir.listFiles()?.filter { it.isFile && !it.name.startsWith(".") } ?: emptyList()
            } else {
                emptyList()
            }
            val boxartByStem = boxartFiles.associateBy { it.nameWithoutExtension }
            val boxartByLowerTitle = boxartFiles.associateBy {
                formatDisplayTitle(it.name).lowercase(Locale.ROOT)
            }

            val installedNasMap = if (console == EmulatorConsole.PS && romDir.isDirectory) {
                PsNasCatalog.readInstalledMap(romDir)
            } else {
                emptyMap()
            }
            val nasByGameId = nasPsGames.associateBy { it.gameId }
            val matchedNasGameIds = mutableSetOf<String>()

            val packInfo = JSONObject().apply {
                put("installed", romFiles.isNotEmpty())
                put("romCount", romFiles.size)
                put("boxartCount", boxartFiles.size)
                put("sha256", if (marker.isFile) marker.readText(Charsets.UTF_8).trim() else "")
            }
            packsObj.put(console.id, packInfo)

            for (romFile in romFiles) {
                val stem = romFile.nameWithoutExtension
                val displayTitle = formatDisplayTitle(romFile.name)
                val key = EmulatorPrefs.gameKey(console, romFile.name)
                val lastPlayed = recent[key] ?: 0L
                val sramExists = if (console == EmulatorConsole.PS) {
                    val psSaveDir = EmulatorPaths.savesDir(filesDir, console)
                    psSaveDir.listFiles()?.any { it.isFile && it.extension.equals("mcd", ignoreCase = true) } == true
                } else {
                    EmulatorPaths.sramFile(filesDir, console, romFile.name).isFile
                }

                var matchedNasGame: NasPsGame? = null
                if (console == EmulatorConsole.PS) {
                    val recordedId = installedNasMap.entries.firstOrNull { it.value == romFile.name }?.key
                    val baseStem = PsNasCatalog.stripDiscTag(stem)
                    matchedNasGame = recordedId?.let { nasByGameId[it] }
                        ?: nasByGameId[stem]
                        ?: nasByGameId[baseStem]
                    if (matchedNasGame != null) {
                        matchedNasGameIds.add(matchedNasGame.gameId)
                    }
                }

                val effectiveTitle = matchedNasGame?.title ?: displayTitle
                val boxart = boxartByStem[stem]
                    ?: matchedNasGame?.let { boxartByStem[it.gameId] }
                    ?: boxartByLowerTitle[effectiveTitle.lowercase(Locale.ROOT)]
                val boxartUrl = if (boxart != null) {
                    "https://appassets.androidplatform.net/boxarts/${console.id}/${Uri.encode(boxart.name)}"
                } else {
                    ""
                }

                romsArray.put(
                    JSONObject().apply {
                        put("console", console.id)
                        put("fileName", romFile.name)
                        put("title", effectiveTitle)
                        put("boxartUrl", boxartUrl)
                        put("isFavorite", key in favorites)
                        put("lastPlayedAt", lastPlayed)
                        put("hasSave", sramExists)
                        put("onDevice", true)
                        if (matchedNasGame != null) {
                            put("fromNas", true)
                            put("nasGameId", matchedNasGame.gameId)
                            put("sizeBytes", matchedNasGame.totalSizeBytes)
                        }
                    },
                )
            }

            if (console == EmulatorConsole.PS) {
                for (nasGame in nasPsGames) {
                    if (nasGame.gameId in matchedNasGameIds) continue
                    val syntheticFileName = "${nasGame.gameId}.nas"
                    val key = EmulatorPrefs.gameKey(EmulatorConsole.PS, syntheticFileName)
                    val boxart = boxartByStem[nasGame.gameId]
                        ?: boxartByLowerTitle[nasGame.title.lowercase(Locale.ROOT)]
                    val boxartUrl = if (boxart != null) {
                        "https://appassets.androidplatform.net/boxarts/ps/${Uri.encode(boxart.name)}"
                    } else {
                        ""
                    }
                    romsArray.put(
                        JSONObject().apply {
                            put("console", "ps")
                            put("fileName", syntheticFileName)
                            put("title", nasGame.title)
                            put("boxartUrl", boxartUrl)
                            put("isFavorite", key in favorites)
                            put("lastPlayedAt", 0L)
                            put("hasSave", false)
                            put("onDevice", false)
                            put("fromNas", true)
                            put("nasGameId", nasGame.gameId)
                            put("sizeBytes", nasGame.totalSizeBytes)
                        },
                    )
                }
            }
        }

        return JSONObject().apply {
            put("packs", packsObj)
            put("roms", romsArray)
        }.toString()
    }
}
