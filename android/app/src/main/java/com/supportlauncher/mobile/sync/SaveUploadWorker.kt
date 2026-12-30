package com.supportlauncher.mobile.sync

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.supportlauncher.mobile.data.SecurePrefs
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
            filesDir = applicationContext.filesDir,
            prefs = prefs,
            persistRefreshedToken = true,
            timeoutSeconds = 30L,
        )

        return runCatching {
            manager.uploadAfterSave(console, romFileName, sramFile)
            Result.success()
        }.getOrElse {
            if (runAttemptCount < MAX_RETRY_ATTEMPTS) Result.retry() else Result.failure()
        }
    }

    companion object {
        const val KEY_CONSOLE = "console"
        const val KEY_ROM_FILE_NAME = "rom_file_name"
        private const val MAX_RETRY_ATTEMPTS = 3
    }
}
