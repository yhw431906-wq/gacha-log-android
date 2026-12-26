package com.gachalog.app.ui.navigation

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ListAlt
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.BarChart
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.gachalog.app.core.io.ExportedPayload
import com.gachalog.app.ui.MainViewModel
import com.gachalog.app.ui.accounts.AccountsScreen
import com.gachalog.app.ui.components.AppUpdateDialog
import com.gachalog.app.ui.dashboard.DashboardScreen
import com.gachalog.app.ui.records.RecordsScreen
import com.gachalog.app.ui.settings.SettingsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class MainDestination(
    val route: String,
    val label: String,
    val icon: ImageVector
) {
    DASHBOARD("dashboard", "统计", Icons.Rounded.BarChart),
    RECORDS("records", "明细", Icons.AutoMirrored.Rounded.ListAlt),
    ACCOUNTS("accounts", "账号", Icons.Rounded.AccountCircle),
    SETTINGS("settings", "设置", Icons.Rounded.Settings)
}

@Composable
fun GachaLogRootApp(viewModel: MainViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val navController = rememberNavController()
    val backStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = backStackEntry?.destination

    val snackbarHostState = remember { SnackbarHostState() }
    val toastMessage by viewModel.toastMessage.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    var pendingExportPayload by remember { mutableStateOf<ExportedPayload?>(null) }

    // 启动时后台静默检查一次 GitHub Releases 更新（每 12 小时最多一次，无打扰）
    LaunchedEffect(Unit) {
        viewModel.checkAppUpdate(manual = false)
    }

    LaunchedEffect(toastMessage) {
        val msg = toastMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        viewModel.clearToast()
    }

    // SAF 文件导入选择器（无需任何敏感存储权限）
    val importFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        scope.launch {
            val content = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
                }.getOrNull()
            }
            if (content.isNullOrBlank()) {
                viewModel.showToast("读取所选文件失败或文件为空")
            } else {
                viewModel.importFromText(content)
            }
        }
    }

    // SAF 文件导出保存选择器
    val exportFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("*/*")
    ) { uri: Uri? ->
        val payload = pendingExportPayload
        pendingExportPayload = null
        if (uri == null || payload == null) return@rememberLauncherForActivityResult
        scope.launch {
            val saved = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(payload.content.toByteArray(Charsets.UTF_8))
                    }
                    true
                }.getOrDefault(false)
            }
            if (saved) {
                viewModel.showToast("已导出 ${payload.recordCount} 条记录至 ${payload.fileName}")
            } else {
                viewModel.showToast("导出文件写入失败")
            }
        }
    }

    val requestImport: () -> Unit = {
        importFileLauncher.launch(arrayOf("application/json", "text/csv", "text/comma-separated-values", "text/plain", "*/*"))
    }

    val navigateTo: (MainDestination) -> Unit = { destination ->
        navController.navigate(destination.route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        bottomBar = {
            NavigationBar {
                MainDestination.entries.forEach { destination ->
                    val selected = currentDestination?.hierarchy?.any { it.route == destination.route } == true
                    NavigationBarItem(
                        selected = selected,
                        onClick = { navigateTo(destination) },
                        icon = { Icon(destination.icon, contentDescription = destination.label) },
                        label = { Text(destination.label) }
                    )
                }
            }
        }
    ) { innerPadding ->
        NavHost(
            navController = navController,
            startDestination = MainDestination.DASHBOARD.route,
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            composable(MainDestination.DASHBOARD.route) {
                DashboardScreen(
                    viewModel = viewModel,
                    onRequestImportFile = requestImport,
                    onNavigateToAccounts = { navigateTo(MainDestination.ACCOUNTS) }
                )
            }
            composable(MainDestination.RECORDS.route) {
                RecordsScreen(viewModel = viewModel)
            }
            composable(MainDestination.ACCOUNTS.route) {
                AccountsScreen(
                    viewModel = viewModel,
                    onRequestImportFile = requestImport,
                    onNavigateToDashboard = { navigateTo(MainDestination.DASHBOARD) }
                )
            }
            composable(MainDestination.SETTINGS.route) {
                SettingsScreen(
                    viewModel = viewModel,
                    onRequestImportFile = requestImport,
                    onRequestExportAccount = { account, format ->
                        scope.launch {
                            runCatching {
                                viewModel.prepareExport(account, format)
                            }.onSuccess { payload ->
                                pendingExportPayload = payload
                                exportFileLauncher.launch(payload.fileName)
                            }.onFailure { err ->
                                viewModel.showToast("生成导出数据失败：${err.message}")
                            }
                        }
                    }
                )
            }
        }
    }

    AppUpdateDialog(
        state = updateState,
        updateManager = viewModel.updateManager,
        onStartDownload = viewModel::startApkDownload,
        onCancelDownload = viewModel::cancelApkDownload,
        onIgnoreVersion = viewModel::ignoreUpdateVersion,
        onDismiss = viewModel::dismissUpdateDialog,
        onMessage = viewModel::showToast
    )
}
