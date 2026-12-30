package com.supportlauncher.mobile.sync

import com.supportlauncher.mobile.auth.GoogleLoopbackOAuth
import com.supportlauncher.mobile.data.SecurePrefs
import com.supportlauncher.mobile.drive.GoogleDriveClient
import com.supportlauncher.mobile.emulator.EmulatorActivity
import com.supportlauncher.mobile.emulator.EmulatorConsole
import com.supportlauncher.mobile.emulator.EmulatorPaths
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.OkHttpClient
import java.io.File
import java.time.Instant
import java.util.concurrent.TimeUnit

class EmulatorSaveSyncManager(
    private val filesDir: File,
    private val prefs: SecurePrefs,
    private val drive: GoogleDriveClient,
) {
    suspend fun syncBeforeLaunch(
        console: EmulatorConsole,
        romFileName: String,
        sramFile: File,
    ): Boolean {
        if (!prefs.isSignedIn()) return false
        if (!EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) return false

        val remoteName = EmulatorSaveSyncLogic.toRemoteSaveFileName(romFileName)
        if (remoteName.isBlank()) return false

        val localInfo = EmulatorSaveSyncLogic.readNonEmptyLocalSave(sramFile, console)?.first
        val folder = prefs.folderName

        val indexJson = drive.readSavesIndex(folder) ?: return false
        val index = EmulatorSaveSyncLogic.parseIndex(indexJson)
        val remoteEntry = EmulatorSaveSyncLogic.findEntry(index, console.id, remoteName)
        if (!EmulatorSaveSyncLogic.shouldDownloadBeforeLaunch(localInfo, remoteEntry)) {
            return false
        }

        val bytes = drive.downloadSaveBytes(folder, console.id, remoteName) ?: return false
        if (bytes.isEmpty()) return false

        currentCoroutineContext().ensureActive()

        EmulatorSaveSyncLogic.backupLocalSaveBeforeReplace(
            sramFile = sramFile,
            backupDir = EmulatorPaths.saveSyncBackupDir(filesDir),
            console = console,
        )
        EmulatorActivity.writeSramAtomically(sramFile, bytes)
        val remoteUpdatedMs = EmulatorSaveSyncLogic.parseIsoMillis(remoteEntry?.updatedAt)
        if (remoteUpdatedMs != null && remoteUpdatedMs > 0L) {
            runCatching { sramFile.setLastModified(remoteUpdatedMs) }
        }
        return true
    }

    suspend fun uploadAfterSave(
        console: EmulatorConsole,
        romFileName: String,
        sramFile: File,
    ): Boolean {
        if (!prefs.isSignedIn()) return false
        if (!EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) return false

        val localRead = EmulatorSaveSyncLogic.readNonEmptyLocalSave(sramFile, console) ?: return false
        val (localInfo, bytes) = localRead
        val folder = prefs.folderName

        val existingIndexJson = drive.readSavesIndex(folder)
        val index = EmulatorSaveSyncLogic.parseIndex(existingIndexJson)
        val remoteEntry = EmulatorSaveSyncLogic.findEntry(index, console.id, localInfo.name)
        if (!EmulatorSaveSyncLogic.shouldUploadAfterSave(localInfo, remoteEntry)) {
            return false
        }

        drive.uploadSaveBytes(folder, console.id, localInfo.name, bytes)

        val updatedAtIso = Instant.ofEpochMilli(
            localInfo.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        ).toString()
        val nowIso = Instant.now().toString()
        val updatedIndex = EmulatorSaveSyncLogic.upsertEntry(
            index = index,
            entry = SaveIndexEntry(
                console = console.id,
                name = localInfo.name,
                sha256 = localInfo.sha256,
                size = localInfo.size,
                updatedAt = updatedAtIso,
                device = EmulatorSaveSyncLogic.DEVICE_ANDROID,
            ),
            nowIso = nowIso,
        )
        drive.writeSavesIndex(folder, EmulatorSaveSyncLogic.serializeIndex(updatedIndex))
        return true
    }

    companion object {
        fun create(
            filesDir: File,
            prefs: SecurePrefs,
            persistRefreshedToken: Boolean,
            timeoutSeconds: Long = 20L,
        ): EmulatorSaveSyncManager {
            val httpClient = OkHttpClient.Builder()
                .connectTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .readTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .writeTimeout(timeoutSeconds, TimeUnit.SECONDS)
                .build()
            val oauth = GoogleLoopbackOAuth(prefs, httpClient)
            val drive = GoogleDriveClient(httpClient) {
                oauth.getValidAccessToken(persistRefreshedToken = persistRefreshedToken)
            }
            return EmulatorSaveSyncManager(filesDir = filesDir, prefs = prefs, drive = drive)
        }
    }
}
