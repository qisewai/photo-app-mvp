package com.example.photoapp.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Logout
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.example.photoapp.data.model.BackupBucketItem
import com.example.photoapp.data.model.BackupStatusResponse
import com.example.photoapp.data.model.RootItem
import com.example.photoapp.data.model.ScanJobItem
import com.example.photoapp.ui.PhotoViewModel
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 设置界面
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: PhotoViewModel,
    onBack: () -> Unit,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    Scaffold(
        modifier = modifier.fillMaxSize(),
        topBar = {
            TopAppBar(
                title = { Text("设置", fontWeight = FontWeight.SemiBold) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    scrolledContainerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.9f)
                )
            )
        }
    ) { paddingValues ->
        SettingsContent(
            viewModel = viewModel,
            onLogout = onLogout,
            modifier = Modifier.fillMaxSize(),
            contentPadding = paddingValues
        )
    }
}

/**
 * 设置内容区域（可嵌入主页面 tab）
 */
@Composable
fun SettingsContent(
    viewModel: PhotoViewModel,
    onLogout: () -> Unit,
    modifier: Modifier = Modifier,
    contentPadding: PaddingValues = PaddingValues()
) {
    val currentUser = viewModel.uiState.currentUser
    val roots = viewModel.uiState.roots
    val scanJobs = viewModel.uiState.scanJobs
    val scanStarting = viewModel.uiState.scanStarting
    val backupStatus = viewModel.uiState.backupStatus
    val backupBuckets = viewModel.uiState.backupBuckets
    val selectedBackupBucketIds = viewModel.uiState.selectedBackupBucketIds
    val autoBackupEnabled = viewModel.uiState.autoBackupEnabled
    val backupRunning = viewModel.uiState.backupRunning
    val backupLastRunAt = viewModel.uiState.backupLastRunAt
    val backupLastMessage = viewModel.uiState.backupLastMessage
    val backupCurrentFile = viewModel.uiState.backupCurrentFile
    val backupUploadedCount = viewModel.uiState.backupUploadedCount
    val backupTotalCount = viewModel.uiState.backupTotalCount
    val backupFailedCount = viewModel.uiState.backupFailedCount
    val backupUploadedBytes = viewModel.uiState.backupUploadedBytes
    val backupSpeedBytesPerSec = viewModel.uiState.backupSpeedBytesPerSec

    // 进入设置页时拉取最新配置。
    LaunchedEffect(Unit) {
        viewModel.loadRoots()
        viewModel.loadScanJobs()
        viewModel.refreshBackupStatus()
    }
    // 设置页展示期间实时同步扫描任务与目录，退出页面后停止轮询。
    DisposableEffect(Unit) {
        viewModel.startScanProgressMonitor()
        onDispose {
            viewModel.stopScanProgressMonitor()
        }
    }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(contentPadding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 16.dp)
    ) {
        item {
            UserInfoCard(
                username = currentUser?.username ?: "未知用户",
                isAdmin = currentUser?.isAdmin ?: false
            )
        }

        item {
            ScanOverviewSection(
                roots = roots,
                scanJobs = scanJobs,
                scanStarting = scanStarting,
                onStartScan = { viewModel.startScan() },
                onStopScan = { jobId -> viewModel.stopScanJob(jobId) }
            )
        }

        item {
            BackupSection(
                backupStatus = backupStatus,
                buckets = backupBuckets,
                selectedBucketIds = selectedBackupBucketIds,
                autoBackupEnabled = autoBackupEnabled,
                backupRunning = backupRunning,
                backupLastRunAt = backupLastRunAt,
                backupLastMessage = backupLastMessage,
                backupCurrentFile = backupCurrentFile,
                backupUploadedCount = backupUploadedCount,
                backupTotalCount = backupTotalCount,
                backupFailedCount = backupFailedCount,
                backupUploadedBytes = backupUploadedBytes,
                backupSpeedBytesPerSec = backupSpeedBytesPerSec,
                onToggleAutoBackup = { enabled -> viewModel.setAutoBackupEnabled(enabled) },
                onTriggerBackupNow = { viewModel.triggerBackupNow() },
                onStopBackupNow = { viewModel.stopBackupNow() },
                onToggleBucket = { bucketId, checked -> viewModel.toggleBackupBucket(bucketId, checked) },
                viewModel = viewModel
            )
        }

        item {
            LogoutButton(onLogout = onLogout)
        }
    }
}

/**
 * 用户信息卡片
 */
@Composable
private fun UserInfoCard(
    username: String,
    isAdmin: Boolean,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(56.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.primaryContainer),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = username.take(1).uppercase(),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer
                )
            }

            Spacer(modifier = Modifier.width(16.dp))

            Column {
                Text(
                    text = username,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                if (isAdmin) {
                    Text(
                        text = "管理员",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

/**
 * 扫描目录 + 当前任务（合并展示）
 */
@Composable
private fun ScanOverviewSection(
    roots: List<RootItem>,
    scanJobs: List<ScanJobItem>,
    scanStarting: Boolean,
    onStartScan: () -> Unit,
    onStopScan: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(true) }
    // 仅展示当前任务：排队中/运行中
    val activeJobs = scanJobs.filter { it.isActive() }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "扫描任务",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "目录 ${roots.size} 个，当前任务 ${activeJobs.size} 个",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
                Icon(
                    imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    contentDescription = if (expanded) "收起" else "展开"
                )
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Divider()

                    Text(
                        text = "已配置扫描目录",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                    if (roots.isEmpty()) {
                        Text(
                            text = "暂无扫描目录（请在 Web 管理端配置）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    } else {
                        roots.forEach { root ->
                            RootReadonlyItemRow(root = root)
                        }
                    }

                    Button(
                        onClick = onStartScan,
                        enabled = !scanStarting && activeJobs.isEmpty(),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp)
                    ) {
                        Icon(Icons.Default.PlayArrow, contentDescription = null)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            when {
                                scanStarting -> "正在启动扫描..."
                                activeJobs.isNotEmpty() -> "扫描进行中"
                                else -> "启动扫描任务"
                            }
                        )
                    }

                    Divider()
                    Text(
                        text = "当前扫描任务",
                        style = MaterialTheme.typography.titleSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                    if (activeJobs.isEmpty()) {
                        Text(
                            text = "暂无运行中的扫描任务",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.outline,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                        )
                    } else {
                        activeJobs.forEach { job ->
                            ActiveScanJobCard(
                                job = job,
                                onStop = { onStopScan(job.jobId) },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * 扫描目录行（只读）
 */
@Composable
private fun RootReadonlyItemRow(
    root: RootItem,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Icon(
            imageVector = Icons.Default.Folder,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.outline,
            modifier = Modifier.size(18.dp)
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = root.rootPath,
                style = MaterialTheme.typography.bodyMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                text = "更新于 ${formatTimestamp(root.updatedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

/**
 * 当前扫描任务卡片（仅活跃任务）
 */
@Composable
private fun ActiveScanJobCard(
    job: ScanJobItem,
    onStop: () -> Unit,
    modifier: Modifier = Modifier
) {
    val statusColor = when (job.status) {
        "queued" -> MaterialTheme.colorScheme.secondary
        "running" -> MaterialTheme.colorScheme.primary
        else -> MaterialTheme.colorScheme.outline
    }
    val statusText = when (job.status) {
        "queued" -> "排队中"
        "running" -> "运行中"
        else -> job.status
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(statusColor)
                    )
                    Text(
                        text = statusText,
                        style = MaterialTheme.typography.labelLarge,
                        color = statusColor,
                        fontWeight = FontWeight.Medium
                    )
                    if (job.status == "running") {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp
                        )
                    }
                }
                IconButton(onClick = onStop, modifier = Modifier.size(30.dp)) {
                    Icon(
                        imageVector = Icons.Default.Stop,
                        contentDescription = "停止扫描",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            if (!job.rootPath.isNullOrBlank()) {
                Text(
                    text = "目录: ${job.rootPath}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("已扫 ${job.scannedFiles}", style = MaterialTheme.typography.bodySmall)
                Text("媒体 ${job.mediaFiles}", style = MaterialTheme.typography.bodySmall)
                Text("新增 ${job.indexedFiles}", style = MaterialTheme.typography.bodySmall)
            }

            if (!job.currentFile.isNullOrBlank()) {
                Text(
                    text = "当前: ${job.currentFile}",
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            Text(
                text = "开始于 ${formatTimestamp(job.queuedAt)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.outline
            )
        }
    }
}

/**
 * 手机照片备份配置
 */
@Composable
private fun BackupSection(
    backupStatus: BackupStatusResponse?,
    buckets: List<BackupBucketItem>,
    selectedBucketIds: Set<String>,
    autoBackupEnabled: Boolean,
    backupRunning: Boolean,
    backupLastRunAt: Long?,
    backupLastMessage: String,
    backupCurrentFile: String,
    backupUploadedCount: Int,
    backupTotalCount: Int,
    backupFailedCount: Int,
    backupUploadedBytes: Long,
    backupSpeedBytesPerSec: Long,
    onToggleAutoBackup: (Boolean) -> Unit,
    onTriggerBackupNow: () -> Unit,
    onStopBackupNow: () -> Unit,
    onToggleBucket: (String, Boolean) -> Unit,
    viewModel: PhotoViewModel,
    modifier: Modifier = Modifier
) {
    var expanded by remember { mutableStateOf(false) }
    val context = LocalContext.current
    var hasPermission by remember { mutableStateOf(hasPhotoReadPermission(context)) }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        hasPermission = hasPhotoReadPermission(context)
        if (hasPermission) {
            viewModel.refreshBackupBuckets()
            viewModel.refreshBackupStatus()
        }
    }

    LaunchedEffect(Unit) {
        hasPermission = hasPhotoReadPermission(context)
        if (hasPermission) {
            viewModel.refreshBackupBuckets()
        }
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                    Column {
                        Text(
                            text = "手机媒体备份",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = if (autoBackupEnabled) "自动备份已开启" else "自动备份已关闭",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (backupRunning) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                    }
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "收起" else "展开"
                    )
                }
            }

            AnimatedVisibility(
                visible = expanded,
                enter = expandVertically(),
                exit = shrinkVertically()
            ) {
                Column {
                    Divider()

                    if (!hasPermission) {
                        Text(
                            text = "需要读取媒体权限才能备份手机相册",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )
                        Button(
                            onClick = {
                                permissionLauncher.launch(photoPermissionArray())
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("授予媒体权限")
                        }
                    } else {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("启用自动备份")
                            Switch(
                                checked = autoBackupEnabled,
                                onCheckedChange = onToggleAutoBackup
                            )
                        }

                        Button(
                            onClick = {
                                if (backupRunning) onStopBackupNow() else onTriggerBackupNow()
                            },
                            enabled = if (backupRunning) true else selectedBucketIds.isNotEmpty(),
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text(if (backupRunning) "停止备份" else "立即备份")
                        }

                        val hasProgress = backupTotalCount > 0
                        if (hasProgress) {
                            val ratio = (backupUploadedCount.toFloat() / backupTotalCount.toFloat())
                                .coerceIn(0f, 1f)
                            LinearProgressIndicator(
                                progress = { ratio },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                            Text(
                                text = "上传进度：$backupUploadedCount / $backupTotalCount" +
                                    if (backupFailedCount > 0) "，失败 $backupFailedCount" else "",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                            Text(
                                text = "上传速度：${formatSpeed(backupSpeedBytesPerSec)}，已上传 ${formatFileSize(backupUploadedBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                            if (backupCurrentFile.isNotBlank()) {
                                Text(
                                    text = "当前文件：$backupCurrentFile",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.outline,
                                    maxLines = 1,
                                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                                )
                            }
                        }

                        if (backupStatus != null) {
                            Text(
                                text = "服务器已接收 ${backupStatus.totalUploads} 个文件，索引 ${backupStatus.indexedPhotos} 项",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        }

                        if (backupLastRunAt != null) {
                            Text(
                                text = "最近备份：${formatTimestamp(backupLastRunAt)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                        }
                        if (backupLastMessage.isNotBlank()) {
                            Text(
                                text = backupLastMessage,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                            )
                        }

                        Divider(modifier = Modifier.padding(top = 8.dp))
                        Text(
                            text = "选择备份目录（相册）",
                            style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                        )

                        if (buckets.isEmpty()) {
                            Text(
                                text = "未扫描到可备份相册",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.outline,
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                            )
                        } else {
                            buckets.forEach { bucket ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clickable {
                                            val checked = !selectedBucketIds.contains(bucket.bucketId)
                                            onToggleBucket(bucket.bucketId, checked)
                                        }
                                        .padding(horizontal = 16.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = bucket.bucketName,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1
                                        )
                                        Text(
                                            text = "${bucket.photoCount} 项，最近 ${formatTimestamp(bucket.latestModifiedTs)}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.outline
                                        )
                                    }
                                    Checkbox(
                                        checked = selectedBucketIds.contains(bucket.bucketId),
                                        onCheckedChange = { checked ->
                                            onToggleBucket(bucket.bucketId, checked)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * 退出登录按钮
 */
@Composable
private fun LogoutButton(
    onLogout: () -> Unit,
    modifier: Modifier = Modifier
) {
    Button(
        onClick = onLogout,
        modifier = modifier.fillMaxWidth(),
        colors = androidx.compose.material3.ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer
        )
    ) {
        Icon(Icons.Default.Logout, contentDescription = null)
        Spacer(modifier = Modifier.width(8.dp))
        Text("退出登录")
    }
}

private fun photoPermissionArray(): Array<String> {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        arrayOf(
            Manifest.permission.READ_MEDIA_IMAGES,
            Manifest.permission.READ_MEDIA_VIDEO
        )
    } else {
        arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE)
    }
}

private fun hasPhotoReadPermission(context: Context): Boolean {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_IMAGES) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED
    } else {
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
    }
}

/**
 * 格式化时间戳
 */
private fun formatTimestamp(timestamp: Long): String {
    return try {
        val sdf = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault())
        sdf.format(Date(timestamp * 1000))
    } catch (e: Exception) {
        "-"
    }
}

private fun formatSpeed(bytesPerSec: Long): String {
    if (bytesPerSec <= 0L) return "0 B/s"
    return when {
        bytesPerSec >= 1_073_741_824L -> String.format("%.2f GB/s", bytesPerSec / 1_073_741_824.0)
        bytesPerSec >= 1_048_576L -> String.format("%.2f MB/s", bytesPerSec / 1_048_576.0)
        bytesPerSec >= 1_024L -> String.format("%.2f KB/s", bytesPerSec / 1_024.0)
        else -> "$bytesPerSec B/s"
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    return when {
        bytes >= 1_073_741_824L -> String.format("%.2f GB", bytes / 1_073_741_824.0)
        bytes >= 1_048_576L -> String.format("%.2f MB", bytes / 1_048_576.0)
        bytes >= 1_024L -> String.format("%.2f KB", bytes / 1_024.0)
        else -> "$bytes B"
    }
}
