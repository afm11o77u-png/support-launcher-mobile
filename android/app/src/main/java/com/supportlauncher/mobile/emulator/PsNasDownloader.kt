package com.supportlauncher.mobile.emulator

import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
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
        val psRomsDir = EmulatorPaths.romsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }
        val psBoxartsDir = EmulatorPaths.boxartsDir(filesDir, EmulatorConsole.PS).apply { mkdirs() }

        try {
            val totalBytes = game.totalSizeBytes.coerceAtLeast(1L)
            var downloadedSoFar = 0L
            var activeHost = preferredHost
            val fileCount = game.files.size

            for ((index, nasFile) in game.files.withIndex()) {
                if (cancelRequested) throw CancellationException("キャンセルしました")

                val fileLabel = if (fileCount > 1) " (${index + 1}/$fileCount)" else ""
                val localDownloadFile = File(downloadDir, nasFile.fileName)
                val remoteRelativePath = "${game.folderName}\\${nasFile.fileName}"
                var lastReportMs = 0L

                onProgress(
                    PackInstallProgress(
                        console = EmulatorConsole.PS,
                        phase = "download",
                        message = "${game.title}$fileLabel をダウンロード中… (${PsNasCatalog.formatBytesMb(downloadedSoFar)} MB / ${PsNasCatalog.formatBytesMb(totalBytes)} MB)",
                        percent = ((downloadedSoFar * 100L) / totalBytes).toInt().coerceIn(0, 99),
                        indeterminate = game.totalSizeBytes <= 0L,
                        active = true,
                    ),
                )

                activeHost = SmbNasClient.downloadFileReadOnly(
                    config = config,
                    preferredHost = activeHost,
                    remoteRelativePath = remoteRelativePath,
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
                                    message = "${game.title}$fileLabel をダウンロード中… (${PsNasCatalog.formatBytesMb(downloadedSoFar)} MB / ${PsNasCatalog.formatBytesMb(totalBytes)} MB)",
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
            }

            // Ensure the folder's .png boxart is also copied to app boxarts/ps/
            val pngName = game.boxartFileName
            if (pngName != null) {
                val destPng = File(psBoxartsDir, "${game.gameId}.png")
                if (!destPng.isFile || destPng.length() == 0L) {
                    val tmpPng = File(stagingDir, "boxart.png")
                    runCatching {
                        SmbNasClient.downloadFileReadOnly(
                            config = config,
                            preferredHost = activeHost,
                            remoteRelativePath = "${game.folderName}\\$pngName",
                            destFile = tmpPng,
                            onBytesRead = {},
                            isCancelled = { cancelRequested },
                        )
                        if (tmpPng.isFile && tmpPng.length() > 0L) {
                            moveFileReplacing(tmpPng, destPng)
                        }
                    }
                }
            }

            if (cancelRequested) throw CancellationException("キャンセルしました")

            val downloadedFiles = downloadDir.listFiles()?.filter { it.isFile } ?: emptyList()
            if (downloadedFiles.isEmpty()) {
                throw IllegalStateException("ダウンロードされたファイルが見つかりませんでした")
            }

            val launchFileName = PsNasCatalog.selectLaunchFileName(
                downloadedFiles.map { it.name },
                preferredStem = game.folderName,
            ) ?: throw IllegalStateException("起動可能な PS ファイル（.m3u / .chd / .cue / .iso）が見つかりませんでした")

            for (src in downloadedFiles) {
                moveFileReplacing(src, File(psRomsDir, src.name))
            }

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

    private fun moveFileReplacing(src: File, dest: File) {
        if (dest.exists()) dest.delete()
        if (!src.renameTo(dest)) {
            src.copyTo(dest, overwrite = true)
            src.delete()
        }
    }

    private fun availableStorageBytes(dir: File): Long {
        return runCatching {
            val stat = StatFs(dir.absolutePath)
            stat.availableBytes
        }.getOrElse { dir.usableSpace }
    }
}
