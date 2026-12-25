package com.gachalog.app.core.io

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.stats.PoolRulesRegistry

/**
 * 通用 CSV 编解码器（UTF-8 BOM，兼容 Excel 直接打开且支持 RFC 4180 完整引号转义）
 */
class CsvCodec {

    private val headerColumns = listOf(
        "game_id",
        "server_channel",
        "uid",
        "record_id",
        "time",
        "pool_category",
        "pool_name",
        "item_name",
        "item_type",
        "rarity",
        "is_free",
        "pool_id",
        "item_id",
        "raw_pool_type",
        "sort_order"
    )

    fun exportCsv(batch: ParsedAccountBatch): String {
        val sorted = batch.records.sortedWith(
            compareBy<GachaRecordEntity> { it.pulledAt }
                .thenBy { it.sortOrder }
                .thenBy { it.recordId }
        )

        val sb = StringBuilder()
        // UTF-8 BOM 确保 Windows Excel 双击打开中文不乱码
        sb.append('\uFEFF')
        sb.appendLine(headerColumns.joinToString(","))

        for (rec in sorted) {
            val timeText = rec.rawTimeText.ifBlank {
                TimeFormatters.formatEpochMillis(rec.pulledAt, batch.timezoneOffset)
            }
            val row = listOf(
                rec.gameId.name,
                rec.serverChannel.name,
                rec.uid,
                rec.recordId,
                timeText,
                rec.poolCategory,
                rec.poolName,
                rec.itemName,
                rec.itemType,
                rec.rarity.toString(),
                rec.isFree.toString(),
                rec.poolId,
                rec.itemId,
                rec.rawPoolType,
                rec.sortOrder.toString()
            )
            sb.appendLine(row.joinToString(",") { escapeCsvField(it) })
        }
        return sb.toString()
    }

    fun parseCsv(
        rawContent: String,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null,
        hintUid: String? = null
    ): ImportParseResult {
        val cleaned = rawContent.removePrefix("\uFEFF").trim()
        val rows = parseCsvRows(cleaned)
        if (rows.size < 2) {
            throw IllegalArgumentException("CSV 文件为空或缺少数据行")
        }

        val headerIndex = rows.first().mapIndexed { idx, col -> col.trim().lowercase() to idx }.toMap()

        fun List<String>.col(vararg aliases: String): String {
            for (alias in aliases) {
                val idx = headerIndex[alias.lowercase()]
                if (idx != null && idx < size) {
                    val value = this[idx].trim()
                    if (value.isNotEmpty()) return value
                }
            }
            return ""
        }

        val recordsByAccount = linkedMapOf<Triple<GameId, ServerChannel, String>, MutableList<GachaRecordEntity>>()

        rows.drop(1).forEachIndexed { rowIdx, row ->
            if (row.all { it.isBlank() }) return@forEachIndexed
            val itemName = row.col("item_name", "name", "名称", "角色", "干员", "物品")
            if (itemName.isBlank()) return@forEachIndexed

            val gameId = parseGame(row.col("game_id", "game", "游戏"))
                ?: hintGameId
                ?: GameId.ARKNIGHTS
            val channel = parseChannel(row.col("server_channel", "channel", "区服"))
                ?: hintChannel
                ?: ServerChannel.CN_OFFICIAL
            val uid = row.col("uid", "账号").ifBlank { hintUid ?: "csv_imported" }
            val timeText = row.col("time", "pulled_at", "时间", "抽取时间")
            val pulledAt = TimeFormatters.parseToEpochMillis(timeText, 8)
            val poolName = row.col("pool_name", "pool", "卡池", "寻访名称")
            val rawPoolType = row.col("raw_pool_type", "gacha_type", "pool_type", "卡池类型").ifBlank { poolName }
            val poolCategory = row.col("pool_category").ifBlank {
                PoolRulesRegistry.normalizePoolCategory(gameId, rawPoolType, poolName)
            }
            val rarity = row.col("rarity", "rank_type", "星级", "稀有度")
                .replace("★", "")
                .replace("星", "")
                .toIntOrNull()
                ?: 3
            val sortOrder = row.col("sort_order").toIntOrNull() ?: 0
            val recordId = row.col("record_id", "id", "seq_id").ifBlank {
                "csv_${pulledAt}_${poolCategory}_${sortOrder}_$rowIdx"
            }
            val isFree = row.col("is_free").equals("true", ignoreCase = true)

            val entity = GachaRecordEntity(
                gameId = gameId,
                serverChannel = channel,
                uid = uid,
                recordId = recordId,
                poolCategory = poolCategory,
                rawPoolType = rawPoolType,
                poolId = row.col("pool_id", "gacha_id"),
                poolName = poolName,
                itemId = row.col("item_id"),
                itemName = itemName,
                itemType = row.col("item_type", "类型"),
                rarity = rarity.coerceIn(1, 6),
                isFree = isFree,
                pulledAt = pulledAt,
                rawTimeText = timeText.ifBlank { TimeFormatters.formatEpochMillis(pulledAt, 8) },
                sortOrder = sortOrder
            )

            recordsByAccount
                .getOrPut(Triple(gameId, channel, uid)) { mutableListOf() }
                .add(entity)
        }

        val batches = recordsByAccount.map { (key, list) ->
            ParsedAccountBatch(
                gameId = key.first,
                serverChannel = key.second,
                uid = key.third,
                records = list
            )
        }

        return ImportParseResult(
            detectedFormat = "CSV 表格",
            syncSource = SyncSource.IMPORT_CSV,
            batches = batches
        )
    }

    private fun escapeCsvField(value: String): String {
        val needsQuotes = value.contains(',') || value.contains('"') || value.contains('\n') || value.contains('\r')
        if (!needsQuotes) return value
        return "\"" + value.replace("\"", "\"\"") + "\""
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        val currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0

        while (i < text.length) {
            val ch = text[i]
            if (inQuotes) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(ch)
                }
            } else {
                when (ch) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < text.length && text[i + 1] == '\n') i++
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    '\n' -> {
                        currentRow.add(field.toString())
                        field.setLength(0)
                        rows.add(currentRow.toList())
                        currentRow.clear()
                    }
                    else -> field.append(ch)
                }
            }
            i++
        }

        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow.add(field.toString())
            rows.add(currentRow.toList())
        }
        return rows
    }

    private fun parseGame(raw: String): GameId? {
        if (raw.isBlank()) return null
        val upper = raw.uppercase()
        return when {
            upper.contains("ENDFIELD") || raw.contains("终末地") -> GameId.ENDFIELD
            upper.contains("ARKNIGHTS") || raw.contains("方舟") -> GameId.ARKNIGHTS
            upper.contains("HSR") || raw.contains("星铁") || raw.contains("星穹") -> GameId.HSR
            upper.contains("GENSHIN") || raw.contains("原神") -> GameId.GENSHIN
            upper.contains("ZZZ") || raw.contains("绝区零") -> GameId.ZZZ
            else -> runCatching { GameId.valueOf(upper) }.getOrNull()
        }
    }

    private fun parseChannel(raw: String): ServerChannel? {
        if (raw.isBlank()) return null
        val lower = raw.lowercase()
        return when {
            lower.contains("bili") || raw.contains("B服") || raw.contains("b服") -> ServerChannel.CN_BILIBILI
            lower.contains("global") || raw.contains("国际") -> ServerChannel.GLOBAL_OFFICIAL
            lower.contains("official") || raw.contains("官服") -> ServerChannel.CN_OFFICIAL
            else -> runCatching { ServerChannel.valueOf(raw.uppercase()) }.getOrNull()
        }
    }
}
