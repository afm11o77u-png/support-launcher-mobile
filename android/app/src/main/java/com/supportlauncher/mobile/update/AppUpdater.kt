package com.supportlauncher.mobile.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.supportlauncher.mobile.BuildConfig
import com.supportlauncher.mobile.drive.GoogleDriveClient
import com.supportlauncher.mobile.sync.AndroidReleaseInfo
import com.supportlauncher.mobile.sync.VersionComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.security.MessageDigest

sealed class UpdateCheckResult {
    data class Available(val release: AndroidReleaseInfo) : UpdateCheckResult()
    data class UpToDate(val currentVersionName: String) : UpdateCheckResult()
    data class Error(val message: String) : UpdateCheckResult()
}

sealed class InstallResult {
    data object LaunchedInstaller : InstallResult()
    data object NeedsUnknownSourcesPermission : InstallResult()
    data class Error(val message: String) : InstallResult()
}

class AppUpdater(
    private val driveClient: GoogleDriveClient,
    private val isSignedIn: () -> Boolean,
) {
    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        if (!isSignedIn()) {
            return@withContext UpdateCheckResult.Error("Google ドライブにサインインしてから更新を確認してください。")
        }
        runCatching {
            val body = driveClient.readReleaseFile(LATEST_JSON_FILE_NAME)
                ?: return@withContext UpdateCheckResult.Error(
                    "Google ドライブに更新情報 (${GoogleDriveClient.DEFAULT_RELEASE_ROOT_FOLDER}/${GoogleDriveClient.DEFAULT_RELEASE_SUBFOLDER}/$LATEST_JSON_FILE_NAME) が見つかりません。",
                )
            val release = VersionComparator.parseLatestAndroidJson(body)
                ?: return@withContext UpdateCheckResult.Error("latest-android.json の形式が不正です。")
            if (VersionComparator.isUpdateAvailable(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, release)) {
                UpdateCheckResult.Available(release)
            } else {
                UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME)
            }
        }.getOrElse { error ->
            UpdateCheckResult.Error(error.message ?: "更新確認に失敗しました。")
        }
    }

    suspend fun downloadAndInstall(context: Context, release: AndroidReleaseInfo): InstallResult = withContext(Dispatchers.IO) {
        if (!isSignedIn()) {
            return@withContext InstallResult.Error("Google ドライブにサインインしてからアップデートしてください。")
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            withContext(Dispatchers.Main) {
                val intent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}"),
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
            }
            return@withContext InstallResult.NeedsUnknownSourcesPermission
        }

        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        val tempApkFile = File(updatesDir, "support-launcher-mobile-update.apk.part")
        val apkFile = File(updatesDir, "support-launcher-mobile-update.apk")

        runCatching {
            tempApkFile.delete()
            val targetFileName = release.fileName.ifBlank { DEFAULT_APK_FILE_NAME }
            val downloaded = driveClient.downloadReleaseFileTo(targetFileName, tempApkFile)
            if (!downloaded || !tempApkFile.exists()) {
                tempApkFile.delete()
                return@withContext InstallResult.Error("Google ドライブに APK ($targetFileName) が見つかりません。")
            }

            val verificationError = verifyDownloadedApk(tempApkFile, release.sha256, release.size)
            if (verificationError != null) {
                tempApkFile.delete()
                return@withContext InstallResult.Error(verificationError)
            }

            apkFile.delete()
            if (!tempApkFile.renameTo(apkFile)) {
                tempApkFile.copyTo(apkFile, overwrite = true)
                tempApkFile.delete()
            }

            val contentUri = FileProvider.getUriForFile(
                context,
                "${BuildConfig.APPLICATION_ID}.fileprovider",
                apkFile,
            )
            withContext(Dispatchers.Main) {
                val installIntent = Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(contentUri, "application/vnd.android.package-archive")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(installIntent)
            }
            InstallResult.LaunchedInstaller
        }.getOrElse { error ->
            tempApkFile.delete()
            InstallResult.Error(error.message ?: "アップデートに失敗しました。")
        }
    }

    companion object {
        const val LATEST_JSON_FILE_NAME = "latest-android.json"
        const val DEFAULT_APK_FILE_NAME = "support-launcher-mobile.apk"

        internal fun sha256Hex(file: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(64 * 1024)
            file.inputStream().use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }

        internal fun verifyDownloadedApk(
            file: File,
            expectedSha256: String,
            expectedSize: Long,
        ): String? {
            if (!file.exists() || file.length() <= 0L) {
                return "APK ファイルが空です。"
            }
            if (expectedSize > 0L && file.length() != expectedSize) {
                return "APK のファイルサイズが一致しません (期待: $expectedSize bytes / 実際: ${file.length()} bytes)。"
            }
            val normalizedExpected = expectedSha256.trim().lowercase()
            if (normalizedExpected.isEmpty()) {
                return "更新情報に SHA-256 が含まれていないため、インストールを中止しました。"
            }
            val actualSha256 = sha256Hex(file)
            if (actualSha256 != normalizedExpected) {
                return "APK の SHA-256 検証に失敗しました。ファイルが破損している可能性があります。"
            }
            return null
        }
    }
}
