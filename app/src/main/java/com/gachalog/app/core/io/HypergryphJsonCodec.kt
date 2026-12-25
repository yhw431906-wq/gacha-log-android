package com.gachalog.app.core.io

import com.gachalog.app.BuildConfig
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/**
 * 鹰角系（《明日方舟》&《明日方舟：终末地》）JSON 编解码器：
 * - 导出：标准 GachaLog Hypergryph JSON（全字段无损备份）
 * - 导入：兼容以下多种主流格式：
 *   1. 本应用导出格式（schema = "gachalog-hypergryph-v1"）
 *   2. 明日方舟社区主流格式（如 ArkLog / 明日方舟一图流 / 寻访记录工具的 ts 字典嵌套格式及 list/data 数组格式）
 *   3. 终末地社区及官方分页结构（如 EndLog / 含 seqId、charName/weaponName、poolId、gachaTs 的数组或 data.list 格式）
 */
class HypergryphJsonCodec(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }
) {

    companion object {
        const val SCHEMA_VERSION = "gachalog-hypergryph-v1"
    }

    fun exportJson(
        batch: ParsedAccountBatch,
        appVersion: String = BuildConfig.VERSION_NAME
    ): String {
        val sorted = batch.records.sortedWith(
            compareBy<GachaRecordEntity> { it.pulledAt }
                .thenBy { it.sortOrder }
                .thenBy { it.recordId }
        )

        val root = buildJsonObject {
            put("schema", SCHEMA_VERSION)
            put("export_app", "GachaLog")
            put("export_app_version", appVersion)
            put("export_timestamp", System.currentTimeMillis() / 1000L)
            put("game_id", batch.gameId.name)
            put("server_channel", batch.serverChannel.name)
            put("uid", batch.uid)
            put("nickname", batch.nickname)
            put("timezone", batch.timezoneOffset)
            put(
                "list",
                buildJsonArray {
                    sorted.forEach { rec ->
                        add(
                            buildJsonObject {
                                put("record_id", rec.recordId)
                                put("pool_category", rec.poolCategory)
                                put("raw_pool_type", rec.rawPoolType)
                                put("pool_id", rec.poolId)
                                put("pool_name", rec.poolName)
                                put("item_id", rec.itemId)
                                put("item_name", rec.itemName)
                                put("item_type", rec.itemType)
                                put("rarity", rec.rarity)
                                rec.isNew?.let { put("is_new", it) }
                                put("is_free", rec.isFree)
                                put("pulled_at", rec.pulledAt)
                                put(
                                    "time",
                                    rec.rawTimeText.ifBlank {
                                        TimeFormatters.formatEpochMillis(rec.pulledAt, batch.timezoneOffset)
                                    }
                                )
                                put("sort_order", rec.sortOrder)
                            }
                        )
                    }
                }
            )
        }
        return json.encodeToString(JsonObject.serializer(), root)
    }

    fun parse(
        rootElement: JsonElement,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null,
        hintUid: String? = null
    ): ImportParseResult {
        // 顶层直接是数组（例如直接导出的记录列表）
        if (rootElement is JsonArray) {
            val inferredGame = inferGameFromArray(rootElement, hintGameId)
            val channel = hintChannel ?: ServerChannel.CN_OFFICIAL
            val uid = hintUid?.takeIf { it.isNotBlank() } ?: "imported_${inferredGame.name.lowercase()}"
            val records = parseGenericArray(rootElement, inferredGame, channel, uid, 8)
            return ImportParseResult(
                detectedFormat = "${inferredGame.displayName} JSON 数组",
                syncSource = SyncSource.IMPORT_JSON,
                batches = listOf(ParsedAccountBatch(inferredGame, channel, uid, records = records))
            )
        }

        val root = rootElement as? JsonObject
            ?: throw IllegalArgumentException("无法解析鹰角 JSON：根节点不是对象或数组")

        // 1. 本应用标准格式
        if (root.string("schema") == SCHEMA_VERSION) {
            return parseNativeSchema(root, hintGameId, hintChannel, hintUid)
        }

        // 2. 方舟社区常见时间戳字典格式：{ "info": {...}, "data": { "1700000000": { "c": [["银灰", 5, false]], "p": "标准寻访" } } }
        val dataObj = root["data"] as? JsonObject
        if (dataObj != null && dataObj.keys.isNotEmpty() && dataObj.keys.all { it.toLongOrNull() != null }) {
            return parseArknightsTimestampMap(root, dataObj, hintChannel, hintUid)
        }

        // 3. 通用包装格式（含 data.list / list / records / chars / weapons / data 数组）
        val infoObj = root["info"] as? JsonObject
        val uid = root.string("uid")
            ?: infoObj?.string("uid")
            ?: hintUid
            ?: "imported_hg"
        val nickname = root.string("nickname")
            ?: infoObj?.string("nickname")
            ?: infoObj?.string("nickName")
            ?: ""
        val channel = hintChannel
            ?: parseChannelHint(root.string("server_channel") ?: root.string("channel") ?: infoObj?.string("channel"))
            ?: ServerChannel.CN_OFFICIAL

        val candidateList: JsonArray = when {
            root["list"] is JsonArray -> root["list"] as JsonArray
            root["records"] is JsonArray -> root["records"] as JsonArray
            root["data"] is JsonArray -> root["data"] as JsonArray
            dataObj != null && dataObj["list"] is JsonArray -> dataObj["list"] as JsonArray
            else -> {
                // 终末地部分工具分 char / weapon 两个数组导出
                val charArr = (root["chars"] ?: root["char"] ?: dataObj?.get("char")) as? JsonArray
                val weaponArr = (root["weapons"] ?: root["weapon"] ?: dataObj?.get("weapon")) as? JsonArray
                if (charArr != null || weaponArr != null) {
                    val merged = buildJsonArray {
                        charArr?.forEach { add(it) }
                        weaponArr?.forEach { add(it) }
                    }
                    val gameId = hintGameId ?: GameId.ENDFIELD
                    val records = parseGenericArray(merged, gameId, channel, uid, 8)
                    return ImportParseResult(
                        detectedFormat = "${gameId.displayName} 社区 JSON",
                        syncSource = SyncSource.IMPORT_JSON,
                        batches = listOf(ParsedAccountBatch(gameId, channel, uid, nickname, 8, records))
                    )
                }
                throw IllegalArgumentException("无法识别的鹰角 JSON 结构：未找到有效记录数组")
            }
        }

        val gameId = parseGameHint(root.string("game_id") ?: root.string("game") ?: infoObj?.string("game"))
            ?: inferGameFromArray(candidateList, hintGameId)
        val records = parseGenericArray(candidateList, gameId, channel, uid, 8)

        return ImportParseResult(
            detectedFormat = "${gameId.displayName} 社区 JSON",
            syncSource = SyncSource.IMPORT_JSON,
            batches = listOf(ParsedAccountBatch(gameId, channel, uid, nickname, 8, records))
        )
    }

    private fun parseNativeSchema(
        root: JsonObject,
        hintGameId: GameId?,
        hintChannel: ServerChannel?,
        hintUid: String?
    ): ImportParseResult {
        val gameId = parseGameHint(root.string("game_id")) ?: hintGameId ?: GameId.ARKNIGHTS
        val channel = parseChannelHint(root.string("server_channel")) ?: hintChannel ?: ServerChannel.CN_OFFICIAL
        val uid = root.string("uid")?.takeIf { it.isNotBlank() } ?: hintUid ?: "imported"
        val nickname = root.string("nickname").orEmpty()
        val timezone = root.int("timezone") ?: 8
        val list = root["list"] as? JsonArray ?: JsonArray(emptyList())

        val records = list.mapIndexedNotNull { idx, elem ->
            val obj = elem as? JsonObject ?: return@mapIndexedNotNull null
            val pulledAt = obj.long("pulled_at")
                ?: TimeFormatters.parseToEpochMillis(obj.string("time").orEmpty(), timezone)
            val rawPoolType = obj.string("raw_pool_type").orEmpty()
            val poolName = obj.string("pool_name").orEmpty()
            val poolCategory = obj.string("pool_category")?.takeIf { it.isNotBlank() }
                ?: PoolRulesRegistry.normalizePoolCategory(gameId, rawPoolType, poolName)
            val recordId = obj.string("record_id")?.takeIf { it.isNotBlank() }
                ?: "hg_${pulledAt}_${poolCategory}_$idx"

            GachaRecordEntity(
                gameId = gameId,
                serverChannel = channel,
                uid = uid,
                recordId = recordId,
                poolCategory = poolCategory,
                rawPoolType = rawPoolType,
                poolId = obj.string("pool_id").orEmpty(),
                poolName = poolName,
                itemId = obj.string("item_id").orEmpty(),
                itemName = obj.string("item_name") ?: "未知",
                itemType = obj.string("item_type").orEmpty(),
                rarity = obj.int("rarity") ?: 3,
                isNew = obj.bool("is_new"),
                isFree = obj.bool("is_free") ?: false,
                pulledAt = pulledAt,
                rawTimeText = obj.string("time") ?: TimeFormatters.formatEpochMillis(pulledAt, timezone),
                sortOrder = obj.int("sort_order") ?: 0
            )
        }

        return ImportParseResult(
            detectedFormat = "GachaLog 鹰角备份 JSON",
            syncSource = SyncSource.IMPORT_JSON,
            batches = listOf(ParsedAccountBatch(gameId, channel, uid, nickname, timezone, records))
        )
    }

    /**
     * 解析明日方舟社区工具常见时间戳字典结构：
     * { "info": { "uid": "...", "channel": "1" }, "data": { "1700000000": { "c": [["能天使", 5, true]], "p": "标准寻访" } } }
     * 注：方舟原始接口/部分社区导出 rarity 为 0-based（0..5 代表 1★..6★），部分工具为 1-based（3..6）；
     * 本解析器会自动检测是否包含 rarity == 6 或 rarity <= 2 来精确归一化为 1-based（3..6★）。
     */
    private fun parseArknightsTimestampMap(
        root: JsonObject,
        dataObj: JsonObject,
        hintChannel: ServerChannel?,
        hintUid: String?
    ): ImportParseResult {
        val infoObj = root["info"] as? JsonObject
        val uid = infoObj?.string("uid") ?: root.string("uid") ?: hintUid ?: "arknights_imported"
        val nickname = infoObj?.string("nickName") ?: infoObj?.string("nickname") ?: ""
        val channel = hintChannel
            ?: parseChannelHint(infoObj?.string("channel") ?: infoObj?.string("channelMasterId"))
            ?: ServerChannel.CN_OFFICIAL

        // 先扫描一遍判断 rarity 是 0-based (0..5) 还是 1-based (3..6)
        val rawRarities = mutableListOf<Int>()
        dataObj.values.forEach { entry ->
            val chars = (entry as? JsonObject)?.get("c") as? JsonArray ?: return@forEach
            chars.forEach { item ->
                val tuple = item as? JsonArray ?: return@forEach
                val r = (tuple.getOrNull(1) as? JsonPrimitive)?.intOrNull
                if (r != null) rawRarities.add(r)
            }
        }
        val isZeroBasedRarity = rawRarities.isNotEmpty() && rawRarities.none { it >= 6 } && rawRarities.any { it <= 2 }

        val records = mutableListOf<GachaRecordEntity>()
        dataObj.entries.sortedBy { it.key.toLongOrNull() ?: 0L }.forEach { (tsKey, entryElem) ->
            val entry = entryElem as? JsonObject ?: return@forEach
            val tsRaw = tsKey.toLongOrNull() ?: 0L
            val pulledAt = if (tsRaw < 100_000_000_000L) tsRaw * 1000L else tsRaw
            val poolName = entry.string("p") ?: entry.string("pool") ?: ""
            val poolId = entry.string("poolId") ?: poolName
            val rawType = entry.string("poolType") ?: poolName
            val category = PoolRulesRegistry.normalizePoolCategory(GameId.ARKNIGHTS, rawType, poolName)
            val chars = (entry["c"] ?: entry["chars"]) as? JsonArray ?: return@forEach

            chars.forEachIndexed { pos, charElem ->
                when (charElem) {
                    is JsonArray -> {
                        val name = (charElem.getOrNull(0) as? JsonPrimitive)?.contentOrNull ?: return@forEachIndexed
                        val rawRarity = (charElem.getOrNull(1) as? JsonPrimitive)?.intOrNull ?: 2
                        val rarity = if (isZeroBasedRarity) rawRarity + 1 else rawRarity
                        val isNew = (charElem.getOrNull(2) as? JsonPrimitive)?.booleanOrNull
                        records.add(
                            GachaRecordEntity(
                                gameId = GameId.ARKNIGHTS,
                                serverChannel = channel,
                                uid = uid,
                                recordId = "ak_${pulledAt}_${pos}",
                                poolCategory = category,
                                rawPoolType = rawType,
                                poolId = poolId,
                                poolName = poolName,
                                itemName = name,
                                itemType = "干员",
                                rarity = rarity.coerceIn(1, 6),
                                isNew = isNew,
                                pulledAt = pulledAt,
                                rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, 8),
                                sortOrder = pos
                            )
                        )
                    }
                    is JsonObject -> {
                        val name = charElem.string("name") ?: return@forEachIndexed
                        val rawRarity = charElem.int("rarity") ?: 2
                        val rarity = if (isZeroBasedRarity) rawRarity + 1 else rawRarity
                        records.add(
                            GachaRecordEntity(
                                gameId = GameId.ARKNIGHTS,
                                serverChannel = channel,
                                uid = uid,
                                recordId = charElem.string("id") ?: "ak_${pulledAt}_${pos}",
                                poolCategory = category,
                                rawPoolType = rawType,
                                poolId = poolId,
                                poolName = poolName,
                                itemId = charElem.string("charId").orEmpty(),
                                itemName = name,
                                itemType = "干员",
                                rarity = rarity.coerceIn(1, 6),
                                isNew = charElem.bool("isNew"),
                                pulledAt = pulledAt,
                                rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, 8),
                                sortOrder = pos
                            )
                        )
                    }
                    else -> Unit
                }
            }
        }

        return ImportParseResult(
            detectedFormat = "明日方舟社区 JSON（时间戳字典）",
            syncSource = SyncSource.IMPORT_JSON,
            batches = listOf(ParsedAccountBatch(GameId.ARKNIGHTS, channel, uid, nickname, 8, records))
        )
    }

    private fun parseGenericArray(
        array: JsonArray,
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        timezone: Int
    ): List<GachaRecordEntity> {
        val records = mutableListOf<GachaRecordEntity>()

        // 检测是否包含方舟官方分页嵌套结构 { "ts": 1700000000, "pool": "...", "chars": [...] }
        val hasNestedChars = array.any { (it as? JsonObject)?.get("chars") is JsonArray }
        if (hasNestedChars) {
            val allRawRarities = mutableListOf<Int>()
            array.forEach { elem ->
                ((elem as? JsonObject)?.get("chars") as? JsonArray)?.forEach { c ->
                    (c as? JsonObject)?.int("rarity")?.let { allRawRarities.add(it) }
                }
            }
            val zeroBased = allRawRarities.isNotEmpty() && allRawRarities.none { it >= 6 } && allRawRarities.any { it <= 2 }

            array.forEach { elem ->
                val obj = elem as? JsonObject ?: return@forEach
                val ts = obj.long("ts") ?: 0L
                val pulledAt = if (ts < 100_000_000_000L) ts * 1000L else ts
                val poolName = obj.string("pool") ?: obj.string("poolName") ?: ""
                val category = PoolRulesRegistry.normalizePoolCategory(gameId, poolName, poolName)
                val chars = obj["chars"] as? JsonArray ?: return@forEach
                chars.forEachIndexed { pos, cElem ->
                    val c = cElem as? JsonObject ?: return@forEachIndexed
                    val rawRarity = c.int("rarity") ?: 2
                    val rarity = if (zeroBased) rawRarity + 1 else rawRarity
                    records.add(
                        GachaRecordEntity(
                            gameId = gameId,
                            serverChannel = channel,
                            uid = uid,
                            recordId = "ak_${pulledAt}_${pos}",
                            poolCategory = category,
                            rawPoolType = poolName,
                            poolId = poolName,
                            poolName = poolName,
                            itemName = c.string("name") ?: "未知",
                            itemType = "干员",
                            rarity = rarity.coerceIn(1, 6),
                            isNew = c.bool("isNew"),
                            pulledAt = pulledAt,
                            rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, timezone),
                            sortOrder = pos
                        )
                    )
                }
            }
            return records
        }

        // 扁平数组（兼容终末地官方/社区导出与方舟扁平导出）
        array.forEachIndexed { idx, elem ->
            val obj = elem as? JsonObject ?: return@forEachIndexed
            val isWeapon = obj.containsKey("weaponName") || obj.containsKey("weaponId")
            val itemName = obj.string("charName")
                ?: obj.string("weaponName")
                ?: obj.string("item_name")
                ?: obj.string("name")
                ?: return@forEachIndexed
            val itemId = obj.string("charId")
                ?: obj.string("weaponId")
                ?: obj.string("item_id")
                ?: ""
            val poolId = obj.string("poolId") ?: obj.string("pool_id") ?: ""
            val poolName = obj.string("poolName") ?: obj.string("pool_name") ?: obj.string("pool") ?: ""
            val rawPoolType = obj.string("poolType")
                ?: obj.string("pool_type")
                ?: obj.string("raw_pool_type")
                ?: if (isWeapon) "weapon" else poolName
            val category = PoolRulesRegistry.normalizePoolCategory(gameId, rawPoolType, poolName)
            val rarity = obj.int("rarity") ?: obj.int("rank") ?: 4
            val tsRaw = obj.string("gachaTs")
                ?: obj.string("pulled_at")
                ?: obj.string("ts")
                ?: obj.string("time")
                ?: ""
            val pulledAt = TimeFormatters.parseToEpochMillis(tsRaw, timezone)
            val recordId = obj.string("seqId")
                ?: obj.string("seq_id")
                ?: obj.string("record_id")
                ?: obj.string("id")
                ?: "${gameId.name.lowercase()}_${pulledAt}_${idx}"

            records.add(
                GachaRecordEntity(
                    gameId = gameId,
                    serverChannel = channel,
                    uid = uid,
                    recordId = recordId,
                    poolCategory = category,
                    rawPoolType = rawPoolType,
                    poolId = poolId,
                    poolName = poolName,
                    itemId = itemId,
                    itemName = itemName,
                    itemType = obj.string("item_type") ?: if (isWeapon) "武器" else "干员",
                    rarity = rarity.coerceIn(1, 6),
                    isNew = obj.bool("isNew") ?: obj.bool("is_new"),
                    isFree = obj.bool("isFree") ?: obj.bool("is_free") ?: false,
                    pulledAt = pulledAt,
                    rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, timezone),
                    sortOrder = obj.int("sort_order") ?: obj.int("pos") ?: 0
                )
            )
        }
        return records
    }

    private fun inferGameFromArray(array: JsonArray, hintGameId: GameId?): GameId {
        if (hintGameId != null) return hintGameId
        val sample = array.firstOrNull() as? JsonObject ?: return GameId.ARKNIGHTS
        return if (
            sample.containsKey("seqId") ||
            sample.containsKey("seq_id") ||
            sample.containsKey("gachaTs") ||
            sample.containsKey("weaponName") ||
            sample.containsKey("charName")
        ) {
            GameId.ENDFIELD
        } else {
            GameId.ARKNIGHTS
        }
    }

    private fun parseGameHint(raw: String?): GameId? {
        if (raw.isNullOrBlank()) return null
        val upper = raw.trim().uppercase()
        return when {
            upper.contains("ENDFIELD") || upper.contains("终末地") -> GameId.ENDFIELD
            upper.contains("ARKNIGHTS") || upper == "AK" || upper.contains("方舟") -> GameId.ARKNIGHTS
            upper.contains("HSR") || upper.contains("HKRPG") -> GameId.HSR
            else -> runCatching { GameId.valueOf(upper) }.getOrNull()
        }
    }

    private fun parseChannelHint(raw: String?): ServerChannel? {
        if (raw.isNullOrBlank()) return null
        val lower = raw.trim().lowercase()
        return when {
            lower == "2" || lower.contains("bili") || lower.contains("b服") -> ServerChannel.CN_BILIBILI
            lower.contains("global") || lower.contains("en") || lower.contains("jp") -> ServerChannel.GLOBAL_OFFICIAL
            lower == "1" || lower.contains("official") || lower.contains("官服") -> ServerChannel.CN_OFFICIAL
            else -> runCatching { ServerChannel.valueOf(raw.trim().uppercase()) }.getOrNull()
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toLongOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.lowercase()?.let {
                when (it) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> null
                }
            }
}
