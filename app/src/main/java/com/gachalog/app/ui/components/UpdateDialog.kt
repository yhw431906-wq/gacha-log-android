package com.gachalog.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gachalog.app.BuildConfig
import com.gachalog.app.core.update.AppUpdateUiState
import com.gachalog.app.core.update.ReleaseUpdateInfo
import com.gachalog.app.core.update.UpdateManager
import java.io.File
import java.util.Locale

/**
 * 应用内一键更新弹窗：
 * - 展示新版本号、体积与更新日志；
 * - 下载时实时展示进度条与已下载字节，支持随时取消；
 * - 下载完成后自动校验未知来源安装权限并拉起系统安装器覆盖升级，保留全部抽卡数据。
 */
@Composable
fun AppUpdateDialog(
    state: AppUpdateUiState,
    updateManager: UpdateManager,
    onStartDownload: (ReleaseUpdateInfo) -> Unit,
    onCancelDownload: () -> Unit,
    onIgnoreVersion: (String) -> Unit,
    onDismiss: () -> Unit,
    onMessage: (String) -> Unit
) {
    val context = LocalContext.current

    fun launchInstall(apkFile: File) {
        if (!updateManager.canRequestPackageInstalls()) {
            onMessage("请先在系统设置中允许本应用「安装未知应用」，返回后再点「立即安装」")
            runCatching {
                context.startActivity(updateManager.createInstallPermissionSettingsIntent())
            }.onFailure {
                onMessage("无法打开安装权限设置：${it.message}")
            }
            return
        }
        runCatching {
            context.startActivity(updateManager.createInstallApkIntent(apkFile))
        }.onFailure {
            onMessage("无法拉起系统安装器：${it.message}")
        }
    }

    when (state) {
        AppUpdateUiState.Idle, AppUpdateUiState.Checking -> Unit

        is AppUpdateUiState.UpdateAvailable -> {
            val info = state.info
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.SystemUpdate,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = {
                    Column {
                        Text(
                            text = "发现新版本 v${info.versionName}",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "当前 v${BuildConfig.VERSION_NAME}" +
                                if (info.apkSizeBytes > 0L) " · 约 ${formatFileSize(info.apkSizeBytes)}" else "",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 220.dp)
                        ) {
                            Text(
                                text = info.changelog,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier
                                    .padding(10.dp)
                                    .verticalScroll(rememberScrollState())
                            )
                        }
                        Text(
                            text = "覆盖更新将完整保留全部抽卡记录与登录凭证，并在升级后自动清理旧安装包。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (info.htmlUrl.isNotBlank()) {
                            OutlinedButton(
                                onClick = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(info.htmlUrl)))
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("在浏览器查看 GitHub Release")
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { onStartDownload(info) },
                        enabled = info.apkDownloadUrl.isNotBlank()
                    ) {
                        Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("立即更新")
                    }
                },
                dismissButton = {
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        TextButton(onClick = { onIgnoreVersion(info.versionName) }) {
                            Text("忽略此版")
                        }
                        TextButton(onClick = onDismiss) {
                            Text("稍后")
                        }
                    }
                }
            )
        }

        is AppUpdateUiState.Downloading -> {
            val pct = (state.progress * 100f).toInt()
            AlertDialog(
                onDismissRequest = { /* 下载中防止误触关闭，需点击取消下载 */ },
                title = { Text("正在下载 v${state.info.versionName}") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        if (state.totalBytes > 0L) {
                            LinearProgressIndicator(
                                progress = { state.progress },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${formatFileSize(state.downloadedBytes)} / ${formatFileSize(state.totalBytes)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                Text(
                                    text = "$pct%",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Bold,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                            Text(
                                text = "已下载 ${formatFileSize(state.downloadedBytes)}",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Text(
                            text = "下载前已自动清理旧安装包并备份数据库，请稍候…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {},
                dismissButton = {
                    TextButton(onClick = onCancelDownload) {
                        Text("取消下载")
                    }
                }
            )
        }

        is AppUpdateUiState.ReadyToInstall -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                icon = {
                    Icon(
                        imageVector = Icons.Rounded.InstallMobile,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                title = { Text("v${state.info.versionName} 下载完成") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "安装包已就绪（${formatFileSize(state.apkFile.length())}）。点击下方「立即安装」拉起系统安装器覆盖升级，原有数据不会丢失。",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "升级完成后下次打开 App 时将自动删除该安装包，不占手机空间。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                confirmButton = {
                    Button(onClick = { launchInstall(state.apkFile) }) {
                        Text("立即安装")
                    }
                },
                dismissButton = {
                    TextButton(onClick = onDismiss) {
                        Text("稍后安装")
                    }
                }
            )
        }

        is AppUpdateUiState.Error -> {
            AlertDialog(
                onDismissRequest = onDismiss,
                title = { Text("更新失败") },
                text = { Text(state.message) },
                confirmButton = {
                    val retry = state.retryInfo
                    if (retry != null) {
                        Button(onClick = { onStartDownload(retry) }) {
                            Text("重试下载")
                        }
                    } else {
                        TextButton(onClick = onDismiss) {
                            Text("知道了")
                        }
                    }
                },
                dismissButton = {
                    if (state.retryInfo != null) {
                        TextButton(onClick = onDismiss) {
                            Text("取消")
                        }
                    }
                }
            )
        }
    }
}

private fun formatFileSize(bytes: Long): String {
    if (bytes <= 0L) return "0 KB"
    val mb = bytes / (1024.0 * 1024.0)
    return if (mb >= 1.0) {
        String.format(Locale.US, "%.2f MB", mb)
    } else {
        String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    }
}
