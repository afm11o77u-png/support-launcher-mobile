package com.supportlauncher.mobile.sync

import android.content.Context
import android.util.Log
import com.supportlauncher.mobile.auth.GoogleDriveAuthManager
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

data class SaveSyncBatchResult(
    val uploaded: Int,
    val downloaded: Int,
) {
    fun summaryDetail(): String? {
        if (uploaded == 0 && downloaded == 0) return "変更なし"
        val parts = mutableListOf<String>()
        if (uploaded > 0) parts.add("↑$uploaded")
        if (downloaded > 0) parts.add("↓$downloaded")
        return parts.joinToString(" ")
    }
}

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
        if (EmulatorSaveSyncLogic.isBlankSaveBytes(bytes)) return false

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
        Log.i(TAG, "syncBeforeLaunch downloaded: ${console.id}/$remoteName (${bytes.size} bytes)")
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
            Log.i(TAG, "uploadAfterSave skipped (unchanged): ${console.id}/${localInfo.name}")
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
        Log.i(TAG, "uploadAfterSave uploaded: ${console.id}/${localInfo.name} (${bytes.size} bytes)")
        return true
    }

    suspend fun syncAllSaves(): SaveSyncBatchResult {
        if (!prefs.isSignedIn()) return SaveSyncBatchResult(uploaded = 0, downloaded = 0)
        val folder = prefs.folderName
        val existingIndexJson = drive.readSavesIndex(folder)
        var index = EmulatorSaveSyncLogic.parseIndex(existingIndexJson)
        var indexDirty = false
        var uploaded = 0
        var downloaded = 0

        for (console in listOf(EmulatorConsole.FC, EmulatorConsole.SFC)) {
            val savesDir = EmulatorPaths.savesDir(filesDir, console)
            val romsDir = EmulatorPaths.romsDir(filesDir, console)

            val syncableRomStems = HashSet<String>()
            val fdsOnlyStems = HashSet<String>()
            if (romsDir.isDirectory) {
                val romFiles = romsDir.listFiles { f -> f.isFile } ?: emptyArray()
                for (rom in romFiles) {
                    val stem = rom.name.substringBeforeLast('.')
                    if (stem.isBlank()) continue
                    if (EmulatorSaveSyncLogic.isSyncableRom(console, rom.name)) {
                        syncableRomStems.add(stem.lowercase())
                    } else if (rom.name.substringAfterLast('.', "").equals("fds", ignoreCase = true)) {
                        fdsOnlyStems.add(stem.lowercase())
                    }
                }
            }

            val candidateMap = LinkedHashMap<String, File>()
            if (savesDir.isDirectory) {
                val localSaves = savesDir.listFiles { f ->
                    f.isFile && f.name.endsWith(".srm", ignoreCase = true)
                } ?: emptyArray()
                for (file in localSaves) {
                    val stemLower = file.name.substringBeforeLast('.').lowercase()
                    if (stemLower in fdsOnlyStems && stemLower !in syncableRomStems) {
                        continue
                    }
                    candidateMap[file.name.lowercase()] = file
                }
            }

            for (remoteEntry in index.files) {
                if (!remoteEntry.console.equals(console.id, ignoreCase = true)) continue
                if (!remoteEntry.name.endsWith(".srm", ignoreCase = true)) continue
                val key = remoteEntry.name.lowercase()
                if (key in candidateMap) continue
                val stemLower = remoteEntry.name.substringBeforeLast('.').lowercase()
                if (stemLower in syncableRomStems) {
                    candidateMap[key] = File(savesDir, remoteEntry.name)
                }
            }

            for ((_, sramFile) in candidateMap) {
                currentCoroutineContext().ensureActive()
                val localRead = EmulatorSaveSyncLogic.readNonEmptyLocalSave(sramFile, console)
                val localInfo = localRead?.first
                val remoteEntry = EmulatorSaveSyncLogic.findEntry(index, console.id, sramFile.name)
                val targetName = remoteEntry?.name ?: sramFile.name

                when (EmulatorSaveSyncLogic.decideBidirectionalAction(localInfo, remoteEntry)) {
                    SaveSyncAction.DOWNLOAD -> {
                        val bytes = drive.downloadSaveBytes(folder, console.id, targetName)
                        if (bytes != null && !EmulatorSaveSyncLogic.isBlankSaveBytes(bytes)) {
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
                            downloaded++
                            Log.i(TAG, "syncAllSaves downloaded: ${console.id}/$targetName (${bytes.size} bytes)")
                        } else if (bytes != null && localRead != null) {
                            index = uploadSaveEntry(folder, index, localRead.first, localRead.second)
                            indexDirty = true
                            uploaded++
                            Log.i(TAG, "syncAllSaves uploaded over blank remote: ${console.id}/${localRead.first.name} (${localRead.second.size} bytes)")
                        }
                    }
                    SaveSyncAction.UPLOAD -> {
                        val bytes = localRead!!.second
                        val info = localRead.first
                        index = uploadSaveEntry(folder, index, info, bytes)
                        indexDirty = true
                        uploaded++
                        Log.i(TAG, "syncAllSaves uploaded: ${console.id}/${info.name} (${bytes.size} bytes)")
                    }
                    SaveSyncAction.NONE -> Unit
                }
            }
        }

        if (indexDirty) {
            drive.writeSavesIndex(folder, EmulatorSaveSyncLogic.serializeIndex(index))
        }
        Log.i(TAG, "syncAllSaves completed: uploaded=$uploaded downloaded=$downloaded")
        return SaveSyncBatchResult(uploaded = uploaded, downloaded = downloaded)
    }

    private suspend fun uploadSaveEntry(
        folder: String,
        index: SaveIndexDocument,
        info: LocalSaveInfo,
        bytes: ByteArray,
    ): SaveIndexDocument {
        drive.uploadSaveBytes(folder, info.console, info.name, bytes)
        val updatedAtIso = Instant.ofEpochMilli(
            info.updatedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis(),
        ).toString()
        return EmulatorSaveSyncLogic.upsertEntry(
            index = index,
            entry = SaveIndexEntry(
                console = info.console,
                name = info.name,
                sha256 = info.sha256,
                size = info.size,
                updatedAt = updatedAtIso,
                device = EmulatorSaveSyncLogic.DEVICE_ANDROID,
            ),
            nowIso = Instant.now().toString(),
        )
    }

    companion object {
        private const val TAG = "SaveSync"

        fun create(
            context: Context,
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
            val authManager = GoogleDriveAuthManager(context.applicationContext, prefs, httpClient)
            val drive = GoogleDriveClient(
                httpClient = httpClient,
                tokenProvider = {
                    authManager.getValidAccessToken(persistRefreshedToken = persistRefreshedToken)
                },
                onUnauthorized = { failedToken ->
                    authManager.refreshAfterUnauthorized(
                        failedToken = failedToken,
                        persistRefreshedToken = persistRefreshedToken,
                    )
                },
            )
            return EmulatorSaveSyncManager(filesDir = filesDir, prefs = prefs, drive = drive)
        }
    }
}
