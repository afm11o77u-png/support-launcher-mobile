package com.supportlauncher.mobile.sync

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.supportlauncher.mobile.auth.OAuthException
import com.supportlauncher.mobile.data.SecurePrefs
import com.supportlauncher.mobile.drive.DriveApiException
import com.supportlauncher.mobile.emulator.EmulatorConsole
import com.supportlauncher.mobile.emulator.EmulatorPaths

class SaveUploadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val consoleId = inputData.getString(KEY_CONSOLE) ?: return Result.success()
        val romFileName = inputData.getString(KEY_ROM_FILE_NAME) ?: return Result.success()
        val console = EmulatorConsole.fromId(consoleId) ?: return Result.success()
        if (!EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) {
            return Result.success()
        }

        val prefs = SecurePrefs(applicationContext)
        if (!prefs.isSignedIn()) {
            return Result.success()
        }

        val sramFile = EmulatorPaths.sramFile(applicationContext.filesDir, console, romFileName)
        if (!sramFile.isFile || sramFile.length() <= 0L) {
            return Result.success()
        }

        val manager = EmulatorSaveSyncManager.create(
            context = applicationContext,
            filesDir = applicationContext.filesDir,
            prefs = prefs,
            persistRefreshedToken = true,
            timeoutSeconds = 30L,
        )

        Log.i(TAG, "SaveUploadWorker start: console=${console.id} rom=$romFileName attempt=$runAttemptCount")

        return runCatching {
            val uploaded = manager.uploadAfterSave(console, romFileName, sramFile)
            prefs.recordSaveSyncSuccess(if (uploaded) "↑1" else "変更なし")
            Result.success()
        }.getOrElse { err ->
            if (err is DriveApiException) {
                Log.e(
                    TAG,
                    "SaveUploadWorker failed: console=${console.id} rom=$romFileName status=${err.status} body=${err.responseBody}",
                    err,
                )
            } else {
                Log.e(
                    TAG,
                    "SaveUploadWorker failed: console=${console.id} rom=$romFileName error=${err.javaClass.simpleName}: ${err.message}",
                    err,
                )
            }
            prefs.recordSaveSyncFailure(EmulatorSaveSyncLogic.formatSaveSyncError(err))
            val nonRetryable = err is OAuthException || (err is DriveApiException && (err.status == 401 || err.status == 403))
            if (!nonRetryable && runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        private const val TAG = "SaveSync"
        const val KEY_CONSOLE = "console"
        const val KEY_ROM_FILE_NAME = "rom_file_name"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
