package com.gachalog.app.ui.accounts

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.FileUpload
import androidx.compose.material.icons.rounded.KeyOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.database.entity.VendorAccountEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.CredentialStatus
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.components.CompactTagBadge
import com.gachalog.app.ui.theme.GachaColors
import com.gachalog.app.ui.theme.LocalGachaColors
import com.gachalog.app.ui.vision.AiScreenshotImportDialog

@Composable
fun AccountsScreen(
    viewModel: MainViewModel,
    onRequestImportFile: () -> Unit,
    onNavigateToDashboard: () -> Unit
) {
    val vendorAccounts by viewModel.vendorAccounts.collectAsState()
    val gameAccounts by viewModel.allGameAccounts.collectAsState()
    val selectedGame by viewModel.selectedGame.collectAsState()
    val gachaColors = LocalGachaColors.current

    var pendingDeleteAccount by remember { mutableStateOf<GameAccountEntity?>(null) }
    var showHoyoLoginDialog by remember { mutableStateOf(false) }
    var showHypergryphLoginDialog by remember { mutableStateOf(false) }
    var showAiImportDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
    ) {
        Surface(color = gachaColors.cardBackground, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text(
                        text = "多账号与通行证管理",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "凭证仅通过 Android Keystore 加密存放在本机",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        HorizontalDivider(color = gachaColors.cardBorder, thickness = 0.8.dp)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // 1. 快速接入区（导入文件立即可用；直连登录将于 Phase 4~5 启用）
            item(key = "add_account_actions") {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = gachaColors.cardBackground,
                    border = BorderStroke(1.dp, gachaColors.cardBorder),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = "添加或同步抽卡数据",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Button(
                            onClick = onRequestImportFile,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.FileUpload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("导入 JSON / UIGF v4 / SRGF / CSV 文件")
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = { showHoyoLoginDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("星铁/米游社登录")
                            }
                            OutlinedButton(
                                onClick = { showHypergryphLoginDialog = true },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.Login, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("鹰角/B服登录")
                            }
                        }
                        OutlinedButton(
                            onClick = { showAiImportDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("AI 视觉截图识别导入（DeepSeek 等多模型）")
                        }
                    }
                }
            }

            // 2. 已绑定的厂商通行证列表
            if (vendorAccounts.isNotEmpty()) {
                item(key = "vendor_header") {
                    Text(
                        text = "厂商通行证（${vendorAccounts.size}）",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                    )
                }
                items(vendorAccounts, key = { "vendor_${it.id}" }) { vendor ->
                    VendorAccountCard(
                        vendor = vendor,
                        onClearToken = { viewModel.clearVendorToken(vendor.id) }
                    )
                }
            }

            // 3. 游戏角色 UID 列表
            item(key = "game_accounts_header") {
                Text(
                    text = "游戏角色 UID（${gameAccounts.size}）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                )
            }

            if (gameAccounts.isEmpty()) {
                item(key = "empty_accounts") {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = gachaColors.cardBackground,
                        border = BorderStroke(1.dp, gachaColors.cardBorder),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "尚未添加任何角色，导入历史文件或登录通行证后将自动展示在这里。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(16.dp)
                        )
                    }
                }
            } else {
                items(gameAccounts, key = { "acc_${it.id}" }) { account ->
                    GameAccountCard(
                        account = account,
                        onSelect = {
                            viewModel.switchAccount(account)
                            onNavigateToDashboard()
                        },
                        onDelete = { pendingDeleteAccount = account }
                    )
                }
            }
        }
    }

    pendingDeleteAccount?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteAccount = null },
            title = { Text("删除角色与抽卡记录？") },
            text = {
                Text("将永久删除 ${target.gameId.displayName}（${target.serverChannel.displayName} · UID ${target.uid}）在本机保存的所有抽卡记录，建议先在设置页导出备份。")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.deleteGameAccount(target)
                        pendingDeleteAccount = null
                    }
                ) {
                    Text("确认删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteAccount = null }) {
                    Text("取消")
                }
            }
        )
    }

    if (showHoyoLoginDialog) {
        HoyoLoginDialog(
            syncService = viewModel.hoyoSyncService,
            onDismiss = { showHoyoLoginDialog = false },
            onSyncSuccess = { msg, gameId ->
                showHoyoLoginDialog = false
                viewModel.selectGame(gameId)
                viewModel.showToast(msg)
                onNavigateToDashboard()
            },
            onShowMessage = viewModel::showToast
        )
    }

    if (showHypergryphLoginDialog) {
        HypergryphLoginDialog(
            syncService = viewModel.hypergryphSyncService,
            onDismiss = { showHypergryphLoginDialog = false },
            onSyncSuccess = { msg, gameId ->
                showHypergryphLoginDialog = false
                viewModel.selectGame(gameId)
                viewModel.showToast(msg)
                onNavigateToDashboard()
            },
            onShowMessage = viewModel::showToast
        )
    }

    if (showAiImportDialog) {
        AiScreenshotImportDialog(
            visionService = viewModel.visionImportService,
            existingAccounts = gameAccounts,
            initialGame = selectedGame,
            onDismiss = { showAiImportDialog = false },
            onImportSuccess = { msg, gameId ->
                showAiImportDialog = false
                viewModel.selectGame(gameId)
                viewModel.showToast(msg)
                onNavigateToDashboard()
            },
            onShowMessage = viewModel::showToast
        )
    }
}

@Composable
private fun VendorAccountCard(
    vendor: VendorAccountEntity,
    onClearToken: () -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(1.dp, gachaColors.cardBorder),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = vendor.vendorType.displayName,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    CompactTagBadge(
                        text = when (vendor.status) {
                            CredentialStatus.VALID -> "登录态有效"
                            CredentialStatus.EXPIRED -> "已过期"
                            CredentialStatus.REVOKED -> "已清除凭证"
                        },
                        backgroundColor = if (vendor.status == CredentialStatus.VALID) {
                            GachaColors.TagUp
                        } else {
                            MaterialTheme.colorScheme.surfaceVariant
                        },
                        contentColor = if (vendor.status == CredentialStatus.VALID) {
                            androidx.compose.ui.graphics.Color.White
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "${vendor.displayLabel} · ${vendor.authMethod.displayName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (vendor.status == CredentialStatus.VALID) {
                IconButton(onClick = onClearToken) {
                    Icon(
                        imageVector = Icons.Rounded.KeyOff,
                        contentDescription = "清除凭证（保留记录）"
                    )
                }
            }
        }
    }
}

@Composable
private fun GameAccountCard(
    account: GameAccountEntity,
    onSelect: () -> Unit,
    onDelete: () -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(
            width = if (account.isActive) 1.5.dp else 1.dp,
            color = if (account.isActive) MaterialTheme.colorScheme.primary else gachaColors.cardBorder
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Text(
                        text = account.nickname.ifBlank { "${account.gameId.shortName}账号" },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    CompactTagBadge(
                        text = account.gameId.shortName,
                        backgroundColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    CompactTagBadge(
                        text = account.serverChannel.displayName,
                        backgroundColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = "UID: ${account.uid} · ${account.authSource.displayName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                account.lastSyncAt?.let { ts ->
                    Text(
                        text = "最近同步：${TimeFormatters.formatEpochMillis(ts, 8)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (account.isActive) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "当前选中",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
            }
            IconButton(onClick = onDelete) {
                Icon(
                    imageVector = Icons.Rounded.DeleteOutline,
                    contentDescription = "删除账号",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
