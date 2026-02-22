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
    const val BACKUP_MANUAL_WORK_TAG = "photo_backup_manual"
    const val BACKUP_PERIODIC_WORK_TAG = "photo_backup_periodic"
    // WorkManager 进度键：用于 app 端实时展示上传状态。
    const val PROGRESS_CURRENT_FILE = "current_file"
    const val PROGRESS_UPLOADED_COUNT = "uploaded_count"
    const val PROGRESS_TOTAL_COUNT = "total_count"
    const val PROGRESS_FAILED_COUNT = "failed_count"
    const val PROGRESS_UPLOADED_BYTES = "uploaded_bytes"
    const val PROGRESS_ELAPSED_MS = "elapsed_ms"

    data class BackupProgressSnapshot(
        val running: Boolean, // 当前是否有备份任务排队/执行
        val currentFile: String?, // 正在处理的文件名
        val uploadedCount: Int, // 已成功上传数量
        val totalCount: Int, // 本轮待上传总数量
        val failedCount: Int, // 本轮失败数量
        val uploadedBytes: Long, // 已上传字节
        val speedBytesPerSec: Long // 平均上传速度（字节/秒）
    )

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
            .addTag(BACKUP_PERIODIC_WORK_TAG)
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
            .addTag(BACKUP_MANUAL_WORK_TAG)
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
            info.state == WorkInfo.State.RUNNING ||
                (info.state == WorkInfo.State.ENQUEUED && info.tags.contains(BACKUP_MANUAL_WORK_TAG))
        }
    }

    suspend fun getBackupProgressSnapshot(context: Context): BackupProgressSnapshot {
        val manager = WorkManager.getInstance(context)
        val workInfos = withContext(Dispatchers.IO) {
            manager.getWorkInfosByTag(BACKUP_WORK_TAG).get()
        }
        if (workInfos.isEmpty()) {
            return BackupProgressSnapshot(
                running = false,
                currentFile = null,
                uploadedCount = 0,
                totalCount = 0,
                failedCount = 0,
                uploadedBytes = 0L,
                speedBytesPerSec = 0L
            )
        }

        val running = workInfos.any { info ->
            info.state == WorkInfo.State.RUNNING ||
                (info.state == WorkInfo.State.ENQUEUED && info.tags.contains(BACKUP_MANUAL_WORK_TAG))
        }
        val activeInfo = workInfos.minByOrNull { info ->
            when (info.state) {
                WorkInfo.State.RUNNING -> 0
                WorkInfo.State.ENQUEUED -> if (info.tags.contains(BACKUP_MANUAL_WORK_TAG)) 1 else 4
                WorkInfo.State.BLOCKED -> 2
                WorkInfo.State.SUCCEEDED -> 3
                WorkInfo.State.FAILED -> 5
                WorkInfo.State.CANCELLED -> 6
            }
        }

        val data = activeInfo?.progress
        val uploadedCount = data?.getInt(PROGRESS_UPLOADED_COUNT, 0) ?: 0
        val totalCount = data?.getInt(PROGRESS_TOTAL_COUNT, 0) ?: 0
        val failedCount = data?.getInt(PROGRESS_FAILED_COUNT, 0) ?: 0
        val uploadedBytes = data?.getLong(PROGRESS_UPLOADED_BYTES, 0L) ?: 0L
        val elapsedMs = data?.getLong(PROGRESS_ELAPSED_MS, 0L) ?: 0L
        val currentFile = data?.getString(PROGRESS_CURRENT_FILE)?.takeIf { it.isNotBlank() }
        val speedBytesPerSec = if (elapsedMs > 0L) {
            ((uploadedBytes * 1000L) / elapsedMs).coerceAtLeast(0L)
        } else {
            0L
        }

        return BackupProgressSnapshot(
            running = running,
            currentFile = currentFile,
            uploadedCount = uploadedCount,
            totalCount = totalCount,
            failedCount = failedCount,
            uploadedBytes = uploadedBytes,
            speedBytesPerSec = speedBytesPerSec
        )
    }

    fun stopBackupNow(context: Context, keepPeriodicSchedule: Boolean) {
        val manager = WorkManager.getInstance(context)
        // 停止当前手动任务与可能正在执行的周期任务。
        manager.cancelUniqueWork(ONE_TIME_WORK_NAME)
        manager.cancelUniqueWork(PERIODIC_WORK_NAME)
        if (keepPeriodicSchedule) {
            // 用户开启自动备份时，停止后立即恢复周期计划（不立即执行）。
            setPeriodicBackupEnabled(context, true)
        }
    }
}
