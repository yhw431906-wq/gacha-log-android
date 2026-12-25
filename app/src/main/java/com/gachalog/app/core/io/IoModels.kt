package com.gachalog.app.core.io

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

enum class ExportFormat(
    val displayName: String,
    val fileExtension: String,
    val mimeType: String
) {
    UIGF_V4("UIGF v4.0 JSON（米家通用）", "json", "application/json"),
    HYPERGRYPH_JSON("鹰角抽卡记录 JSON（通用备份）", "json", "application/json"),
    CSV("通用表格 CSV（Excel 兼容）", "csv", "text/csv")
}

data class ParsedAccountBatch(
    val gameId: GameId,
    val serverChannel: ServerChannel,
    val uid: String,
    val nickname: String = "",
    val timezoneOffset: Int = 8,
    val records: List<GachaRecordEntity>
)

data class ImportParseResult(
    val detectedFormat: String,
    val syncSource: SyncSource,
    val batches: List<ParsedAccountBatch>,
    val warnings: List<String> = emptyList()
) {
    val totalRecordCount: Int
        get() = batches.sumOf { it.records.size }
}

data class ExportedPayload(
    val fileName: String,
    val mimeType: String,
    val content: String,
    val recordCount: Int
)

internal object TimeFormatters {
    val standardFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun parseToEpochMillis(rawTime: String, timezoneOffsetHours: Int = 8): Long {
        val trimmed = rawTime.trim()
        if (trimmed.isEmpty()) return 0L

        // 纯数字时间戳（支持秒级或毫秒级）
        trimmed.toLongOrNull()?.let { numeric ->
            return if (numeric < 100_000_000_000L) numeric * 1000L else numeric
        }

        // ISO-8601 (含 Z 或时区)
        runCatching { return Instant.parse(trimmed).toEpochMilli() }

        val normalized = trimmed.replace('/', '-').replace('T', ' ').substringBefore('.')
        val zone = ZoneOffset.ofHours(timezoneOffsetHours.coerceIn(-12, 14))
        return runCatching {
            LocalDateTime.parse(normalized, standardFormatter).toInstant(zone).toEpochMilli()
        }.getOrElse {
            0L
        }
    }

    fun formatEpochMillis(epochMillis: Long, timezoneOffsetHours: Int = 8): String {
        if (epochMillis <= 0L) return ""
        val zone = ZoneOffset.ofHours(timezoneOffsetHours.coerceIn(-12, 14))
        return Instant.ofEpochMilli(epochMillis).atOffset(zone).toLocalDateTime().format(standardFormatter)
    }
}
