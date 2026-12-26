package com.gachalog.app.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.FileDownload
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.Palette
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gachalog.app.BuildConfig
import com.gachalog.app.core.database.DatabaseBackupManager
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.io.ExportFormat
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.storage.AppThemeMode
import com.gachalog.app.core.storage.CacheCleanupManager
import com.gachalog.app.core.update.AppUpdateUiState
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.theme.LocalGachaColors
import com.gachalog.app.ui.vision.AiScreenshotImportDialog

@Composable
fun SettingsScreen(
    viewModel: MainViewModel,
    onRequestImportFile: () -> Unit,
    onRequestExportAccount: (GameAccountEntity, ExportFormat) -> Unit
) {
    val context = LocalContext.current
    val themeMode by viewModel.themeMode.collectAsState()
    val allAccounts by viewModel.allGameAccounts.collectAsState()
    val syncLogs by viewModel.recentSyncLogs.collectAsState()
    val isRefreshingMetadata by viewModel.isRefreshingMetadata.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val selectedGame by viewModel.selectedGame.collectAsState()
    val gachaColors = LocalGachaColors.current

    var showExportDialog by remember { mutableStateOf(false) }
    var showAiImportDialog by remember { mutableStateOf(false) }
    var backupCount by remember { mutableStateOf(DatabaseBackupManager.listBackups(context).size) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = gachaColors.cardBackground, modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)) {
                Text(
                    text = "设置与数据管理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "纯本地离线优先 · v${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.8.dp)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. 外观主题切换（浅色图1 / 深色图2 / 跟随系统）
            item(key = "theme_section") {
                SettingsCard(title = "外观主题", icon = Icons.Rounded.Palette) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        AppThemeMode.entries.forEach { mode ->
                            FilterChip(
                                selected = themeMode == mode,
                                onClick = { viewModel.setThemeMode(mode) },
                                label = {
                                    Text(
                                        when (mode) {
                                            AppThemeMode.SYSTEM -> "跟随系统"
                                            AppThemeMode.LIGHT -> "浅色纸感"
                                            AppThemeMode.DARK -> "暗黑高对比"
                                        }
                                    )
                                }
                            )
                        }
                    }
                }
            }

            // 2. 数据导入与导出（SAF 系统文件选择器，零敏感存储权限）
            item(key = "io_section") {
                SettingsCard(title = "导入与导出（换机备份）", icon = Icons.Rounded.FileUpload) {
                    SettingsActionRow(
                        icon = Icons.Rounded.FileUpload,
                        title = "从文件导入抽卡记录",
                        subtitle = "自动识别 UIGF v4 / SRGF / 方舟与终末地社区 JSON / CSV",
                        onClick = onRequestImportFile
                    )
                    HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.6.dp)
                    SettingsActionRow(
                        icon = Icons.Rounded.FileDownload,
                        title = "导出抽卡记录",
                        subtitle = "支持 UIGF v4.0 JSON、鹰角备份 JSON 与 Excel CSV",
                        onClick = {
                            if (allAccounts.isEmpty()) {
                                viewModel.showToast("暂无可导出的账号数据")
                            } else {
                                showExportDialog = true
                            }
                        }
                    )
                    HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.6.dp)
                    SettingsActionRow(
                        icon = Icons.Rounded.AutoAwesome,
                        title = "AI 视觉截图识别导入（BYOK）",
                        subtitle = "支持 DeepSeek (deepseek-flash) / 通义千问 / 智谱 / OpenAI 自定义接口，含人工校对与防重预警",
                        onClick = { showAiImportDialog = true }
                    )
                }
            }

            // 3. 卡池与头像元数据热更新 + 维护清理
            item(key = "metadata_maintenance") {
                SettingsCard(title = "卡池资源与本地维护", icon = Icons.Rounded.Refresh) {
                    SettingsActionRow(
                        icon = Icons.Rounded.Refresh,
                        title = if (isRefreshingMetadata) "正在刷新卡池与头像索引…" else "刷新卡池元数据与角色头像",
                        subtitle = "从开源社区 CDN 与仓库 metadata 热更新，无需升级 APK",
                        onClick = { viewModel.refreshMetadataAndAvatars() }
                    )
                    HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.6.dp)
                    SettingsActionRow(
                        icon = Icons.Rounded.CleaningServices,
                        title = "清理更新安装包与临时缓存",
                        subtitle = "删除无用 APK 与临时文件，严格保留数据库与加密凭证（自动备份数：$backupCount）",
                        onClick = {
                            val freed = CacheCleanupManager.clearUpdateInstallers(context) +
                                CacheCleanupManager.clearStaleTempFiles(
                                    CacheCleanupManager.getExportsCacheDir(context),
                                    maxAgeMillis = 0L
                                )
                            backupCount = DatabaseBackupManager.listBackups(context).size
                            val kb = freed / 1024
                            viewModel.showToast("清理完成，已释放 ${kb} KB 缓存（抽卡数据与凭证完好保留）")
                        }
                    )
                    HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.6.dp)
                    SettingsActionRow(
                        icon = Icons.Rounded.SystemUpdate,
                        title = if (updateState is AppUpdateUiState.Checking) {
                            "正在检查 GitHub Releases 更新…"
                        } else {
                            "检查应用更新（GitHub Releases）"
                        },
                        subtitle = "当前版本 v${BuildConfig.VERSION_NAME} · 覆盖升级保留全部数据并自动清理旧安装包",
                        onClick = { viewModel.checkAppUpdate(manual = true) }
                    )
                }
            }

            // 4. 最近同步/导入日志
            if (syncLogs.isNotEmpty()) {
                item(key = "sync_logs") {
                    SettingsCard(title = "最近同步与导入记录", icon = Icons.Rounded.Shield) {
                        syncLogs.take(6).forEachIndexed { idx, log ->
                            Column(modifier = Modifier.padding(vertical = 6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(
                                        text = "${log.gameId.shortName} · ${log.source.displayName}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                    Text(
                                        text = "+${log.insertedCount} / 共${log.fetchedCount}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                                Text(
                                    text = "${TimeFormatters.formatEpochMillis(log.createdAt, 8)} · ${log.message.ifBlank { log.status.name }}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (idx < minOf(syncLogs.size, 6) - 1) {
                                HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.5.dp)
                            }
                        }
                    }
                }
            }

            // 5. 隐私与安全声明
            item(key = "privacy_card") {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = gachaColors.cardBackground,
                    border = BorderStroke(1.dp, gachaColors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.Top
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Shield,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Text(
                            text = "本应用无任何自建后端服务器，不收集也不上传您的账号凭证与抽卡记录。所有记录存于本机私有 SQLite 数据库，登录 Token 经由 Android Keystore 加密存储。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }

    if (showExportDialog) {
        ExportSelectionDialog(
            accounts = allAccounts,
            onDismiss = { showExportDialog = false },
            onConfirm = { acc, fmt ->
                showExportDialog = false
                onRequestExportAccount(acc, fmt)
            }
        )
    }

    if (showAiImportDialog) {
        AiScreenshotImportDialog(
            visionService = viewModel.visionImportService,
            existingAccounts = allAccounts,
            initialGame = selectedGame,
            onDismiss = { showAiImportDialog = false },
            onImportSuccess = { msg, gameId ->
                showAiImportDialog = false
                viewModel.selectGame(gameId)
                viewModel.showToast(msg)
            },
            onShowMessage = viewModel::showToast
        )
    }
}

@Composable
private fun SettingsCard(
    title: String,
    icon: ImageVector,
    content: @Composable () -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Surface(
        shape = RoundedCornerShape(14.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(1.dp, gachaColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            }
            Spacer(modifier = Modifier.height(10.dp))
            content()
        }
    }
}

@Composable
private fun SettingsActionRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ExportSelectionDialog(
    accounts: List<GameAccountEntity>,
    onDismiss: () -> Unit,
    onConfirm: (GameAccountEntity, ExportFormat) -> Unit
) {
    var selectedAccount by remember { mutableStateOf(accounts.first()) }
    val supportedFormats = remember(selectedAccount.gameId) {
        when (selectedAccount.gameId) {
            GameId.HSR, GameId.GENSHIN, GameId.ZZZ -> listOf(ExportFormat.UIGF_V4, ExportFormat.CSV)
            GameId.ARKNIGHTS, GameId.ENDFIELD -> listOf(ExportFormat.HYPERGRYPH_JSON, ExportFormat.CSV)
        }
    }
    var selectedFormat by remember(selectedAccount.gameId) { mutableStateOf(supportedFormats.first()) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("选择导出账号与格式") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("选择账号：", style = MaterialTheme.typography.labelMedium)
                accounts.forEach { acc ->
                    FilterChip(
                        selected = acc.id == selectedAccount.id,
                        onClick = { selectedAccount = acc },
                        label = {
                            Text("${acc.gameId.shortName} · ${acc.nickname.ifBlank { acc.uid }} (${acc.serverChannel.displayName})")
                        }
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text("导出格式：", style = MaterialTheme.typography.labelMedium)
                supportedFormats.forEach { fmt ->
                    FilterChip(
                        selected = fmt == selectedFormat,
                        onClick = { selectedFormat = fmt },
                        label = { Text(fmt.displayName) }
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onConfirm(selectedAccount, selectedFormat) }) {
                Text("选择保存位置")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        }
    )
}
