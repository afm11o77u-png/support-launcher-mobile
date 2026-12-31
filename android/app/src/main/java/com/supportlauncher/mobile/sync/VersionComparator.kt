package com.supportlauncher.mobile.sync

import org.json.JSONObject
import kotlin.math.max

data class AndroidReleaseInfo(
    val versionCode: Int,
    val versionName: String,
    val apkUrl: String = "",
    val fileName: String = "",
    val sha256: String = "",
    val size: Long = 0L,
    val releaseNotes: String = "",
    val publishedAt: String = "",
)

object VersionComparator {
    fun parseLatestAndroidJson(json: String?): AndroidReleaseInfo? {
        if (json.isNullOrBlank()) return null
        return runCatching {
            val obj = JSONObject(json)
            val apkUrl = obj.optString("apkUrl", "").trim()
            val explicitFileName = obj.optString("fileName", "").trim()
            val fileName = explicitFileName.ifEmpty {
                apkUrl.substringAfterLast('/', "").substringBefore('?').trim()
            }
            if (fileName.isEmpty() && apkUrl.isEmpty()) return null
            AndroidReleaseInfo(
                versionCode = obj.optInt("versionCode", 0),
                versionName = obj.optString("versionName", "0.0.0").trim(),
                apkUrl = apkUrl,
                fileName = fileName,
                sha256 = obj.optString("sha256", "").trim().lowercase(),
                size = obj.optLong("size", 0L).coerceAtLeast(0L),
                releaseNotes = obj.optString("releaseNotes", ""),
                publishedAt = obj.optString("publishedAt", ""),
            )
        }.getOrNull()
    }

    fun isUpdateAvailable(
        currentVersionCode: Int,
        currentVersionName: String,
        remote: AndroidReleaseInfo,
    ): Boolean {
        if (remote.versionCode > 0 && currentVersionCode > 0 && remote.versionCode != currentVersionCode) {
            return remote.versionCode > currentVersionCode
        }
        return compareVersionNames(remote.versionName, currentVersionName) > 0
    }

    fun compareVersionNames(a: String, b: String): Int {
        val pa = parseParts(a)
        val pb = parseParts(b)
        val len = max(pa.size, pb.size)
        for (i in 0 until len) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }

    private fun parseParts(version: String): List<Int> {
        return version.trim()
            .removePrefix("v")
            .removePrefix("V")
            .split('.', '-', '+')
            .take(4)
            .map { it.filter(Char::isDigit).toIntOrNull() ?: 0 }
    }
}
