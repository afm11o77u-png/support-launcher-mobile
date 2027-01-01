package com.supportlauncher.mobile.data

import android.content.Context
import java.io.File

class SyncCache(context: Context) {
    private val rootDir = File(context.filesDir, "sync_cache").apply { mkdirs() }
    private val guidesDir = File(rootDir, "guides").apply { mkdirs() }

    fun readYoutubeState(): String? = readFile(File(rootDir, "youtube-state.json"))
    fun writeYoutubeState(json: String) = writeFile(File(rootDir, "youtube-state.json"), json)

    fun readShortcuts(): String? = readFile(File(rootDir, "youtube-shortcuts.json"))
    fun writeShortcuts(json: String) = writeFile(File(rootDir, "youtube-shortcuts.json"), json)

    fun readNotesArray(): String? = readFile(File(rootDir, "notes-array.json"))
    fun writeNotesArray(json: String) = writeFile(File(rootDir, "notes-array.json"), json)

    fun readGuideIndex(): String? = readFile(File(rootDir, "guides-index.json"))
    fun writeGuideIndex(json: String) = writeFile(File(rootDir, "guides-index.json"), json)

    fun readNasPsCatalogJson(): String? = readFile(File(rootDir, "nas-ps-catalog.json"))
    fun writeNasPsCatalogJson(json: String) = writeFile(File(rootDir, "nas-ps-catalog.json"), json)

    fun readGuideFile(fileName: String): String? {
        val safe = fileName.substringAfterLast('/').ifBlank { return null }
        return readFile(File(guidesDir, safe))
    }

    fun writeGuideFile(fileName: String, json: String) {
        val safe = fileName.substringAfterLast('/').ifBlank { return }
        writeFile(File(guidesDir, safe), json)
    }

    private fun readFile(file: File): String? {
        return if (file.exists()) runCatching { file.readText(Charsets.UTF_8) }.getOrNull() else null
    }

    private fun writeFile(file: File, content: String) {
        runCatching { file.writeText(content, Charsets.UTF_8) }
    }
}
