package com.supportlauncher.mobile.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.supportlauncher.mobile.BuildConfig
import com.supportlauncher.mobile.sync.AndroidReleaseInfo
import com.supportlauncher.mobile.sync.VersionComparator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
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

class AppUpdater(private val httpClient: OkHttpClient) {
    suspend fun checkForUpdate(): UpdateCheckResult = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(BuildConfig.LATEST_ANDROID_JSON_URL)
                .header("Cache-Control", "no-cache")
                .get()
                .build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext UpdateCheckResult.Error("更新情報の取得に失敗しました (HTTP ${response.code})")
                }
                val body = response.body?.string().orEmpty()
                val release = VersionComparator.parseLatestAndroidJson(body)
                    ?: return@withContext UpdateCheckResult.Error("latest-android.json の形式が不正です。")
                if (VersionComparator.isUpdateAvailable(BuildConfig.VERSION_CODE, BuildConfig.VERSION_NAME, release)) {
                    UpdateCheckResult.Available(release)
                } else {
                    UpdateCheckResult.UpToDate(BuildConfig.VERSION_NAME)
                }
            }
        }.getOrElse { error ->
            UpdateCheckResult.Error(error.message ?: "更新確認に失敗しました。")
        }
    }

    suspend fun downloadAndInstall(context: Context, release: AndroidReleaseInfo): InstallResult = withContext(Dispatchers.IO) {
        val apkUrl = release.apkUrl.trim()
        if (apkUrl.isEmpty()) {
            return@withContext InstallResult.Error("更新情報に APK のダウンロード URL が含まれていません。")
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
            val request = Request.Builder().url(apkUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext InstallResult.Error("APK のダウンロードに失敗しました (HTTP ${response.code})")
                }
                val body = response.body ?: return@withContext InstallResult.Error("APK データが空です。")
                tempApkFile.outputStream().use { out ->
                    body.byteStream().copyTo(out)
                }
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
