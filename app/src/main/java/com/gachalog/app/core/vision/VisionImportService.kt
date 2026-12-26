package com.gachalog.app.core.vision

import android.content.Context
import android.net.Uri
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.repository.IncrementalInsertResult
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlin.math.abs

data class VisionProgress(
    val currentStep: Int,
    val totalSteps: Int,
    val message: String
)

/**
 * AI 视觉截图识别与人工校对防重导入编排服务：
 * 1. 将用户选中的抽卡截图进行本地压缩/长图切片；
 * 2. 直连用户配置的 OpenAI 兼容视觉接口（如 DeepSeek deepseek-flash）提取结构化记录；
 * 3. 与目标账号本地数据库记录做「重叠时间段预警」与「逐条疑似重复检测」；
 * 4. 仅在用户于预览校对页手工确认后，才执行去重写入 Room 数据库。
 */
class VisionImportService(
    val configStore: VisionApiConfigStore,
    val visionClient: OpenAiVisionClient,
    private val repository: GachaRepository
) {

    /**
     * 批量识别多张截图（Android Photo Picker 返回的 Uri 列表），输出待人工校对的预览报告
     */
    suspend fun recognizeScreenshotsFromUris(
        context: Context,
        uris: List<Uri>,
        gameId: GameId,
        serverChannel: ServerChannel,
        uid: String,
        configOverride: VisionApiConfig? = null,
        onProgress: (VisionProgress) -> Unit = {}
    ): Result<VisionRecognitionReport> = runCatching {
        if (uris.isEmpty()) error("请先选择至少一张抽卡历史截图")
        val allSlices = mutableListOf<String>()
        uris.forEachIndexed { idx, uri ->
            onProgress(VisionProgress(idx + 1, uris.size, "正在压缩与切片第 ${idx + 1}/${uris.size} 张截图…"))
            val slices = VisionImagePreprocessor.prepareBase64SlicesFromUri(context, uri).getOrThrow()
            allSlices.addAll(slices)
        }
        recognizePreparedSlices(
            base64Slices = allSlices,
            screenshotCount = uris.size,
            gameId = gameId,
            serverChannel = serverChannel,
            uid = uid,
            configOverride = configOverride,
            onProgress = onProgress
        ).getOrThrow()
    }

    /**
     * 对已准备好的 Base64 图像分片执行识别与防重检测（便于单元测试直接调用）
     */
    suspend fun recognizePreparedSlices(
        base64Slices: List<String>,
        screenshotCount: Int,
        gameId: GameId,
        serverChannel: ServerChannel,
        uid: String,
        configOverride: VisionApiConfig? = null,
        onProgress: (VisionProgress) -> Unit = {}
    ): Result<VisionRecognitionReport> = runCatching {
        val config = configOverride ?: configStore.getCurrentConfig()
        if (!config.isReady) {
            error("请先配置视觉模型 Base URL、模型名称与 API Key")
        }
        if (base64Slices.isEmpty()) error("没有可识别的图片分片")

        val rawParsed = mutableListOf<RawVisionParsedRecord>()
        base64Slices.forEachIndexed { idx, sliceB64 ->
            onProgress(
                VisionProgress(
                    currentStep = idx + 1,
                    totalSteps = base64Slices.size,
                    message = "正在调用 ${config.modelName} 识别第 ${idx + 1}/${base64Slices.size} 片截图…"
                )
            )
            val sliceItems = visionClient.recognizeScreenshotSlice(config, gameId, sliceB64).getOrThrow()
            rawParsed.addAll(sliceItems)
        }

        // 长图切片上下重叠区域去重（相邻分片间同名称+同星级+同非空时间自动去重）
        val dedupedAcrossSlices = deduplicateSliceOverlap(rawParsed)

        // 读取目标账号本地现有记录，执行防重与重叠时间段预警
        val cleanUid = uid.trim().ifBlank { "ai_${gameId.name.lowercase()}" }
        val existingRecords = repository.getRecordsAscending(gameId, serverChannel, cleanUid)
        val annotated = annotateDuplicateAndOverlap(
            parsed = dedupedAcrossSlices,
            existingRecords = existingRecords
        )

        VisionRecognitionReport(
            targetGame = gameId,
            targetChannel = serverChannel,
            targetUid = cleanUid,
            screenshotCount = screenshotCount,
            processedSliceCount = base64Slices.size,
            rows = annotated.first,
            overlapWarningMessage = annotated.second,
            modelNotice = "识别模型：${config.modelName}（请人工核对星级、卡池与时间后再确认入库）"
        )
    }

    /**
     * 将用户在人工校对预览页确认后的记录写入 Room 数据库（幂等去重，不影响已有官方同步记录）
     */
    suspend fun commitVerifiedRows(
        gameId: GameId,
        serverChannel: ServerChannel,
        uid: String,
        nickname: String = "",
        rows: List<VisionRecognizedRow>
    ): Result<IncrementalInsertResult> = runCatching {
        val selectedRows = rows.filter { it.selected && it.itemName.isNotBlank() }
        if (selectedRows.isEmpty()) {
            error("请至少保留并勾选一条有效记录再导入")
        }
        val cleanUid = uid.trim().ifBlank { "ai_${gameId.name.lowercase()}" }
        val baseNow = System.currentTimeMillis()

        val entities = selectedRows.mapIndexed { idx, row ->
            val pulledAt = if (row.pulledTimeText.isNotBlank()) {
                val parsedTs = TimeFormatters.parseToEpochMillis(row.pulledTimeText, 8)
                if (parsedTs > 0L) parsedTs else baseNow - (selectedRows.size - idx) * 1000L
            } else {
                baseNow - (selectedRows.size - idx) * 1000L
            }
            val normalizedCategory = PoolRulesRegistry.normalizePoolCategory(
                gameId = gameId,
                rawPoolType = row.poolCategory,
                poolName = row.poolName
            )
            val rule = PoolRulesRegistry.ruleFor(gameId, normalizedCategory)
            val cleanName = row.itemName.trim()
            val deterministicKey = "${normalizedCategory}_${pulledAt}_${cleanName}_${row.rarity}_$idx"
            val recordId = "ai_${gameId.name.lowercase()}_${pulledAt}_${deterministicKey.hashCode().toUInt()}"

            GachaRecordEntity(
                gameId = gameId,
                serverChannel = serverChannel,
                uid = cleanUid,
                recordId = recordId,
                poolCategory = normalizedCategory,
                rawPoolType = normalizedCategory,
                poolId = row.poolName.ifBlank { normalizedCategory },
                poolName = row.poolName.ifBlank { rule.displayName },
                itemName = cleanName,
                itemType = row.itemType.ifBlank { if (gameId == GameId.HSR) "角色" else "干员" },
                rarity = row.rarity.coerceIn(1, gameId.maxRarity),
                isFree = row.isFree,
                pulledAt = pulledAt,
                rawTimeText = row.pulledTimeText.ifBlank { TimeFormatters.formatEpochMillis(pulledAt, 8) },
                sortOrder = idx
            )
        }

        repository.upsertGameAccount(
            gameId = gameId,
            serverChannel = serverChannel,
            uid = cleanUid,
            nickname = nickname,
            authSource = AccountAuthSource.IMPORT_ONLY,
            timezoneOffset = 8,
            activateIfFirst = true
        )

        repository.insertRecordsIncremental(
            gameId = gameId,
            channel = serverChannel,
            uid = cleanUid,
            records = entities,
            source = SyncSource.IMPORT_AI_VISION,
            message = "AI 视觉截图识别导入（已人工校对）"
        )
    }

    internal fun deduplicateSliceOverlap(items: List<RawVisionParsedRecord>): List<RawVisionParsedRecord> {
        val result = mutableListOf<RawVisionParsedRecord>()
        val seenTimedKeys = mutableSetOf<String>()
        for (item in items) {
            if (item.pulledTimeText.isNotBlank()) {
                val key = "${item.itemName}|${item.rarity}|${item.pulledTimeText}|${item.poolCategory}"
                if (!seenTimedKeys.add(key)) continue
            }
            result.add(item)
        }
        return result
    }

    internal fun annotateDuplicateAndOverlap(
        parsed: List<RawVisionParsedRecord>,
        existingRecords: List<GachaRecordEntity>
    ): Pair<List<VisionRecognizedRow>, String?> {
        val existingMinTs = existingRecords.minOfOrNull { it.pulledAt }
        val existingMaxTs = existingRecords.maxOfOrNull { it.pulledAt }
        var duplicateRowCount = 0
        var timeRangeOverlapped = false

        val rows = parsed.map { item ->
            val itemTs = if (item.pulledTimeText.isNotBlank()) {
                TimeFormatters.parseToEpochMillis(item.pulledTimeText, 8)
            } else {
                0L
            }

            if (itemTs > 0L && existingMinTs != null && existingMaxTs != null) {
                if (itemTs in (existingMinTs - OVERLAP_WINDOW_MS)..(existingMaxTs + OVERLAP_WINDOW_MS)) {
                    timeRangeOverlapped = true
                }
            }

            val exactMatch = if (itemTs > 0L) {
                existingRecords.firstOrNull { existing ->
                    existing.itemName.equals(item.itemName, ignoreCase = true) &&
                        existing.rarity == item.rarity &&
                        abs(existing.pulledAt - itemTs) <= EXACT_DUP_TOLERANCE_MS
                }
            } else {
                null
            }

            val isDup = exactMatch != null
            if (isDup) duplicateRowCount++

            VisionRecognizedRow(
                localTempId = OpenAiVisionClient.newRowId(),
                selected = !isDup, // 高度疑似重复项默认先取消勾选，防止手误重复统计，用户仍可手动勾选
                itemName = item.itemName,
                itemType = item.itemType,
                rarity = item.rarity,
                poolCategory = item.poolCategory,
                poolName = item.poolName,
                pulledTimeText = item.pulledTimeText,
                isFree = item.isFree,
                isDuplicateWarning = isDup,
                duplicateReason = if (isDup) {
                    "与本地已有记录「${exactMatch!!.itemName}」时间差在 2 分钟内，已默认取消勾选"
                } else {
                    ""
                }
            )
        }

        val overlapWarning = when {
            duplicateRowCount > 0 && timeRangeOverlapped -> {
                "防重预警：检测到 $duplicateRowCount 条记录与本地已有数据疑似重复（已自动取消勾选），且截图时间段与本地历史记录区间重叠，请核对后再确认导入。"
            }
            duplicateRowCount > 0 -> {
                "防重预警：检测到 $duplicateRowCount 条记录与本地已有数据疑似重复（已自动取消勾选），请核对确认。"
            }
            timeRangeOverlapped && existingMinTs != null && existingMaxTs != null -> {
                val rangeStr = "${TimeFormatters.formatEpochMillis(existingMinTs, 8).take(10)} ~ ${TimeFormatters.formatEpochMillis(existingMaxTs, 8).take(10)}"
                "时间段重叠提醒：当前截图记录时间落在本机已有历史区间（$rangeStr）内，若其中包含已通过官方同步拉取的记录，请取消勾选重复项以免影响保底统计。"
            }
            else -> null
        }

        return rows to overlapWarning
    }

    companion object {
        private const val EXACT_DUP_TOLERANCE_MS = 120_000L // ±2 分钟内同名同星视为疑似重复
        private const val OVERLAP_WINDOW_MS = 24L * 60 * 60 * 1000 // ±1 天时间段重叠提醒
    }
}
