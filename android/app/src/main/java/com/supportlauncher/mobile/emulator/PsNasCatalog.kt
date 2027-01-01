package com.supportlauncher.mobile.emulator

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class NasRomFile(
    val fileName: String,
    val sizeBytes: Long,
)

data class NasPsGame(
    val gameId: String,
    val title: String,
    val files: List<NasRomFile>,
    val totalSizeBytes: Long,
    val hasArchive: Boolean,
)

object PsNasCatalog {
    val SUPPORTED_NAS_EXTENSIONS = setOf("rar", "zip", "7z", "chd", "iso", "cue")
    val ARCHIVE_EXTENSIONS = setOf("rar", "zip", "7z")
    val LAUNCHABLE_EXTENSIONS = setOf("cue", "chd", "iso")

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

    fun groupNasPsFiles(files: List<NasRomFile>): List<NasPsGame> {
        val eligible = files.filter { file ->
            val name = file.fileName.trim()
            if (name.isEmpty() || name.startsWith(".")) return@filter false
            val ext = name.substringAfterLast('.', "").lowercase(Locale.ROOT)
            ext in SUPPORTED_NAS_EXTENSIONS
        }

        val grouped = linkedMapOf<String, MutableList<NasRomFile>>()
        for (file in eligible) {
            val stem = file.fileName.substringBeforeLast('.')
            val baseKey = stripDiscTag(stem).ifBlank { stem }
            grouped.getOrPut(baseKey) { mutableListOf() }.add(file)
        }

        return grouped.entries.map { (baseKey, groupFiles) ->
            val sortedFiles = groupFiles.sortedWith(
                compareBy<NasRomFile> { extractDiscNumber(it.fileName.substringBeforeLast('.')) }
                    .thenBy { it.fileName.lowercase(Locale.ROOT) },
            )
            val totalSize = sortedFiles.sumOf { it.sizeBytes.coerceAtLeast(0L) }
            val hasArchive = sortedFiles.any {
                it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in ARCHIVE_EXTENSIONS
            }
            val title = RomLibraryManager.formatDisplayTitle("$baseKey.cue").ifBlank { baseKey }
            NasPsGame(
                gameId = baseKey,
                title = title,
                files = sortedFiles,
                totalSizeBytes = totalSize,
                hasArchive = hasArchive,
            )
        }.sortedBy { it.title.lowercase(Locale.ROOT) }
    }

    fun estimateRequiredBytes(files: List<NasRomFile>): Long {
        val total = files.sumOf { it.sizeBytes.coerceAtLeast(0L) }
        val hasArchive = files.any {
            it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in ARCHIVE_EXTENSIONS
        }
        return if (hasArchive) {
            val maxArchive = files.maxOfOrNull { it.sizeBytes.coerceAtLeast(0L) } ?: 0L
            (total * 22L) / 10L + maxArchive + SPACE_HEADROOM_BYTES
        } else {
            total + SPACE_HEADROOM_BYTES
        }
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
                    put("totalSizeBytes", game.totalSizeBytes)
                    put("hasArchive", game.hasArchive)
                    put("files", filesArr)
                },
            )
        }
        return JSONObject().apply {
            put("version", 1)
            put("games", arr)
        }.toString()
    }

    fun parseCatalog(json: String?): List<NasPsGame> {
        if (json.isNullOrBlank()) return emptyList()
        return runCatching {
            val root = JSONObject(json)
            val arr = root.optJSONArray("games") ?: return@runCatching emptyList()
            val out = mutableListOf<NasPsGame>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val gameId = obj.optString("gameId", "").trim()
                if (gameId.isEmpty()) continue
                val title = obj.optString("title", gameId).ifBlank { gameId }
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
                    val hasArchive = obj.optBoolean(
                        "hasArchive",
                        files.any { it.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT) in ARCHIVE_EXTENSIONS },
                    )
                    out.add(NasPsGame(gameId, title, files, totalSize, hasArchive))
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
     * Never deletes NAS files or PS memory cards in emulator/saves/ps/.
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
