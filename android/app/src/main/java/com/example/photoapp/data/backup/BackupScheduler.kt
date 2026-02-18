package com.example.photoapp.data.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * 备份任务调度器
 */
object BackupScheduler {
    const val PERIODIC_WORK_NAME = "photo_periodic_backup"
    const val ONE_TIME_WORK_NAME = "photo_manual_backup"
    const val BACKUP_WORK_TAG = "photo_backup"

    private fun backupConstraints(): Constraints {
        return Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
    }

    fun setPeriodicBackupEnabled(context: Context, enabled: Boolean) {
        val manager = WorkManager.getInstance(context)
        if (!enabled) {
            manager.cancelUniqueWork(PERIODIC_WORK_NAME)
            return
        }

        val request = PeriodicWorkRequestBuilder<PhotoBackupWorker>(12, TimeUnit.HOURS)
            .setConstraints(backupConstraints())
            .addTag(BACKUP_WORK_TAG)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()

        manager.enqueueUniquePeriodicWork(
            PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }

    fun enqueueManualBackup(context: Context) {
        val manager = WorkManager.getInstance(context)
        val request = OneTimeWorkRequestBuilder<PhotoBackupWorker>()
            .setConstraints(backupConstraints())
            .addTag(BACKUP_WORK_TAG)
            .setBackoffCriteria(BackoffPolicy.LINEAR, 15, TimeUnit.MINUTES)
            .build()

        manager.enqueueUniqueWork(
            ONE_TIME_WORK_NAME,
            ExistingWorkPolicy.REPLACE,
            request
        )
    }

    suspend fun isBackupRunning(context: Context): Boolean {
        val manager = WorkManager.getInstance(context)
        val workInfos = withContext(Dispatchers.IO) {
            manager.getWorkInfosByTag(BACKUP_WORK_TAG).get()
        }
        return workInfos.any { info ->
            info.state == WorkInfo.State.ENQUEUED || info.state == WorkInfo.State.RUNNING
        }
    }
}
