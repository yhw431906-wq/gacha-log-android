package com.gachalog.app.core.io

import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.repository.GachaRepository
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ImportExecutionSummary(
    val detectedFormat: String,
    val accountsAffected: Int,
    val fetchedCount: Int,
    val insertedCount: Int,
    val skippedCount: Int,
    val warnings: List<String> = emptyList()
)

/**
 * 统一导入导出管理器：自动嗅探 JSON（UIGF v4/v2/v3、SRGF、方舟/终末地社区与备份格式）与 CSV。
 */
class GachaImportExportManager(
    private val repository: GachaRepository,
    private val json: Json = Json { ignoreUnknownKeys = true; prettyPrint = true }
) {
    private val uigfCodec = UigfCodec(json)
    private val hypergryphCodec = HypergryphJsonCodec(json)
    private val csvCodec = CsvCodec()

    fun parseText(
        rawText: String,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null,
        hintUid: String? = null
    ): ImportParseResult {
        val trimmed = rawText.removePrefix("\uFEFF").trim()
        if (trimmed.isEmpty()) {
            throw IllegalArgumentException("导入文件内容为空")
        }

        return if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
            val element = json.parseToJsonElement(trimmed)
            if (element is JsonObject && uigfCodec.canParse(element)) {
                uigfCodec.parse(element, hintGameId = hintGameId, hintChannel = hintChannel)
            } else {
                hypergryphCodec.parse(
                    rootElement = element,
                    hintGameId = hintGameId,
                    hintChannel = hintChannel,
                    hintUid = hintUid
                )
            }
        } else {
            csvCodec.parseCsv(
                rawContent = trimmed,
                hintGameId = hintGameId,
                hintChannel = hintChannel,
                hintUid = hintUid
            )
        }
    }

    /**
     * 解析并增量写入 Room 数据库（自动创建缺失角色账号，并按复合唯一约束去重）
     */
    suspend fun importFromText(
        rawText: String,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null,
        hintUid: String? = null
    ): ImportExecutionSummary {
        val parsed = parseText(rawText, hintGameId, hintChannel, hintUid)
        var totalFetched = 0
        var totalInserted = 0
        var totalSkipped = 0

        for (batch in parsed.batches) {
            repository.upsertGameAccount(
                gameId = batch.gameId,
                serverChannel = batch.serverChannel,
                uid = batch.uid,
                nickname = batch.nickname,
                authSource = AccountAuthSource.IMPORT_ONLY,
                timezoneOffset = batch.timezoneOffset
            )
            val result = repository.insertRecordsIncremental(
                gameId = batch.gameId,
                channel = batch.serverChannel,
                uid = batch.uid,
                records = batch.records,
                source = parsed.syncSource,
                message = "格式：${parsed.detectedFormat}"
            )
            totalFetched += result.fetchedCount
            totalInserted += result.insertedCount
            totalSkipped += result.skippedCount
        }

        return ImportExecutionSummary(
            detectedFormat = parsed.detectedFormat,
            accountsAffected = parsed.batches.size,
            fetchedCount = totalFetched,
            insertedCount = totalInserted,
            skippedCount = totalSkipped,
            warnings = parsed.warnings
        )
    }

    suspend fun exportAccount(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        nickname: String = "",
        timezoneOffset: Int = 8,
        format: ExportFormat
    ): ExportedPayload {
        val records = repository.getRecordsAscending(gameId, channel, uid)
        val batch = ParsedAccountBatch(
            gameId = gameId,
            serverChannel = channel,
            uid = uid,
            nickname = nickname,
            timezoneOffset = timezoneOffset,
            records = records
        )

        val dateTag = SimpleDateFormat("yyyyMMdd_HHmm", Locale.US).format(Date())
        val content = when (format) {
            ExportFormat.UIGF_V4 -> uigfCodec.exportV4(listOf(batch))
            ExportFormat.HYPERGRYPH_JSON -> hypergryphCodec.exportJson(batch)
            ExportFormat.CSV -> csvCodec.exportCsv(batch)
        }

        val prefix = when (format) {
            ExportFormat.UIGF_V4 -> "uigf_v4_${gameId.name.lowercase()}"
            ExportFormat.HYPERGRYPH_JSON -> "gachalog_${gameId.name.lowercase()}"
            ExportFormat.CSV -> "gachalog_${gameId.name.lowercase()}"
        }

        return ExportedPayload(
            fileName = "${prefix}_${uid}_${dateTag}.${format.fileExtension}",
            mimeType = format.mimeType,
            content = content,
            recordCount = records.size
        )
    }
}
