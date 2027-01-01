package com.supportlauncher.mobile.emulator

import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale
import java.util.concurrent.CancellationException

class PsNasDownloader(
    private val filesDir: File,
) {
    @Volatile
    var cancelRequested: Boolean = false
        private set

    fun requestCancel() {
        cancelRequested = true
    }

    suspend fun downloadAndInstall(
        game: NasPsGame,
        config: NasConfig,
        preferredHost: String?,
        onProgress: (PackInstallProgress) -> Unit,
    ): String = withContext(Dispatchers.IO) {
        cancelRequested = false
        val requiredBytes = PsNasCatalog.estimateRequiredBytes(game.files)
        val availableBytes = availableStorageBytes(filesDir)
        if (availableBytes < requiredBytes) {
            val msg =
                "端末の空き容量が足りません（空き: ${PsNasCatalog.formatBytesMb(availableBytes)} MB / " +
                    "必要目安: ${PsNasCatalog.formatBytesMb(requiredBytes)} MB）。" +
                    "不要なゲームやファイルを削除してからお試しください。"
            onProgress(
                PackInstallProgress(
                    console = EmulatorConsole.PS,
                    phase = "error",
                    message = msg,
                    percent = 0,
                    indeterminate = false,
                    active = false,
                    error = msg,
                ),
            )
            throw IllegalStateException(msg)
        }

        val stagingDir = File(EmulatorPaths.tempDir(filesDir), "ps_nas_${System.nanoTime()}")
        val downloadDir = File(stagingDir, "downloads").apply { mkdirs() }
        val extractedDir = File(stagingDir, "extracted").apply { mkdirs() }
        val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }

        try {
            val totalBytes = game.totalSizeBytes.coerceAtLeast(1L)
            var downloadedSoFar = 0L
            var activeHost = preferredHost
            val discCount = game.files.size

            for ((index, nasFile) in game.files.withIndex()) {
                if (cancelRequested) throw CancellationException("キャンセルしました")

                val discLabel = if (discCount > 1) " (${index + 1}/$discCount)" else ""
                val localDownloadFile = File(downloadDir, nasFile.fileName)
                var lastReportMs = 0L

                onProgress(
                    PackInstallProgress(
                        console = EmulatorConsole.PS,
                        phase = "download",
                        message = "${game.title}$discLabel をダウンロード中… (${PsNasCatalog.formatBytesMb(downloadedSoFar)} MB / ${PsNasCatalog.formatBytesMb(totalBytes)} MB)",
                        percent = ((downloadedSoFar * 100L) / totalBytes).toInt().coerceIn(0, 99),
                        indeterminate = game.totalSizeBytes <= 0L,
                        active = true,
                    ),
                )

                activeHost = SmbNasClient.downloadFileReadOnly(
                    config = config,
                    preferredHost = activeHost,
                    remoteFileName = nasFile.fileName,
                    destFile = localDownloadFile,
                    onBytesRead = { delta ->
                        downloadedSoFar += delta
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 200L) {
                            lastReportMs = now
                            val pct = if (game.totalSizeBytes > 0L) {
                                ((downloadedSoFar * 100L) / totalBytes).toInt().coerceIn(0, 99)
                            } else {
                                0
                            }
                            onProgress(
                                PackInstallProgress(
                                    console = EmulatorConsole.PS,
                                    phase = "download",
                                    message = "${game.title}$discLabel をダウンロード中… (${PsNasCatalog.formatBytesMb(downloadedSoFar)} MB / ${PsNasCatalog.formatBytesMb(totalBytes)} MB)",
                                    percent = pct,
                                    indeterminate = game.totalSizeBytes <= 0L,
                                    active = true,
                                ),
                            )
                        }
                    },
                    isCancelled = { cancelRequested },
                )

                if (cancelRequested) throw CancellationException("キャンセルしました")

                onProgress(
                    PackInstallProgress(
                        console = EmulatorConsole.PS,
                        phase = "extract",
                        message = "${game.title}$discLabel を展開中…",
                        percent = 95,
                        indeterminate = true,
                        active = true,
                    ),
                )

                val ext = nasFile.fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
                when (ext) {
                    "rar" -> ArchiveExtractor.extractFlatRar(
                        localDownloadFile,
                        extractedDir,
                        isCancelled = { cancelRequested },
                    )
                    "zip" -> ArchiveExtractor.extractFlatZip(
                        localDownloadFile,
                        extractedDir,
                        isCancelled = { cancelRequested },
                    )
                    "7z" -> ArchiveExtractor.extractFlat7z(
                        localDownloadFile,
                        extractedDir,
                        isCancelled = { cancelRequested },
                    )
                    else -> {
                        val dest = File(extractedDir, nasFile.fileName)
                        if (!localDownloadFile.renameTo(dest)) {
                            localDownloadFile.copyTo(dest, overwrite = true)
                        }
                    }
                }
                localDownloadFile.delete()
            }

            if (cancelRequested) throw CancellationException("キャンセルしました")

            val launchFileName = finalizeExtractedFiles(game, extractedDir, psRomsDir)
            PsNasCatalog.recordInstalledGame(psRomsDir, game.gameId, launchFileName)

            onProgress(
                PackInstallProgress(
                    console = EmulatorConsole.PS,
                    phase = "done",
                    message = "${game.title} を端末に保存しました",
                    percent = 100,
                    indeterminate = false,
                    active = false,
                ),
            )
            launchFileName
        } catch (e: CancellationException) {
            onProgress(
                PackInstallProgress(
                    console = EmulatorConsole.PS,
                    phase = "cancelled",
                    message = "${game.title} のダウンロードを中止しました",
                    percent = 0,
                    indeterminate = false,
                    active = false,
                ),
            )
            throw e
        } catch (e: Exception) {
            val msg = e.message?.takeIf { it.isNotBlank() } ?: "NAS からの取得に失敗しました"
            onProgress(
                PackInstallProgress(
                    console = EmulatorConsole.PS,
                    phase = "error",
                    message = msg,
                    percent = 0,
                    indeterminate = false,
                    active = false,
                    error = msg,
                ),
            )
            throw e
        } finally {
            stagingDir.deleteRecursively()
        }
    }

    private fun finalizeExtractedFiles(
        game: NasPsGame,
        extractedDir: File,
        psRomsDir: File,
    ): String {
        val allExtracted = extractedDir.listFiles()?.filter { it.isFile } ?: emptyList()
        if (allExtracted.isEmpty()) {
            throw IllegalStateException("展開後のファイルが見つかりませんでした")
        }

        val launchables = allExtracted.filter {
            it.extension.lowercase(Locale.ROOT) in PsNasCatalog.LAUNCHABLE_EXTENSIONS
        }.sortedWith(
            compareBy<File> { PsNasCatalog.extractDiscNumber(it.nameWithoutExtension) }
                .thenBy { it.name.lowercase(Locale.ROOT) },
        )

        if (launchables.isEmpty()) {
            throw IllegalStateException("起動可能な PS ファイル（.cue / .chd / .iso）が見つかりませんでした")
        }

        val launchFileName = if (launchables.size > 1) {
            val safeM3uStem = game.gameId.replace(Regex("""[\\/:*?"<>|]"""), "_").trim().ifEmpty { "ps_game" }
            val m3uName = "$safeM3uStem.m3u"
            val m3uFile = File(extractedDir, m3uName)
            m3uFile.writeText(launchables.joinToString("\n") { it.name } + "\n", Charsets.UTF_8)
            m3uName
        } else {
            launchables.first().name
        }

        val filesToMove = extractedDir.listFiles()?.filter { it.isFile } ?: emptyList()
        for (src in filesToMove) {
            val dest = File(psRomsDir, src.name)
            if (dest.exists()) dest.delete()
            if (!src.renameTo(dest)) {
                src.copyTo(dest, overwrite = true)
                src.delete()
            }
        }
        return launchFileName
    }

    private fun availableStorageBytes(dir: File): Long {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes
        }.getOrElse { dir.usableSpace }
    }
}
