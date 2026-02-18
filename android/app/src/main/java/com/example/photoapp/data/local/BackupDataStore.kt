package com.example.photoapp.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

// 独立存储备份配置，避免和登录信息互相污染。
private val Context.backupDataStore: DataStore<Preferences> by preferencesDataStore(name = "backup_prefs")

/**
 * 备份配置持久化
 */
class BackupDataStore(private val context: Context) {

    companion object {
        private val SELECTED_BUCKET_IDS_KEY = stringSetPreferencesKey("selected_bucket_ids")
        private val AUTO_BACKUP_ENABLED_KEY = booleanPreferencesKey("auto_backup_enabled")
        private val BUCKET_CHECKPOINTS_KEY = stringPreferencesKey("bucket_checkpoints")
        private val LAST_BACKUP_AT_KEY = longPreferencesKey("last_backup_at")
        private val LAST_BACKUP_MESSAGE_KEY = stringPreferencesKey("last_backup_message")
    }

    // 已选中的相册 bucket id 集合
    val selectedBucketIds: Flow<Set<String>> = context.backupDataStore.data.map { prefs ->
        prefs[SELECTED_BUCKET_IDS_KEY] ?: emptySet()
    }

    // 是否开启自动备份
    val autoBackupEnabled: Flow<Boolean> = context.backupDataStore.data.map { prefs ->
        prefs[AUTO_BACKUP_ENABLED_KEY] ?: false
    }

    // 各 bucket 最近一次已上传的时间戳（秒）
    val bucketCheckpoints: Flow<Map<String, Long>> = context.backupDataStore.data.map { prefs ->
        decodeCheckpoints(prefs[BUCKET_CHECKPOINTS_KEY].orEmpty())
    }

    // 最近一次备份完成时间（秒）
    val lastBackupAt: Flow<Long?> = context.backupDataStore.data.map { prefs ->
        prefs[LAST_BACKUP_AT_KEY]
    }

    // 最近一次备份结果文案
    val lastBackupMessage: Flow<String?> = context.backupDataStore.data.map { prefs ->
        prefs[LAST_BACKUP_MESSAGE_KEY]
    }

    suspend fun saveSelectedBucketIds(bucketIds: Set<String>) {
        context.backupDataStore.edit { prefs ->
            prefs[SELECTED_BUCKET_IDS_KEY] = bucketIds
        }
    }

    suspend fun saveAutoBackupEnabled(enabled: Boolean) {
        context.backupDataStore.edit { prefs ->
            prefs[AUTO_BACKUP_ENABLED_KEY] = enabled
        }
    }

    suspend fun saveBucketCheckpoints(checkpoints: Map<String, Long>) {
        context.backupDataStore.edit { prefs ->
            prefs[BUCKET_CHECKPOINTS_KEY] = encodeCheckpoints(checkpoints)
        }
    }

    suspend fun updateBucketCheckpoint(bucketId: String, checkpointSec: Long) {
        context.backupDataStore.edit { prefs ->
            val existing = decodeCheckpoints(prefs[BUCKET_CHECKPOINTS_KEY].orEmpty()).toMutableMap()
            val oldValue = existing[bucketId] ?: 0L
            if (checkpointSec > oldValue) {
                existing[bucketId] = checkpointSec
                prefs[BUCKET_CHECKPOINTS_KEY] = encodeCheckpoints(existing)
            }
        }
    }

    suspend fun saveBackupResult(finishedAtSec: Long, message: String) {
        context.backupDataStore.edit { prefs ->
            prefs[LAST_BACKUP_AT_KEY] = finishedAtSec
            prefs[LAST_BACKUP_MESSAGE_KEY] = message
        }
    }

    private fun encodeCheckpoints(checkpoints: Map<String, Long>): String {
        return checkpoints.entries
            .sortedBy { it.key }
            .joinToString(separator = ";") { (bucketId, checkpoint) ->
                "$bucketId:$checkpoint"
            }
    }

    private fun decodeCheckpoints(raw: String): Map<String, Long> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, Long>()
        raw.split(';')
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .forEach { pair ->
                val sep = pair.indexOf(':')
                if (sep <= 0 || sep >= pair.length - 1) return@forEach
                val key = pair.substring(0, sep)
                val value = pair.substring(sep + 1).toLongOrNull() ?: return@forEach
                out[key] = value
            }
        return out
    }
}
