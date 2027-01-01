package com.supportlauncher.mobile.emulator

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class NasRomFile(
    val fileName: String,
    val sizeBytes: Long,
)

data class NasFolderListing(
    val folderName: String,
    val files: List<NasRomFile>,
)

data class NasPsGame(
    val gameId: String,
    val title: String,
    val folderName: String,
    val files: List<NasRomFile>,
    val boxartFileName: String? = null,
    val launchFileName: String? = null,
    val totalSizeBytes: Long,
)

object PsNasCatalog {
    val NAS_ROM_EXTENSIONS = setOf("m3u", "chd", "cue", "bin", "iso", "img", "sub")
    val LAUNCHABLE_EXTENSIONS = setOf("m3u", "chd", "cue", "iso")

    private const val CATALOG_VERSION = 2
    private const val INSTALLED_MANIFEST_FILE = ".nas_installed.json"
    private const val SPACE_HEADROOM_BYTES = 100L * 1024L * 1024L

    private val DISC_TAG_REGEX = Regex("""\s*[\(\[]\s*(?:disc|disk)\s*(\d+)\s*[\)\]]""", RegexOption.IGNORE_CASE)
    private val SERIAL_TAG_REGEX = Regex("""\s*[\(\[]\s*[A-Z]{4}[-_ ]?\d{4,6}\s*[\)\]]""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s{2,}""")
    private val CUE_FILE_REGEX = Regex("""^\s*FILE\s+"([^"]+)"\s+""", RegexOption.IGNORE_CASE)

    fun extractDiscNumber(stem: String): Int {
        val match = DISC_TAG_REGEX.find(stem) ?: return 0
        return match.groupValues.getOrNull(1)?.toIntOrNull() ?: 0
    }

    fun stripDiscTag(stem: String): String {
        val noDisc = DISC_TAG_REGEX.replace(stem, " ")
        val noSerial = SERIAL_TAG_REGEX.replace(noDisc, " ")
        return MULTI_SPACE_REGEX.replace(noSerial, " ").trim()
    }

    fun isSkippableFolderName(folderName: String): Boolean {
        val trimmed = folderName.trim()
        return trimmed.isEmpty() ||
            trimmed == "." ||
            trimmed == ".." ||
            trimmed.startsWith(".") ||
            trimmed == "@eaDir" ||
            trimmed.equals("#recycle", ignoreCase = true)
    }

    /**
     * Selects the launch file inside a game folder:
     * 1. .m3u (preferring <preferredStem>.m3u)
     * 2. .chd (preferring <preferredStem>.chd, else lowest disc number)
     * 3. .cue (preferring <preferredStem>.cue, else lowest disc number)
     * 4. .iso (preferring <preferredStem>.iso, else lowest disc number)
     */
    fun selectLaunchFileName(fileNames: List<String>, preferredStem: String? = null): String? {
        val cleanNames = fileNames.map { it.trim() }.filter { it.isNotEmpty() }
        if (cleanNames.isEmpty()) return null

        val preferred = preferredStem?.trim()?.takeIf { it.isNotEmpty() }
        val priority = listOf("m3u", "chd", "cue", "iso")
        for (ext in priority) {
            val candidates = cleanNames
                .filter { it.substringAfterLast('.', "").lowercase(Locale.ROOT) == ext }
                .sortedWith(
                    compareBy<String> { extractDiscNumber(it.substringBeforeLast('.')) }
                        .thenBy { it.lowercase(Locale.ROOT) },
                )
            if (candidates.isNotEmpty()) {
                if (preferred != null) {
                    val exact = candidates.firstOrNull {
                        it.substringBeforeLast('.').equals(preferred, ignoreCase = true)
                    }
                    if (exact != null) return exact
                }
                return candidates.first()
            }
        }
        return null
    }

    /**
     * Builds the PS game catalog from 1-folder-per-game listings under `整理済みROM`.
     * Folder name is used directly as the game title and gameId.
     */
    fun buildCatalogFromFolders(folders: List<NasFolderListing>): List<NasPsGame> {
        val games = mutableListOf<NasPsGame>()
        for (folder in folders) {
            val folderName = folder.folderName.trim()
            if (isSkippableFolderName(folderName)) continue

            val visibleFiles = folder.files.filter { file ->
                val name = file.fileName.trim()
                name.isNotEmpty() && !name.startsWith(".")
            }

            val romFiles = visibleFiles.filter { file ->
                val ext = file.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                ext in NAS_ROM_EXTENSIONS
            }.sortedWith(
                compareBy<NasRomFile> {
                    val ext = it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                    if (ext == "m3u") 0 else 1
                }.thenBy { extractDiscNumber(it.fileName.substringBeforeLast('.')) }
                    .thenBy { it.fileName.lowercase(Locale.ROOT) },
            )

            val launchFileName = selectLaunchFileName(
                romFiles.map { it.fileName },
                preferredStem = folderName,
            ) ?: continue

            val pngFiles = visibleFiles
                .filter { it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) == "png" }
                .sortedBy { it.fileName.lowercase(Locale.ROOT) }
            val boxartFileName = pngFiles.firstOrNull {
                it.fileName.substringBeforeLast('.').equals(folderName, ignoreCase = true)
            }?.fileName ?: pngFiles.firstOrNull()?.fileName

            val totalSize = romFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            games.add(
                NasPsGame(
                    gameId = folderName,
                    title = folderName,
                    folderName = folderName,
                    files = romFiles,
                    boxartFileName = boxartFileName,
                    launchFileName = launchFileName,
                    totalSizeBytes = totalSize,
                ),
            )
        }
        return games.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    fun estimateRequiredBytes(files: List<NasRomFile>): Long {
        val total = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        return total + SPACE_HEADROOM_BYTES
    }

    fun formatBytesMb(bytes: Long): String {
        val mb = bytes.coerceAtLeast(0L) / (1024.0 * 1024.0)
        return String.format(Locale.US, "%.1f", mb)
    }

    fun serializeCatalog(games: List<NasPsGame>): String {
        val arr = JSONArray()
        for (game in games) {
            val filesArr = JSONArray()
            for (f in game.files) {
                filesArr.put(
                    JSONObject().apply {
                        put("fileName", f.fileName)
                        put("sizeBytes", f.sizeBytes)
                    },
                )
            }
            arr.put(
                JSONObject().apply {
                    put("gameId", game.gameId)
                    put("title", game.title)
                    put("folderName", game.folderName)
                    if (game.boxartFileName != null) {
                        put("boxartFileName", game.boxartFileName)
                    }
                    if (game.launchFileName != null) {
                        put("launchFileName", game.launchFileName)
                    }
                    put("totalSizeBytes", game.totalSizeBytes)
                    put("files", filesArr)
                },
            )
        }
        return JSONObject().apply {
            put("version", CATALOG_VERSION)
            put("games", arr)
        }.toString()
    }

    fun parseCatalog(json: String?): List<NasPsGame> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(json)
            if (root.optInt("version", 0) != CATALOG_VERSION) return@runCatching emptyList()
            val arr = root.optJSONArray("games") ?: return@runCatching emptyList()
            val out = mutableListOf<NasPsGame>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val gameId = obj.optString("gameId", "").trim()
                if (gameId.isEmpty()) continue
                val title = obj.optString("title", gameId).ifBlank { gameId }
                val folderName = obj.optString("folderName", gameId).ifBlank { gameId }
                val boxartFileName = obj.optString("boxartFileName", "").trim().ifEmpty { null }
                val launchFileName = obj.optString("launchFileName", "").trim().ifEmpty { null }
                val filesArr = obj.optJSONArray("files") ?: JSONArray()
                val files = mutableListOf<NasRomFile>()
                for (j in 0 until filesArr.length()) {
                    val fObj = filesArr.optJSONObject(j) ?: continue
                    val fileName = fObj.optString("fileName", "").trim()
                    if (fileName.isNotEmpty()) {
                        files.add(NasRomFile(fileName, fObj.optLong("sizeBytes", 0L)))
                    }
                }
                if (files.isNotEmpty()) {
                    val totalSize = obj.optLong("totalSizeBytes", files.sumOf { it.sizeBytes })
                    out.add(
                        NasPsGame(
                            gameId = gameId,
                            title = title,
                            folderName = folderName,
                            files = files,
                            boxartFileName = boxartFileName,
                            launchFileName = launchFileName,
                            totalSizeBytes = totalSize,
                        ),
                    )
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    fun readInstalledMap(psRomsDir: File): Map<String, String> {
        val file = File(psRomsDir, INSTALLED_MANIFEST_FILE)
        if (!file.isFile) return emptyMap()
        return runCatching {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val out = linkedMapOf<String, String>()
            val keys = obj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val value = obj.optString(key, "").trim()
                if (key.isNotBlank() && value.isNotBlank()) {
                    out[key] = value
                }
            }
            out
        }.getOrDefault(emptyMap())
    }

    fun recordInstalledGame(psRomsDir: File, gameId: String, launchFileName: String) {
        if (!psRomsDir.exists()) psRomsDir.mkdirs()
        val map = readInstalledMap(psRomsDir).toMutableMap()
        map[gameId] = launchFileName
        writeInstalledMap(psRomsDir, map)
    }

    fun removeInstalledGameRecord(psRomsDir: File, launchFileName: String) {
        val map = readInstalledMap(psRomsDir).toMutableMap()
        val toRemove = map.filterValues { it == launchFileName }.keys.toList()
        if (toRemove.isNotEmpty()) {
            for (k in toRemove) map.remove(k)
            writeInstalledMap(psRomsDir, map)
        }
    }

    private fun writeInstalledMap(psRomsDir: File, map: Map<String, String>) {
        val file = File(psRomsDir, INSTALLED_MANIFEST_FILE)
        val obj = JSONObject()
        for ((k, v) in map) obj.put(k, v)
        file.writeText(obj.toString(), Charsets.UTF_8)
    }

    fun parseM3uEntries(m3uFile: File): List<String> {
        if (!m3uFile.isFile) return emptyList()
        return runCatching {
            m3uFile.readLines(Charsets.UTF_8)
                .map { it.trim() }
                .filter { it.isNotEmpty() && !it.startsWith("#") }
                .map { it.replace('\\', '/').substringAfterLast('/') }
        }.getOrDefault(emptyList())
    }

    fun parseCueReferencedFiles(cueFile: File): List<String> {
        if (!cueFile.isFile) return emptyList()
        return runCatching {
            cueFile.readLines(Charsets.UTF_8)
                .mapNotNull { line ->
                    val match = CUE_FILE_REGEX.find(line) ?: return@mapNotNull null
                    val raw = match.groupValues.getOrNull(1)?.trim().orEmpty()
                    raw.replace('\\', '/').substringAfterLast('/').takeIf { it.isNotEmpty() }
                }
        }.getOrDefault(emptyList())
    }

    /**
     * Deletes a single PS game from emulator/roms/ps/ (including .m3u disc targets and .cue .bin files).
     * Never deletes NAS files, boxarts, or PS memory cards in emulator/saves/ps/.
     */
    fun deleteLocalPsGame(filesDir: File, launchFileName: String): Boolean {
        val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS)
        val target = File(psRomsDir, launchFileName)
        if (!psRomsDir.isDirectory) return false

        val filesToDelete = linkedSetOf<String>()
        val cuesToInspect = mutableListOf<File>()

        if (launchFileName.endsWith(".m3u", ignoreCase = true) && target.isFile) {
            val discFiles = parseM3uEntries(target)
            for (disc in discFiles) {
                filesToDelete.add(disc)
                val discFile = File(psRomsDir, disc)
                if (disc.endsWith(".cue", ignoreCase = true) && discFile.isFile) {
                    cuesToInspect.add(discFile)
                }
            }
            filesToDelete.add(launchFileName)
        } else if (launchFileName.endsWith(".cue", ignoreCase = true) && target.isFile) {
            cuesToInspect.add(target)
            filesToDelete.add(launchFileName)
        } else {
            filesToDelete.add(launchFileName)
        }

        // Collect .bin/.img files referenced by other remaining .cue files so we never delete shared tracks.
        val remainingCueBins = mutableSetOf<String>()
        val allCues = psRomsDir.listFiles { f -> f.isFile && f.extension.equals("cue", ignoreCase = true) } ?: emptyArray()
        for (otherCue in allCues) {
            if (otherCue.name !in filesToDelete) {
                remainingCueBins.addAll(parseCueReferencedFiles(otherCue))
            }
        }
        for (cue in cuesToInspect) {
            for (ref in parseCueReferencedFiles(cue)) {
                if (ref !in remainingCueBins) {
                    filesToDelete.add(ref)
                }
            }
        }

        val dirCanonical = psRomsDir.canonicalFile
        val prefix = dirCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        var deletedAny = false
        for (name in filesToDelete) {
            val f = File(dirCanonical, name).canonicalFile
            if (f.path.startsWith(prefix) && f.isFile) {
                if (f.delete()) deletedAny = true
            }
        }
        removeInstalledGameRecord(psRomsDir, launchFileName)
        return deletedAny
    }
}
