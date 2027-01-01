package com.supportlauncher.mobile.emulator

import com.github.junrar.Archive
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.CancellationException
import java.util.zip.ZipFile

object ArchiveExtractor {
    private const val COPY_BUFFER_SIZE = 64 * 1024

    /**
     * 1-pass sequential extraction for solid .7z archives.
     * Never re-opens entries or buffers entire entries in memory.
     */
    fun extractFlat7z(
        archiveFile: File,
        destDir: File,
        onProgress: ((extracted: Int, total: Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): Int {
        if (!destDir.exists()) destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        val destPrefix = destCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var extracted = 0

        SevenZFile.builder().setFile(archiveFile).get().use { sevenZ ->
            val total = runCatching { sevenZ.entries.count { !it.isDirectory } }.getOrDefault(-1)
            var entry = sevenZ.nextEntry
            while (entry != null) {
                if (isCancelled()) throw CancellationException("展開がキャンセルされました")
                if (!entry.isDirectory && !entry.name.isNullOrBlank()) {
                    val fileName = safeFlatFileName(entry.name)
                    if (fileName != null) {
                        val target = File(destCanonical, fileName).canonicalFile
                        if (!target.path.startsWith(destPrefix)) {
                            throw SecurityException("不正なアーカイブエントリ名です: ${entry.name}")
                        }
                        FileOutputStream(target).use { out ->
                            while (true) {
                                if (isCancelled()) throw CancellationException("展開がキャンセルされました")
                                val read = sevenZ.read(buffer)
                                if (read <= 0) break
                                out.write(buffer, 0, read)
                            }
                        }
                        extracted++
                        onProgress?.invoke(extracted, total)
                    }
                }
                entry = sevenZ.nextEntry
            }
        }
        return extracted
    }

    /**
     * Flat .zip extraction streaming each entry directly to destDir.
     */
    fun extractFlatZip(
        archiveFile: File,
        destDir: File,
        onProgress: ((extracted: Int, total: Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): Int {
        if (!destDir.exists()) destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        val destPrefix = destCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        val buffer = ByteArray(COPY_BUFFER_SIZE)
        var extracted = 0

        ZipFile(archiveFile).use { zip ->
            val entries = zip.entries().toList().filter { !it.isDirectory && it.name.isNotBlank() }
            val total = entries.size
            for (entry in entries) {
                if (isCancelled()) throw CancellationException("展開がキャンセルされました")
                val fileName = safeFlatFileName(entry.name) ?: continue
                val target = File(destCanonical, fileName).canonicalFile
                if (!target.path.startsWith(destPrefix)) {
                    throw SecurityException("不正なアーカイブエントリ名です: ${entry.name}")
                }
                zip.getInputStream(entry).use { input ->
                    FileOutputStream(target).use { out ->
                        while (true) {
                            if (isCancelled()) throw CancellationException("展開がキャンセルされました")
                            val read = input.read(buffer)
                            if (read <= 0) break
                            out.write(buffer, 0, read)
                        }
                    }
                }
                extracted++
                onProgress?.invoke(extracted, total)
            }
        }
        return extracted
    }

    /**
     * Flat .rar (RAR4) extraction streaming each entry directly to destDir.
     */
    fun extractFlatRar(
        archiveFile: File,
        destDir: File,
        onProgress: ((extracted: Int, total: Int) -> Unit)? = null,
        isCancelled: () -> Boolean = { false },
    ): Int {
        if (!destDir.exists()) destDir.mkdirs()
        val destCanonical = destDir.canonicalFile
        val destPrefix = destCanonical.path.trimEnd(File.separatorChar) + File.separatorChar
        var extracted = 0

        Archive(archiveFile).use { archive ->
            val headers = archive.fileHeaders.filter { !it.isDirectory && it.fileName.isNotBlank() }
            val total = headers.size
            for (header in headers) {
                if (isCancelled()) throw CancellationException("展開がキャンセルされました")
                val fileName = safeFlatFileName(header.fileName) ?: continue
                val target = File(destCanonical, fileName).canonicalFile
                if (!target.path.startsWith(destPrefix)) {
                    throw SecurityException("不正なアーカイブエントリ名です: ${header.fileName}")
                }
                FileOutputStream(target).use { out ->
                    archive.extractFile(header, out)
                }
                if (isCancelled()) {
                    target.delete()
                    throw CancellationException("展開がキャンセルされました")
                }
                extracted++
                onProgress?.invoke(extracted, total)
            }
        }
        return extracted
    }

    internal fun safeFlatFileName(rawEntryName: String): String? {
        val normalized = rawEntryName.replace('\\', '/').trim()
        if (normalized.isEmpty() || normalized.endsWith('/')) return null
        val name = normalized.substringAfterLast('/')
        if (name.isEmpty() || name == "." || name == "..") return null
        return name
    }
}
