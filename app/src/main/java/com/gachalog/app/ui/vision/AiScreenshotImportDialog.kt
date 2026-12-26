package com.gachalog.app.ui.vision

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.stats.PoolRulesRegistry
import com.gachalog.app.core.vision.OpenAiVisionClient
import com.gachalog.app.core.vision.VisionApiConfig
import com.gachalog.app.core.vision.VisionImportService
import com.gachalog.app.core.vision.VisionProviderPresets
import com.gachalog.app.core.vision.VisionRecognitionReport
import com.gachalog.app.core.vision.VisionRecognizedRow
import com.gachalog.app.ui.theme.GachaColors
import com.gachalog.app.ui.theme.LocalGachaColors
import kotlinx.coroutines.launch

/**
 * AI 视觉截图识别导入弹窗（BYOK 纯本地直连）：
 * 阶段 1：选择模型厂商预设（内置 DeepSeek deepseek-flash / Qwen-VL / GLM-4V / OpenAI / 自定义）、加密保存 API Key、选定目标游戏账号并多选截图；
 * 阶段 2：强制人工校对预览页（支持修改名称/星级/卡池/时间、删除错行、防重预警与一键排除疑似重复项），用户确认后才入库。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiScreenshotImportDialog(
    visionService: VisionImportService,
    existingAccounts: List<GameAccountEntity>,
    initialGame: GameId = GameId.HSR,
    onDismiss: () -> Unit,
    onImportSuccess: (message: String, gameId: GameId) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val savedConfig by visionService.configStore.config.collectAsState()

    // 配置表单状态
    var presetId by remember(savedConfig) { mutableStateOf(savedConfig.presetId) }
    var baseUrl by remember(savedConfig) { mutableStateOf(savedConfig.baseUrl) }
    var modelName by remember(savedConfig) { mutableStateOf(savedConfig.modelName) }
    var apiKey by remember(savedConfig) { mutableStateOf(savedConfig.apiKey) }
    var apiKeyVisible by remember { mutableStateOf(false) }

    // 目标账号状态
    var targetGame by remember { mutableStateOf(initialGame) }
    var targetChannel by remember { mutableStateOf(ServerChannel.CN_OFFICIAL) }
    val defaultAccountForGame = remember(existingAccounts, targetGame) {
        existingAccounts.firstOrNull { it.gameId == targetGame && it.isActive }
            ?: existingAccounts.firstOrNull { it.gameId == targetGame }
    }
    var targetUid by remember(defaultAccountForGame?.uid, targetGame) {
        mutableStateOf(defaultAccountForGame?.uid.orEmpty())
    }
    var targetNickname by remember(defaultAccountForGame?.nickname, targetGame) {
        mutableStateOf(defaultAccountForGame?.nickname.orEmpty())
    }

    // 运行与校对状态
    var isWorking by remember { mutableStateOf(false) }
    var progressText by remember { mutableStateOf<String?>(null) }
    var statusError by remember { mutableStateOf<String?>(null) }
    var statusSuccess by remember { mutableStateOf<String?>(null) }
    var report by remember { mutableStateOf<VisionRecognitionReport?>(null) }
    var editableRows by remember { mutableStateOf<List<VisionRecognizedRow>>(emptyList()) }

    fun currentFormConfig(): VisionApiConfig = VisionApiConfig(
        presetId = presetId,
        baseUrl = baseUrl.trim(),
        modelName = modelName.trim(),
        apiKey = apiKey.trim()
    )

    // Android 系统 Photo Picker（最多一次选 10 张图，零敏感存储权限）
    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 10)
    ) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        val cfg = currentFormConfig()
        if (!cfg.isReady) {
            statusError = "请先填写完整的 Base URL、模型名与 API Key"
            return@rememberLauncherForActivityResult
        }
        visionService.configStore.saveConfig(cfg)
        scope.launch {
            isWorking = true
            statusError = null
            statusSuccess = null
            progressText = "正在读取并压缩 ${uris.size} 张截图…"
            val res = visionService.recognizeScreenshotsFromUris(
                context = context,
                uris = uris,
                gameId = targetGame,
                serverChannel = targetChannel,
                uid = targetUid,
                configOverride = cfg,
                onProgress = { p -> progressText = p.message }
            )
            isWorking = false
            progressText = null
            res.onSuccess { recReport ->
                report = recReport
                editableRows = recReport.rows
                if (recReport.rows.isEmpty()) {
                    statusError = "模型未从所选截图中识别出抽卡记录，请换更清晰的截图或手动新增行"
                }
            }.onFailure { err ->
                statusError = err.message ?: "截图识别失败"
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isWorking) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 16.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                // 顶部标题栏
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                        Icon(
                            imageVector = Icons.Rounded.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Column {
                            Text(
                                text = if (report == null) "AI 视觉截图识别导入" else "人工校对与防重预览",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (report == null) {
                                    "纯本地直连您的模型 API，API Key 加密存放在 Keystore"
                                } else {
                                    "共识别 ${editableRows.size} 条，已勾选 ${editableRows.count { it.selected }} 条"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    TextButton(onClick = onDismiss, enabled = !isWorking) {
                        Text("关闭")
                    }
                }
                HorizontalDivider()

                if (isWorking) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = progressText ?: "正在处理中…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (!statusError.isNullOrBlank()) {
                    Text(
                        text = statusError!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }
                if (!statusSuccess.isNullOrBlank()) {
                    Text(
                        text = statusSuccess!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = GachaColors.TagUp,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                    )
                }

                val currentReport = report
                if (currentReport == null) {
                    // ==================== 阶段 1：模型配置 + 目标账号 + 选图 ====================
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("1. 选择视觉模型服务商（OpenAI 兼容）", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            VisionProviderPresets.all.forEach { preset ->
                                FilterChip(
                                    selected = presetId == preset.id,
                                    onClick = {
                                        presetId = preset.id
                                        if (preset.baseUrl.isNotBlank()) baseUrl = preset.baseUrl
                                        if (preset.defaultModel.isNotBlank()) modelName = preset.defaultModel
                                        statusError = null
                                        statusSuccess = null
                                    },
                                    label = { Text(preset.displayName, fontSize = 12.sp) }
                                )
                            }
                        }

                        val activePreset = VisionProviderPresets.byId(presetId)
                        Text(
                            text = activePreset.note,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        OutlinedTextField(
                            value = baseUrl,
                            onValueChange = { baseUrl = it },
                            label = { Text("API Base URL") },
                            placeholder = { Text("https://api.deepseek.com/v1") },
                            singleLine = true,
                            enabled = !isWorking,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = modelName,
                            onValueChange = { modelName = it },
                            label = { Text("视觉模型名称") },
                            placeholder = { Text("deepseek-flash") },
                            singleLine = true,
                            enabled = !isWorking,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (activePreset.suggestedModels.size > 1) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                activePreset.suggestedModels.forEach { suggested ->
                                    FilterChip(
                                        selected = modelName == suggested,
                                        onClick = { modelName = suggested },
                                        label = { Text(suggested, fontSize = 11.sp) }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("您的 API Key（仅加密保存于本机 Keystore）") },
                            singleLine = true,
                            enabled = !isWorking,
                            visualTransformation = if (apiKeyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { apiKeyVisible = !apiKeyVisible }) {
                                    Icon(
                                        imageVector = if (apiKeyVisible) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility,
                                        contentDescription = "切换 API Key 可见性"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            OutlinedButton(
                                onClick = {
                                    visionService.configStore.saveConfig(currentFormConfig())
                                    statusError = null
                                    statusSuccess = "接口配置已加密保存到本机"
                                },
                                enabled = !isWorking,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("保存配置")
                            }
                            OutlinedButton(
                                onClick = {
                                    val cfg = currentFormConfig()
                                    visionService.configStore.saveConfig(cfg)
                                    scope.launch {
                                        isWorking = true
                                        statusError = null
                                        statusSuccess = null
                                        progressText = "正在测试 ${cfg.modelName} 连通性…"
                                        val res = visionService.visionClient.testConnection(cfg)
                                        isWorking = false
                                        progressText = null
                                        res.onSuccess { statusSuccess = it }
                                            .onFailure { statusError = it.message ?: "测试连接失败" }
                                    }
                                },
                                enabled = !isWorking,
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("测试连接")
                            }
                        }

                        HorizontalDivider()
                        Text("2. 指定导入的目标游戏与账号", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)

                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            GameId.activeGames.forEach { game ->
                                FilterChip(
                                    selected = targetGame == game,
                                    onClick = { targetGame = game },
                                    label = { Text(game.shortName, fontSize = 12.sp) }
                                )
                            }
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(ServerChannel.CN_OFFICIAL, ServerChannel.CN_BILIBILI).forEach { ch ->
                                FilterChip(
                                    selected = targetChannel == ch,
                                    onClick = { targetChannel = ch },
                                    label = { Text(ch.displayName, fontSize = 12.sp) }
                                )
                            }
                        }

                        val matchingAccounts = existingAccounts.filter { it.gameId == targetGame }
                        if (matchingAccounts.isNotEmpty()) {
                            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                matchingAccounts.forEach { acc ->
                                    FilterChip(
                                        selected = targetUid == acc.uid && targetChannel == acc.serverChannel,
                                        onClick = {
                                            targetUid = acc.uid
                                            targetNickname = acc.nickname
                                            targetChannel = acc.serverChannel
                                        },
                                        label = { Text("复用：${acc.nickname.ifBlank { acc.uid }}", fontSize = 11.sp) }
                                    )
                                }
                            }
                        }

                        OutlinedTextField(
                            value = targetUid,
                            onValueChange = { targetUid = it },
                            label = { Text("目标角色 UID（留空则创建独立导入账号）") },
                            singleLine = true,
                            enabled = !isWorking,
                            modifier = Modifier.fillMaxWidth()
                        )

                        Text(
                            text = "提示：支持从相册多选最多 10 张抽卡历史截图，超长图会自动高清切片识别；识别结果必经人工校对预览与防重检测后才入库。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )

                        Button(
                            onClick = {
                                val cfg = currentFormConfig()
                                if (!cfg.isReady) {
                                    statusError = "请先填写完整的 Base URL、模型名称和 API Key"
                                    return@Button
                                }
                                visionService.configStore.saveConfig(cfg)
                                photoPickerLauncher.launch(
                                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                                )
                            },
                            enabled = !isWorking,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Rounded.PhotoLibrary, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("选择抽卡截图并开始 AI 识别")
                        }
                    }
                } else {
                    // ==================== 阶段 2：强制人工校对与防重预览 ====================
                    val poolRules = remember(currentReport.targetGame) {
                        PoolRulesRegistry.rulesFor(currentReport.targetGame)
                    }
                    val duplicateCount = editableRows.count { it.isDuplicateWarning }

                    LazyColumn(
                        modifier = Modifier
                            .weight(1f)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        // 重叠时间段 / 疑似重复预警卡片
                        if (!currentReport.overlapWarningMessage.isNullOrBlank()) {
                            item(key = "overlap_warning") {
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = Color(0xFFFFF4E5),
                                    border = BorderStroke(1.dp, Color(0xFFF59E0B)),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Column(
                                        modifier = Modifier.padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Icon(
                                                imageVector = Icons.Rounded.WarningAmber,
                                                contentDescription = null,
                                                tint = Color(0xFFD97706),
                                                modifier = Modifier.size(18.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = "时间段重叠 / 防重预警",
                                                style = MaterialTheme.typography.titleSmall,
                                                fontWeight = FontWeight.Bold,
                                                color = Color(0xFF92400E)
                                            )
                                        }
                                        Text(
                                            text = currentReport.overlapWarningMessage,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = Color(0xFF78350F)
                                        )
                                        if (duplicateCount > 0) {
                                            TextButton(
                                                onClick = {
                                                    editableRows = editableRows.map { row ->
                                                        if (row.isDuplicateWarning) row.copy(selected = false) else row
                                                    }
                                                }
                                            ) {
                                                Text("取消勾选全部 $duplicateCount 条疑似重复项", color = Color(0xFFB45309))
                                            }
                                        }
                                    }
                                }
                            }
                        }

                        // 校对工具栏
                        item(key = "review_toolbar") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = "${currentReport.targetGame.shortName} · UID ${currentReport.targetUid}（${currentReport.processedSliceCount} 片）",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                                TextButton(
                                    onClick = {
                                        val firstRule = poolRules.firstOrNull()
                                        editableRows = listOf(
                                            VisionRecognizedRow(
                                                localTempId = OpenAiVisionClient.newRowId(),
                                                selected = true,
                                                itemName = "",
                                                rarity = currentReport.targetGame.maxRarity,
                                                poolCategory = firstRule?.category.orEmpty(),
                                                poolName = firstRule?.displayName.orEmpty(),
                                                pulledTimeText = TimeFormatters.formatEpochMillis(System.currentTimeMillis(), 8)
                                            )
                                        ) + editableRows
                                    }
                                ) {
                                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(2.dp))
                                    Text("手动补一条")
                                }
                            }
                        }

                        items(editableRows, key = { it.localTempId }) { row ->
                            EditableVisionRowCard(
                                row = row,
                                maxRarity = currentReport.targetGame.maxRarity,
                                poolRules = poolRules,
                                onUpdate = { updated ->
                                    editableRows = editableRows.map { if (it.localTempId == updated.localTempId) updated else it }
                                },
                                onDelete = {
                                    editableRows = editableRows.filterNot { it.localTempId == row.localTempId }
                                }
                            )
                        }
                    }

                    HorizontalDivider()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = {
                                report = null
                                editableRows = emptyList()
                                statusError = null
                            },
                            enabled = !isWorking,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("返回重选")
                        }
                        val selectedCount = editableRows.count { it.selected && it.itemName.isNotBlank() }
                        Button(
                            onClick = {
                                scope.launch {
                                    isWorking = true
                                    statusError = null
                                    progressText = "正在写入 $selectedCount 条已校对记录…"
                                    val commitRes = visionService.commitVerifiedRows(
                                        gameId = currentReport.targetGame,
                                        serverChannel = currentReport.targetChannel,
                                        uid = currentReport.targetUid,
                                        nickname = targetNickname,
                                        rows = editableRows
                                    )
                                    isWorking = false
                                    progressText = null
                                    commitRes.onSuccess { ins ->
                                        onImportSuccess(
                                            "AI 截图校对导入完成：新增 ${ins.insertedCount} 条，去重跳过 ${ins.skippedCount} 条",
                                            currentReport.targetGame
                                        )
                                    }.onFailure { err ->
                                        statusError = err.message ?: "导入失败"
                                    }
                                }
                            },
                            enabled = !isWorking && selectedCount > 0,
                            modifier = Modifier.weight(1.4f)
                        ) {
                            Icon(Icons.Rounded.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("确认导入（$selectedCount 条）")
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditableVisionRowCard(
    row: VisionRecognizedRow,
    maxRarity: Int,
    poolRules: List<com.gachalog.app.core.stats.PoolRule>,
    onUpdate: (VisionRecognizedRow) -> Unit,
    onDelete: () -> Unit
) {
    val gachaColors = LocalGachaColors.current
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = gachaColors.cardBackground,
        border = BorderStroke(
            width = if (row.isDuplicateWarning) 1.2.dp else 1.dp,
            color = if (row.isDuplicateWarning) Color(0xFFF59E0B) else gachaColors.cardBorder
        ),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = row.selected,
                    onCheckedChange = { onUpdate(row.copy(selected = it)) }
                )
                OutlinedTextField(
                    value = row.itemName,
                    onValueChange = { onUpdate(row.copy(itemName = it)) },
                    label = { Text("角色/武器名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDelete) {
                    Icon(
                        imageVector = Icons.Rounded.DeleteOutline,
                        contentDescription = "删除此行",
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }

            if (row.isDuplicateWarning && row.duplicateReason.isNotBlank()) {
                Text(
                    text = "⚠ ${row.duplicateReason}",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color(0xFFD97706)
                )
            }

            // 星级快速修正
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("星级：", style = MaterialTheme.typography.labelSmall)
                (3..maxRarity).reversed().forEach { star ->
                    FilterChip(
                        selected = row.rarity == star,
                        onClick = { onUpdate(row.copy(rarity = star)) },
                        label = { Text("${star}★", fontSize = 11.sp) }
                    )
                }
            }

            // 卡池分类快速修正
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp)
            ) {
                poolRules.forEach { rule ->
                    FilterChip(
                        selected = row.poolCategory == rule.category,
                        onClick = { onUpdate(row.copy(poolCategory = rule.category, poolName = rule.displayName)) },
                        label = { Text(rule.shortTabName, fontSize = 11.sp) }
                    )
                }
            }

            OutlinedTextField(
                value = row.pulledTimeText,
                onValueChange = { onUpdate(row.copy(pulledTimeText = it)) },
                label = { Text("抽卡时间（YYYY-MM-DD HH:mm:ss，可留空）") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}
