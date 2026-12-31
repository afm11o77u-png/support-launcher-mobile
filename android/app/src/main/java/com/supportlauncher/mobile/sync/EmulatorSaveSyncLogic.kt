package com.supportlauncher.mobile.sync

import com.supportlauncher.mobile.auth.OAuthException
import com.supportlauncher.mobile.drive.DriveApiException
import com.supportlauncher.mobile.emulator.EmulatorConsole
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

enum class SaveSyncAction {
    DOWNLOAD,
    UPLOAD,
    NONE,
}

data class LocalSaveInfo(
    val console: String,
    val name: String,
    val sha256: String,
    val size: Long,
    val updatedAtMs: Long,
)

data class SaveIndexEntry(
    val console: String,
    val name: String,
    val sha256: String,
    val size: Long,
    val updatedAt: String,
    val device: String,
)

data class SaveIndexDocument(
    val schemaVersion: Int = 1,
    val updatedAt: String = "",
    val device: String = EmulatorSaveSyncLogic.DEVICE_ANDROID,
    val files: List<SaveIndexEntry> = emptyList(),
)

object EmulatorSaveSyncLogic {
    const val DEVICE_ANDROID = "android"
    const val DEFAULT_MAX_BACKUPS_PER_GAME = 5

    private val backupTimestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd-HHmmssSSS").withZone(ZoneId.systemDefault())
    private val statusTimestampFormatter: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault())

    fun isSyncableRom(console: EmulatorConsole, romFileName: String): Boolean {
        val trimmed = romFileName.trim()
        if (trimmed.isEmpty()) return false
        if (console != EmulatorConsole.FC && console != EmulatorConsole.SFC) return false
        val ext = trimmed.substringAfterLast('.', "").lowercase()
        return ext != "fds"
    }

    fun toRemoteSaveFileName(romFileName: String): String {
        val trimmed = romFileName.trim()
        if (trimmed.isEmpty()) return ""
        val stem = trimmed.substringBeforeLast('.')
        return if (stem.isBlank()) "" else "$stem.srm"
    }

    fun computeSha256Hex(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
        val sb = StringBuilder(digest.size * 2)
        for (b in digest) {
            sb.append(Character.forDigit((b.toInt() ushr 4) and 0xF, 16))
            sb.append(Character.forDigit(b.toInt() and 0xF, 16))
        }
        return sb.toString()
    }

    fun isBlankSaveBytes(bytes: ByteArray): Boolean {
        if (bytes.isEmpty()) return true
        val first = bytes[0]
        for (i in 1 until bytes.size) {
            if (bytes[i] != first) return false
        }
        return true
    }

    fun readNonEmptyLocalSave(sramFile: File, console: EmulatorConsole): Pair<LocalSaveInfo, ByteArray>? {
        if (!sramFile.isFile || sramFile.length() <= 0L) return null
        val bytes = runCatching { sramFile.readBytes() }.getOrNull() ?: return null
        if (isBlankSaveBytes(bytes)) return null
        val info = LocalSaveInfo(
            console = console.id,
            name = sramFile.name,
            sha256 = computeSha256Hex(bytes),
            size = bytes.size.toLong(),
            updatedAtMs = sramFile.lastModified(),
        )
        return info to bytes
    }

    fun parseIndex(json: String?): SaveIndexDocument {
        if (json.isNullOrBlank()) return SaveIndexDocument()
        val obj = runCatching { JSONObject(json) }.getOrNull() ?: return SaveIndexDocument()
        val schemaVersion = obj.optInt("schemaVersion", 1)
        val updatedAt = obj.optString("updatedAt", "")
        val device = obj.optString("device", "")
        val arr = obj.optJSONArray("files") ?: JSONArray()
        val entries = ArrayList<SaveIndexEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val console = item.optString("console", "").trim().lowercase()
            val name = item.optString("name", "").trim()
            if (console.isEmpty() || name.isEmpty()) continue
            entries.add(
                SaveIndexEntry(
                    console = console,
                    name = name,
                    sha256 = item.optString("sha256", "").trim().lowercase(),
                    size = item.optLong("size", 0L),
                    updatedAt = item.optString("updatedAt", "").trim(),
                    device = item.optString("device", "").trim(),
                ),
            )
        }
        return SaveIndexDocument(
            schemaVersion = schemaVersion,
            updatedAt = updatedAt,
            device = device,
            files = entries,
        )
    }

    fun findEntry(index: SaveIndexDocument, console: String, name: String): SaveIndexEntry? {
        val normConsole = console.trim().lowercase()
        return index.files.firstOrNull {
            it.console.equals(normConsole, ignoreCase = true) &&
                it.name.equals(name, ignoreCase = true)
        }
    }

    fun upsertEntry(
        index: SaveIndexDocument,
        entry: SaveIndexEntry,
        nowIso: String,
    ): SaveIndexDocument {
        val filtered = index.files.filterNot {
            it.console.equals(entry.console, ignoreCase = true) &&
                it.name.equals(entry.name, ignoreCase = true)
        }
        return SaveIndexDocument(
            schemaVersion = 1,
            updatedAt = nowIso,
            device = DEVICE_ANDROID,
            files = filtered + entry,
        )
    }

    fun serializeIndex(index: SaveIndexDocument): String {
        val filesArr = JSONArray()
        for (entry in index.files) {
            filesArr.put(
                JSONObject().apply {
                    put("console", entry.console)
                    put("name", entry.name)
                    put("sha256", entry.sha256)
                    put("size", entry.size)
                    put("updatedAt", entry.updatedAt)
                    put("device", entry.device)
                },
            )
        }
        return JSONObject().apply {
            put("schemaVersion", index.schemaVersion)
            put("updatedAt", index.updatedAt)
            put("device", index.device)
            put("files", filesArr)
        }.toString(2)
    }

    fun shouldDownloadBeforeLaunch(local: LocalSaveInfo?, remote: SaveIndexEntry?): Boolean {
        if (remote == null || remote.size <= 0L || remote.sha256.isBlank()) return false
        if (local == null || local.size <= 0L || local.sha256.isBlank()) return true
        if (local.sha256.equals(remote.sha256, ignoreCase = true)) return false
        val remoteUpdatedMs = parseIsoMillis(remote.updatedAt) ?: return false
        return remoteUpdatedMs > local.updatedAtMs
    }

    fun shouldTriggerUploadOnExitOrPause(launchSha256: String?, currentBytes: ByteArray): Boolean {
        if (isBlankSaveBytes(currentBytes)) return false
        val currentSha256 = computeSha256Hex(currentBytes)
        if (launchSha256.isNullOrBlank()) return true
        return !currentSha256.equals(launchSha256, ignoreCase = true)
    }

    fun shouldUploadAfterSave(local: LocalSaveInfo?, remote: SaveIndexEntry?): Boolean {
        if (local == null || local.size <= 0L || local.sha256.isBlank()) return false
        if (remote == null || remote.size <= 0L || remote.sha256.isBlank()) return true
        return !local.sha256.equals(remote.sha256, ignoreCase = true)
    }

    fun decideBidirectionalAction(local: LocalSaveInfo?, remote: SaveIndexEntry?): SaveSyncAction {
        if (shouldDownloadBeforeLaunch(local, remote)) return SaveSyncAction.DOWNLOAD
        if (shouldUploadAfterSave(local, remote)) return SaveSyncAction.UPLOAD
        return SaveSyncAction.NONE
    }

    fun formatSaveSyncSuccess(epochMs: Long, detail: String? = null): String {
        val timeStr = statusTimestampFormatter.format(Instant.ofEpochMilli(epochMs))
        return if (detail.isNullOrBlank()) {
            "セーブ同期: 成功 ($timeStr)"
        } else {
            "セーブ同期: 成功 ($timeStr・$detail)"
        }
    }

    fun formatSaveSyncError(error: Throwable): String {
        if (error is DriveApiException) {
            return when (error.status) {
                401 -> "セーブ同期: 失敗 (401 再サインインが必要)"
                403 -> "セーブ同期: 失敗 (403 権限不足・設定で再サインインしてください)"
                else -> {
                    val detail = extractDriveErrorMessage(error.responseBody)
                        ?: error.message
                        ?: "Drive API エラー"
                    "セーブ同期: 失敗 (${error.status} ${sanitizeSingleLine(detail)})"
                }
            }
        }
        if (error is OAuthException) {
            val detail = sanitizeSingleLine(error.message ?: "認証エラー")
            return "セーブ同期: 失敗 ($detail)"
        }
        val detail = sanitizeSingleLine(error.message ?: error.javaClass.simpleName)
        return "セーブ同期: 失敗 ($detail)"
    }

    private fun extractDriveErrorMessage(responseBody: String): String? {
        if (responseBody.isBlank()) return null
        val root = runCatching { JSONObject(responseBody) }.getOrNull() ?: return null
        val err = root.optJSONObject("error") ?: return null
        return err.optString("message", "").trim().takeIf { it.isNotEmpty() }
    }

    private fun sanitizeSingleLine(text: String): String {
        return text.replace('\r', ' ').replace('\n', ' ').trim().take(120)
    }

    fun parseIsoMillis(iso: String?): Long? {
        if (iso.isNullOrBlank()) return null
        return runCatching { Instant.parse(iso.trim()).toEpochMilli() }.getOrNull()
    }

    fun backupLocalSaveBeforeReplace(
        sramFile: File,
        backupDir: File,
        console: EmulatorConsole,
        now: Instant = Instant.now(),
        maxBackupsPerGame: Int = DEFAULT_MAX_BACKUPS_PER_GAME,
    ): File? {
        if (!sramFile.isFile || sramFile.length() <= 0L) return null
        if (!backupDir.exists()) {
            backupDir.mkdirs()
        }
        val prefix = "${console.id}_${sramFile.name}"
        val stamp = backupTimestampFormatter.format(now)
        var backupFile = File(backupDir, "$prefix.$stamp.bak")
        var suffix = 1
        while (backupFile.exists()) {
            backupFile = File(backupDir, "$prefix.${stamp}_$suffix.bak")
            suffix++
        }
        sramFile.copyTo(backupFile, overwrite = false)

        if (maxBackupsPerGame > 0) {
            val existing = backupDir.listFiles { file ->
                file.isFile &&
                    file.name.startsWith("$prefix.") &&
                    file.name.endsWith(".bak")
            }?.sortedByDescending { it.name } ?: emptyList()

            for (i in maxBackupsPerGame until existing.size) {
                runCatching { existing[i].delete() }
            }
        }

        return backupFile
    }
}
