package com.supportlauncher.mobile.emulator

import com.supportlauncher.mobile.drive.DriveApiException
import com.supportlauncher.mobile.drive.GoogleDriveClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

data class PackInstallProgress(
    val console: EmulatorConsole,
    val phase: String,
    val message: String,
    val percent: Int,
    val indeterminate: Boolean,
    val active: Boolean,
    val error: String? = null,
)

class RomPackInstaller(
    private val filesDir: File,
    baseHttpClient: OkHttpClient,
    private val driveClient: GoogleDriveClient?,
    private val isSignedIn: () -> Boolean,
) {
    private val downloadClient: OkHttpClient = baseHttpClient.newBuilder()
        .followRedirects(true)
        .followSslRedirects(true)
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    @Volatile
    var cancelRequested: Boolean = false
        private set

    fun requestCancel() {
        cancelRequested = true
    }

    suspend fun fetchCatalog(): RomPackCatalog = withContext(Dispatchers.IO) {
        if (driveClient != null && isSignedIn()) {
            val tmpFile = File(EmulatorPaths.tempDir(filesDir), "latest.json.tmp")
            val fetched = runCatching {
                driveClient.downloadFileTo(RomPackManifest.LATEST_JSON_FILE_ID, tmpFile)
                tmpFile.readText(Charsets.UTF_8)
            }.getOrNull()
            tmpFile.delete()
            if (!fetched.isNullOrBlank() && fetched.trimStart().startsWith("{")) {
                return@withContext RomPackManifest.parseLatestJson(fetched)
            }
        }

        val url = RomPackManifest.buildPublicDownloadUrl(RomPackManifest.LATEST_JSON_FILE_ID)
        val publicJson = runCatching {
            val req = Request.Builder().url(url).get().build()
            downloadClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val contentType = resp.header("Content-Type").orEmpty().lowercase()
                val text = resp.body?.string().orEmpty()
                if (contentType.contains("text/html") || !text.trimStart().startsWith("{")) {
                    null
                } else {
                    text
                }
            }
        }.getOrNull()

        if (!publicJson.isNullOrBlank()) {
            return@withContext RomPackManifest.parseLatestJson(publicJson)
        }

        RomPackManifest.FALLBACK_CATALOG
    }

    suspend fun installConsolePack(
        console: EmulatorConsole,
        onProgress: (PackInstallProgress) -> Unit,
    ) = withContext(Dispatchers.IO) {
        cancelRequested = false
        val label = console.displayName
        try {
            onProgress(
                PackInstallProgress(
                    console = console,
                    phase = "manifest",
                    message = "$label の最新パック情報を確認中…",
                    percent = 0,
                    indeterminate = true,
                    active = true,
                ),
            )
            val catalog = fetchCatalog()
            val romEntry = when (console) {
                EmulatorConsole.FC -> catalog.fcRom
                EmulatorConsole.SFC -> catalog.sfcRom
                EmulatorConsole.PS -> catalog.psRom ?: throw IllegalStateException(
                    "PS パックはまだ公開されていません。「PS ROM を追加」からファイルを取り込んでください。",
                )
            }
            val boxartEntry = when (console) {
                EmulatorConsole.FC -> catalog.fcBoxart
                EmulatorConsole.SFC -> catalog.sfcBoxart
                EmulatorConsole.PS -> catalog.psBoxart
            }

            installSinglePack(
                entry = romEntry,
                destDir = EmulatorPaths.romsDir(filesDir, console),
                markerFile = EmulatorPaths.romMarkerFile(filesDir, console),
                label = "${console.id.uppercase()} ROM パック",
                isSevenZ = true,
                onProgress = onProgress,
            )

            if (boxartEntry != null) {
                installSinglePack(
                    entry = boxartEntry,
                    destDir = EmulatorPaths.boxartsDir(filesDir, console),
                    markerFile = EmulatorPaths.boxartMarkerFile(filesDir, console),
                    label = "${console.id.uppercase()} パッケージ画像パック",
                    isSevenZ = false,
                    onProgress = onProgress,
                )
            }

            onProgress(
                PackInstallProgress(
                    console = console,
                    phase = "done",
                    message = "$label の導入が完了しました。",
                    percent = 100,
                    indeterminate = false,
                    active = false,
                ),
            )
        } catch (ce: CancellationException) {
            onProgress(
                PackInstallProgress(
                    console = console,
                    phase = "cancelled",
                    message = "$label の導入をキャンセルしました。",
                    percent = 0,
                    indeterminate = false,
                    active = false,
                ),
            )
            throw ce
        } catch (e: Exception) {
            onProgress(
                PackInstallProgress(
                    console = console,
                    phase = "error",
                    message = "$label の導入に失敗しました: ${e.message ?: "不明なエラー"}",
                    percent = 0,
                    indeterminate = false,
                    active = false,
                    error = e.message ?: "不明なエラー",
                ),
            )
            throw e
        }
    }

    fun deleteConsolePack(console: EmulatorConsole) {
        EmulatorPaths.romsDir(filesDir, console).deleteRecursively()
        EmulatorPaths.boxartsDir(filesDir, console).deleteRecursively()
    }

    private suspend fun installSinglePack(
        entry: RomPackEntry,
        destDir: File,
        markerFile: File,
        label: String,
        isSevenZ: Boolean,
        onProgress: (PackInstallProgress) -> Unit,
    ) {
        val currentSha = if (markerFile.isFile) markerFile.readText(Charsets.UTF_8).trim().lowercase() else ""
        val hasFiles = destDir.isDirectory && (destDir.listFiles()?.any { !it.name.startsWith(".") } == true)
        if (currentSha == entry.sha256.lowercase() && hasFiles) {
            return
        }

        val tmpDir = EmulatorPaths.tempDir(filesDir)
        if (!tmpDir.exists()) tmpDir.mkdirs()
        val archiveFile = File(tmpDir, entry.fileName)
        val partFile = File(tmpDir, "${entry.fileName}.part")

        try {
            partFile.delete()
            archiveFile.delete()

            downloadWithFallback(entry, partFile) { downloaded, total ->
                val expectedTotal = if (total > 0L) total else entry.size
                val pct = if (expectedTotal > 0L) ((downloaded * 100L) / expectedTotal).toInt().coerceIn(0, 100) else 0
                val mbDown = downloaded / (1024 * 1024)
                val mbTotal = expectedTotal / (1024 * 1024)
                onProgress(
                    PackInstallProgress(
                        console = entry.console,
                        phase = "download",
                        message = "$label をダウンロード中… ($mbDown MB / $mbTotal MB)",
                        percent = pct,
                        indeterminate = expectedTotal <= 0L,
                        active = true,
                    ),
                )
            }

            if (cancelRequested) throw CancellationException("キャンセルされました")

            onProgress(
                PackInstallProgress(
                    console = entry.console,
                    phase = "verify",
                    message = "$label の SHA-256 を検証中…",
                    percent = 100,
                    indeterminate = true,
                    active = true,
                ),
            )
            val actualSha = computeSha256(partFile)
            if (!actualSha.equals(entry.sha256, ignoreCase = true)) {
                throw IllegalStateException("SHA-256 が一致しません (expected=${entry.sha256.take(12)}, actual=${actualSha.take(12)})")
            }

            if (!partFile.renameTo(archiveFile)) {
                partFile.copyTo(archiveFile, overwrite = true)
                partFile.delete()
            }

            if (destDir.exists()) {
                destDir.deleteRecursively()
            }
            destDir.mkdirs()

            val totalHint = entry.count
            val extractFn = if (isSevenZ) ArchiveExtractor::extractFlat7z else ArchiveExtractor::extractFlatZip
            extractFn(
                archiveFile,
                destDir,
                { done, total ->
                    val effectiveTotal = if (total > 0) total else totalHint
                    val pct = if (effectiveTotal > 0) ((done * 100) / effectiveTotal).coerceIn(0, 100) else 0
                    onProgress(
                        PackInstallProgress(
                            console = entry.console,
                            phase = "extract",
                            message = "$label を展開中… ($done / ${if (effectiveTotal > 0) effectiveTotal else "?"})",
                            percent = pct,
                            indeterminate = effectiveTotal <= 0,
                            active = true,
                        ),
                    )
                },
                { cancelRequested },
            )

            markerFile.parentFile?.mkdirs()
            markerFile.writeText(entry.sha256.lowercase(), Charsets.UTF_8)
        } finally {
            partFile.delete()
            archiveFile.delete()
        }
    }

    private suspend fun downloadWithFallback(
        entry: RomPackEntry,
        destFile: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        if (driveClient != null && isSignedIn()) {
            val driveError = try {
                driveClient.downloadFileTo(entry.fileId, destFile, onProgress)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: Exception) {
                destFile.delete()
                e
            }

            try {
                downloadPublic(entry, destFile, onProgress)
                return
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
                destFile.delete()
                throw mapDriveDownloadError(driveError)
            }
        }

        downloadPublic(entry, destFile, onProgress)
    }

    private fun downloadPublic(
        entry: RomPackEntry,
        destFile: File,
        onProgress: (Long, Long) -> Unit,
    ) {
        val url = RomPackManifest.buildPublicDownloadUrl(entry.fileId)
        val req = Request.Builder().url(url).get().build()
        downloadClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                throw IllegalStateException("ダウンロードに失敗しました (HTTP ${resp.code})")
            }
            val contentType = resp.header("Content-Type").orEmpty().lowercase()
            if (contentType.contains("text/html")) {
                throw IllegalStateException("Google Drive から確認ページが返されました")
            }
            val body = resp.body ?: throw IllegalStateException("レスポンスが空です")
            val total = body.contentLength()
            destFile.parentFile?.mkdirs()
            val buffer = ByteArray(64 * 1024)
            var downloaded = 0L
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { out ->
                    while (true) {
                        if (cancelRequested) throw CancellationException("キャンセルされました")
                        val read = input.read(buffer)
                        if (read <= 0) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        onProgress(downloaded, total)
                    }
                }
            }
        }
    }

    companion object {
        fun mapDriveDownloadError(error: Throwable): Throwable {
            if (error is DriveApiException && (error.status == 403 || error.status == 404)) {
                return IllegalStateException(
                    "Google Drive の読み取り権限が不足しています。設定から一度サインアウトして再ログインしてください (HTTP ${error.status})",
                    error,
                )
            }
            return error
        }

        fun computeSha256(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
