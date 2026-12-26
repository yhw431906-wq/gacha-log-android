package com.gachalog.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.gachalog.app.AppContainer
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.database.entity.SyncLogEntity
import com.gachalog.app.core.database.entity.VendorAccountEntity
import com.gachalog.app.core.io.ExportFormat
import com.gachalog.app.core.io.ExportedPayload
import com.gachalog.app.core.io.ImportExecutionSummary
import com.gachalog.app.core.metadata.CachedAssetIndex
import com.gachalog.app.core.metadata.MetadataRefreshResult
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.stats.AccountGachaSummary
import com.gachalog.app.core.storage.AppThemeMode
import com.gachalog.app.core.update.AppUpdateUiState
import com.gachalog.app.core.update.ReleaseUpdateInfo
import com.gachalog.app.core.update.UpdateCheckResult
import com.gachalog.app.core.update.UpdateManager
import com.gachalog.app.core.vision.VisionImportService
import com.gachalog.app.game.hoyo.HoyoSyncProgress
import com.gachalog.app.game.hoyo.HoyoSyncService
import com.gachalog.app.game.hypergryph.HypergryphSyncProgress
import com.gachalog.app.game.hypergryph.HypergryphSyncService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DashboardUiState(
    val selectedGame: GameId = GameId.HSR,
    val gameAccounts: List<GameAccountEntity> = emptyList(),
    val activeAccount: GameAccountEntity? = null,
    val summary: AccountGachaSummary? = null,
    val selectedPoolCategory: String? = null,
    val isRefreshingMetadata: Boolean = false,
    val isSyncingAccount: Boolean = false,
    val syncProgressMessage: String? = null
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val repository = container.repository
    private val statEngine = container.statEngine
    private val importExportManager = container.importExportManager
    private val metadataSyncManager = container.metadataSyncManager

    val assetResolver = container.assetResolver
    val hoyoSyncService: HoyoSyncService = container.hoyoSyncService
    val hypergryphSyncService: HypergryphSyncService = container.hypergryphSyncService
    val updateManager: UpdateManager = container.updateManager
    val visionImportService: VisionImportService = container.visionImportService
    val themeMode: StateFlow<AppThemeMode> = container.themePreferenceStore.themeMode
    val assetIndex: StateFlow<CachedAssetIndex> = container.assetResolver.index

    private val _updateState = MutableStateFlow<AppUpdateUiState>(AppUpdateUiState.Idle)
    val updateState: StateFlow<AppUpdateUiState> = _updateState.asStateFlow()
    private var activeDownloadJob: Job? = null

    private val _selectedGame = MutableStateFlow(GameId.HSR)
    val selectedGame: StateFlow<GameId> = _selectedGame.asStateFlow()

    private val _selectedPoolCategoryByGame = MutableStateFlow<Map<GameId, String>>(emptyMap())

    private val _isRefreshingMetadata = MutableStateFlow(false)
    val isRefreshingMetadata: StateFlow<Boolean> = _isRefreshingMetadata.asStateFlow()

    private val _syncProgressMessage = MutableStateFlow<String?>(null)
    val syncProgressMessage: StateFlow<String?> = _syncProgressMessage.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    val vendorAccounts: StateFlow<List<VendorAccountEntity>> =
        repository.observeVendorAccounts()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val allGameAccounts: StateFlow<List<GameAccountEntity>> =
        repository.observeAllGameAccounts()
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val recentSyncLogs: StateFlow<List<SyncLogEntity>> =
        repository.observeRecentSyncLogs(30)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val accountsForSelectedGame: StateFlow<List<GameAccountEntity>> =
        _selectedGame.flatMapLatest { game ->
            repository.observeGameAccounts(game)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeAccount: StateFlow<GameAccountEntity?> =
        accountsForSelectedGame.combine(_selectedGame) { accounts, _ ->
            accounts.firstOrNull { it.isActive } ?: accounts.firstOrNull()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val activeRecordsAscending: StateFlow<List<GachaRecordEntity>> =
        activeAccount.flatMapLatest { acc ->
            if (acc == null) {
                flowOf(emptyList())
            } else {
                repository.observeRecordsAscending(acc.gameId, acc.serverChannel, acc.uid)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val activeRecordsDescending: StateFlow<List<GachaRecordEntity>> =
        activeAccount.flatMapLatest { acc ->
            if (acc == null) {
                flowOf(emptyList())
            } else {
                repository.observeRecordsDescending(acc.gameId, acc.serverChannel, acc.uid)
            }
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val activePoolMetadata: StateFlow<List<PoolMetadataEntity>> =
        _selectedGame.flatMapLatest { game ->
            repository.observePoolMetadata(game)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val dashboardState: StateFlow<DashboardUiState> = combine(
        _selectedGame,
        accountsForSelectedGame,
        activeAccount,
        activeRecordsAscending,
        activePoolMetadata,
        _selectedPoolCategoryByGame,
        _isRefreshingMetadata,
        _syncProgressMessage
    ) { values ->
        val game = values[0] as GameId
        @Suppress("UNCHECKED_CAST")
        val accounts = values[1] as List<GameAccountEntity>
        val active = values[2] as GameAccountEntity?
        @Suppress("UNCHECKED_CAST")
        val records = values[3] as List<GachaRecordEntity>
        @Suppress("UNCHECKED_CAST")
        val metadata = values[4] as List<PoolMetadataEntity>
        @Suppress("UNCHECKED_CAST")
        val selectedPoolMap = values[5] as Map<GameId, String>
        val refreshing = values[6] as Boolean
        val syncMsg = values[7] as String?

        val summary = if (active != null && records.isNotEmpty()) {
            statEngine.computeAccountSummary(game, records, metadata)
        } else {
            null
        }
        val availableCategories = summary?.poolStats?.map { it.rule.category }.orEmpty()
        val chosenPool = selectedPoolMap[game]?.takeIf { it in availableCategories }
            ?: availableCategories.firstOrNull()

        DashboardUiState(
            selectedGame = game,
            gameAccounts = accounts,
            activeAccount = active,
            summary = summary,
            selectedPoolCategory = chosenPool,
            isRefreshingMetadata = refreshing,
            isSyncingAccount = syncMsg != null,
            syncProgressMessage = syncMsg
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), DashboardUiState())

    fun selectGame(gameId: GameId) {
        _selectedGame.value = gameId
    }

    fun selectPoolCategory(gameId: GameId, poolCategory: String) {
        _selectedPoolCategoryByGame.value = _selectedPoolCategoryByGame.value + (gameId to poolCategory)
    }

    fun switchAccount(account: GameAccountEntity) {
        viewModelScope.launch {
            repository.switchActiveAccount(account.gameId, account.id)
            _selectedGame.value = account.gameId
        }
    }

    fun setThemeMode(mode: AppThemeMode) {
        container.themePreferenceStore.setThemeMode(mode)
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    fun showToast(message: String) {
        _toastMessage.value = message
    }

    fun refreshMetadataAndAvatars() {
        if (_isRefreshingMetadata.value) return
        viewModelScope.launch {
            _isRefreshingMetadata.value = true
            try {
                val res: MetadataRefreshResult = metadataSyncManager.refreshAllFromRemote()
                val msg = buildString {
                    append("资源刷新完成：卡池 ${res.poolsUpdated} 个，头像索引 ${res.avatarsIndexed} 条")
                    if (res.errors.isNotEmpty()) {
                        append("（部分源暂不可达）")
                    }
                }
                _toastMessage.value = msg
            } catch (e: Exception) {
                _toastMessage.value = "资源刷新失败：${e.message}"
            } finally {
                _isRefreshingMetadata.value = false
            }
        }
    }

    fun importFromText(
        rawText: String,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null,
        hintUid: String? = null,
        onComplete: (Result<ImportExecutionSummary>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = runCatching {
                importExportManager.importFromText(
                    rawText = rawText,
                    hintGameId = hintGameId,
                    hintChannel = hintChannel,
                    hintUid = hintUid
                )
            }
            result.onSuccess { summary ->
                _toastMessage.value =
                    "导入成功（${summary.detectedFormat}）：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条"
                // 自动切换到刚导入的游戏（如果当前游戏还没有数据）
                val parsedGame = runCatching {
                    importExportManager.parseText(rawText, hintGameId, hintChannel, hintUid).batches.firstOrNull()?.gameId
                }.getOrNull()
                if (parsedGame != null && parsedGame.isEnabledInV1) {
                    _selectedGame.value = parsedGame
                }
            }.onFailure { err ->
                _toastMessage.value = "导入失败：${err.message ?: "格式无法识别"}"
            }
            onComplete(result)
        }
    }

    suspend fun prepareExport(
        account: GameAccountEntity,
        format: ExportFormat
    ): ExportedPayload {
        return importExportManager.exportAccount(
            gameId = account.gameId,
            channel = account.serverChannel,
            uid = account.uid,
            nickname = account.nickname,
            timezoneOffset = account.timezoneOffset,
            format = format
        )
    }

    fun clearVendorToken(vendorAccountId: Long) {
        viewModelScope.launch {
            repository.clearVendorCredential(vendorAccountId)
            _toastMessage.value = "已清除该通行证登录凭证，历史抽卡记录已保留"
        }
    }

    fun deleteGameAccount(account: GameAccountEntity) {
        viewModelScope.launch {
            repository.deleteGameAccountAndRecords(account.id)
            _toastMessage.value = "已删除账号 ${account.nickname.ifBlank { account.uid }} 及其本地记录"
        }
    }

    /**
     * 检查 GitHub Releases 更新（manual=true 为设置页主动触发，manual=false 为启动静默检查）
     */
    fun checkAppUpdate(manual: Boolean) {
        if (_updateState.value is AppUpdateUiState.Checking || _updateState.value is AppUpdateUiState.Downloading) {
            return
        }
        if (!manual && !updateManager.shouldAutoCheckNow()) return

        viewModelScope.launch {
            if (manual) {
                _updateState.value = AppUpdateUiState.Checking
            } else {
                updateManager.markAutoChecked()
            }
            when (val res = updateManager.checkForUpdate(respectIgnoredVersion = !manual)) {
                is UpdateCheckResult.Available -> {
                    _updateState.value = AppUpdateUiState.UpdateAvailable(res.info)
                }
                is UpdateCheckResult.UpToDate -> {
                    _updateState.value = AppUpdateUiState.Idle
                    if (manual) {
                        val hint = if (res.latestVersion == null) {
                            "当前已是最新版本（v${res.currentVersion}，仓库尚未发布新版本）"
                        } else {
                            "当前已是最新版本（v${res.currentVersion}）"
                        }
                        _toastMessage.value = hint
                    }
                }
                is UpdateCheckResult.Failed -> {
                    _updateState.value = AppUpdateUiState.Idle
                    if (manual) {
                        _toastMessage.value = res.message
                    }
                }
            }
        }
    }

    fun startApkDownload(info: ReleaseUpdateInfo) {
        activeDownloadJob?.cancel()
        activeDownloadJob = viewModelScope.launch {
            _updateState.value = AppUpdateUiState.Downloading(info, 0L, info.apkSizeBytes)
            try {
                val res = updateManager.downloadApk(info) { downloaded, total ->
                    _updateState.value = AppUpdateUiState.Downloading(info, downloaded, total)
                }
                res.onSuccess { apkFile ->
                    _updateState.value = AppUpdateUiState.ReadyToInstall(info, apkFile)
                }.onFailure { err ->
                    _updateState.value = AppUpdateUiState.Error(
                        message = err.message ?: "安装包下载失败，请检查网络后重试",
                        retryInfo = info
                    )
                }
            } catch (_: CancellationException) {
                _updateState.value = AppUpdateUiState.Idle
                _toastMessage.value = "已取消下载并清理临时文件"
            }
        }
    }

    fun cancelApkDownload() {
        activeDownloadJob?.cancel()
        activeDownloadJob = null
        _updateState.value = AppUpdateUiState.Idle
    }

    fun ignoreUpdateVersion(versionName: String) {
        updateManager.ignoreVersion(versionName)
        _updateState.value = AppUpdateUiState.Idle
        _toastMessage.value = "已忽略 v$versionName，仍可在设置页随时手动检查更新"
    }

    fun dismissUpdateDialog() {
        if (_updateState.value !is AppUpdateUiState.Downloading) {
            _updateState.value = AppUpdateUiState.Idle
        }
    }

    /**
     * 对当前选中的已绑定账号执行一键增量同步（当前已接通星铁/米家，Phase 5 接通鹰角/终末地）
     */
    fun syncActiveAccountIncremental() {
        val target = activeAccount.value ?: run {
            _toastMessage.value = "请先在账号页添加或登录角色"
            return
        }
        if (_syncProgressMessage.value != null) return

        when (target.gameId) {
            GameId.HSR, GameId.GENSHIN, GameId.ZZZ -> {
                viewModelScope.launch {
                    _syncProgressMessage.value = "正在换取 authkey 并同步 ${target.gameId.shortName}…"
                    val res = hoyoSyncService.syncLinkedAccount(
                        account = target,
                        incremental = true,
                        onProgress = { p: HoyoSyncProgress ->
                            _syncProgressMessage.value = "正在同步 ${p.poolName} 第 ${p.page} 页（已读 ${p.totalFetched} 条）"
                        }
                    )
                    _syncProgressMessage.value = null
                    res.onSuccess { summary ->
                        _toastMessage.value = "同步完成：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条"
                    }.onFailure { err ->
                        _toastMessage.value = err.message ?: "同步失败"
                    }
                }
            }
            GameId.ARKNIGHTS, GameId.ENDFIELD -> {
                viewModelScope.launch {
                    _syncProgressMessage.value = "正在刷新凭证并同步 ${target.gameId.shortName}（${target.serverChannel.displayName}）…"
                    val res = hypergryphSyncService.syncLinkedAccount(
                        account = target,
                        incremental = true,
                        onProgress = { p: HypergryphSyncProgress ->
                            _syncProgressMessage.value = "正在同步 ${p.gameId.shortName} · ${p.poolName} 第 ${p.page} 页（已读 ${p.totalFetched} 条）"
                        }
                    )
                    _syncProgressMessage.value = null
                    res.onSuccess { summary ->
                        _toastMessage.value = "同步完成：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条"
                    }.onFailure { err ->
                        _toastMessage.value = err.message ?: "同步失败"
                    }
                }
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return MainViewModel(container) as T
        }
    }
}
