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

    suspend fun downloadAndInstall(context: Context, apkUrl: String): InstallResult = withContext(Dispatchers.IO) {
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

        runCatching {
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val apkFile = File(updatesDir, "support-launcher-mobile-update.apk")
            val request = Request.Builder().url(apkUrl).get().build()
            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    return@withContext InstallResult.Error("APK のダウンロードに失敗しました (HTTP ${response.code})")
                }
                val body = response.body ?: return@withContext InstallResult.Error("APK データが空です。")
                apkFile.outputStream().use { out ->
                    body.byteStream().copyTo(out)
                }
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
            InstallResult.Error(error.message ?: "アップデートに失敗しました。")
        }
    }
}
