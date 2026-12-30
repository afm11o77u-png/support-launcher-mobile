package com.supportlauncher.mobile.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.workDataOf
import com.supportlauncher.mobile.emulator.EmulatorConsole
import java.util.concurrent.TimeUnit

class SaveSyncTriggerReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val consoleId = intent.getStringExtra(SaveUploadWorker.KEY_CONSOLE) ?: return
        val romFileName = intent.getStringExtra(SaveUploadWorker.KEY_ROM_FILE_NAME) ?: return
        val console = EmulatorConsole.fromId(consoleId) ?: return
        if (!EmulatorSaveSyncLogic.isSyncableRom(console, romFileName)) return

        val stem = romFileName.substringBeforeLast('.')
        val uniqueWorkName = "save_upload_${console.id}_$stem"

        val request = OneTimeWorkRequestBuilder<SaveUploadWorker>()
            .setInputData(
                workDataOf(
                    SaveUploadWorker.KEY_CONSOLE to console.id,
                    SaveUploadWorker.KEY_ROM_FILE_NAME to romFileName,
                ),
            )
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.SECONDS)
            .build()

        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
            uniqueWorkName,
            ExistingWorkPolicy.REPLACE,
            request,
        )
    }

    companion object {
        fun triggerUpload(context: Context, console: EmulatorConsole, romFileName: String) {
            val intent = Intent(context, SaveSyncTriggerReceiver::class.java).apply {
                putExtra(SaveUploadWorker.KEY_CONSOLE, console.id)
                putExtra(SaveUploadWorker.KEY_ROM_FILE_NAME, romFileName)
            }
            context.sendBroadcast(intent)
        }
    }
}
