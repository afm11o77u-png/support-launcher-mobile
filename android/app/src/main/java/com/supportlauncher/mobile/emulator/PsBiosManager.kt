package com.supportlauncher.mobile.emulator

import android.content.Context
import android.content.res.AssetManager
import java.io.File

object PsBiosManager {
    const val PS1_BIOS_SIZE = 512 * 1024 // 524,288 bytes
    const val MAX_BIOS_SIZE = 8 * 1024 * 1024 // Allow PS2/PS3 BIOS dumps up to 8 MB

    fun isValidBiosSize(byteLength: Long): Boolean =
        byteLength in PS1_BIOS_SIZE.toLong()..MAX_BIOS_SIZE.toLong()

    fun listBiosFiles(biosDir: File): List<File> {
        if (!biosDir.isDirectory) return emptyList()
        return biosDir.listFiles()
            ?.filter { it.isFile && !it.name.startsWith(".") && isValidBiosSize(it.length()) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()
    }

    fun hasAnyBios(filesDir: File): Boolean =
        listBiosFiles(EmulatorPaths.psBiosDir(filesDir)).isNotEmpty()

    fun formatBiosStatus(filesDir: File): String {
        val files = listBiosFiles(EmulatorPaths.psBiosDir(filesDir))
        return if (files.isEmpty()) {
            "PS BIOS：未導入（PS ゲームを起動するには BIOS ファイルが必要です）"
        } else {
            val names = files.joinToString(", ") { it.name }
            "PS BIOS：導入済み ($names)"
        }
    }

    fun sanitizeFileName(rawName: String?): String {
        val trimmed = rawName?.trim().orEmpty()
        if (trimmed.contains("..")) {
            return "scph5501.bin"
        }
        val base = trimmed.substringAfterLast('/').substringAfterLast('\\')
        if (base.isEmpty() || base == ".") {
            return "scph5501.bin"
        }
        return base
    }

    fun ensureDuckStationResourcesCopied(context: Context, filesDir: File): File {
        val resDir = EmulatorPaths.duckstationResourcesDir(filesDir).apply { mkdirs() }
        val assetFiles = listOf("gamedb.yaml", "discdb.yaml")
        for (name in assetFiles) {
            val dest = File(resDir, name)
            if (dest.isFile && dest.length() > 0L) continue
            runCatching {
                copyAssetIfExists(context.assets, "duckstation/resources/$name", dest)
            }
        }
        return resDir
    }

    private fun copyAssetIfExists(assets: AssetManager, assetPath: String, dest: File) {
        assets.open(assetPath).use { input ->
            val tmp = File(dest.parentFile, "${dest.name}.tmp")
            tmp.outputStream().use { out ->
                input.copyTo(out)
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
        }
    }
}
