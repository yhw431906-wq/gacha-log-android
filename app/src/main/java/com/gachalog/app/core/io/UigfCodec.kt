package com.gachalog.app.core.io

import com.gachalog.app.BuildConfig
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * 米哈游系统一可交换抽卡记录编解码器：
 * - 导出：严格遵循 UIGF v4.0 标准（原生支持 hkrpg，并预留 hk4e / nap）
 * - 导入：自动兼容 UIGF v4.x、旧版 SRGF v1.0 以及旧版 UIGF v2.x / v3.x
 */
class UigfCodec(
    private val json: Json = Json {
        ignoreUnknownKeys = true
        prettyPrint = true
    }
) {
    fun canParse(root: JsonObject): Boolean {
        if (root.containsKey("hkrpg") || root.containsKey("hk4e") || root.containsKey("nap")) {
            return true
        }
        val info = root["info"] as? JsonObject ?: return false
        return info.containsKey("srgf_version") ||
            info.containsKey("uigf_version") ||
            (info["version"]?.jsonPrimitive?.contentOrNull?.startsWith("v4") == true)
    }

    fun parse(
        root: JsonObject,
        hintGameId: GameId? = null,
        hintChannel: ServerChannel? = null
    ): ImportParseResult {
        val info = root["info"] as? JsonObject
        val version = info?.string("version")
            ?: info?.string("srgf_version")
            ?: info?.string("uigf_version")
            ?: ""

        // 1. UIGF v4.x（按游戏 key 分组：hkrpg / hk4e / nap）
        if (root.containsKey("hkrpg") || root.containsKey("hk4e") || root.containsKey("nap")) {
            val batches = mutableListOf<ParsedAccountBatch>()
            val warnings = mutableListOf<String>()

            parseV4GameSection(root["hkrpg"] as? JsonArray, GameId.HSR, hintChannel, batches, warnings)
            parseV4GameSection(root["hk4e"] as? JsonArray, GameId.GENSHIN, hintChannel, batches, warnings)
            parseV4GameSection(root["nap"] as? JsonArray, GameId.ZZZ, hintChannel, batches, warnings)

            return ImportParseResult(
                detectedFormat = "UIGF ${version.ifBlank { "v4.0" }}",
                syncSource = SyncSource.IMPORT_UIGF,
                batches = batches,
                warnings = warnings
            )
        }

        // 2. 旧版 SRGF v1.0（崩坏：星穹铁道）或 UIGF v2.x / v3.x（原神）
        val list = root["list"] as? JsonArray
            ?: throw IllegalArgumentException("无法识别的 UIGF/SRGF 文件：缺少 list 字段")
        val uid = info?.string("uid").orEmpty()
        if (uid.isBlank()) {
            throw IllegalArgumentException("无法识别的 UIGF/SRGF 文件：info.uid 为空")
        }

        val isSrgf = info?.containsKey("srgf_version") == true
        val gameId = when {
            isSrgf -> GameId.HSR
            hintGameId != null -> hintGameId
            info?.containsKey("uigf_version") == true -> GameId.GENSHIN
            else -> GameId.HSR
        }
        val timezone = info?.int("region_time_zone") ?: info?.int("timezone") ?: 8
        val lang = info?.string("lang").orEmpty()
        val channel = hintChannel ?: inferHoyoServerChannel(gameId, uid)

        val records = parseRecordList(
            array = list,
            gameId = gameId,
            channel = channel,
            uid = uid,
            timezoneOffset = timezone,
            defaultLang = lang
        )

        val formatName = if (isSrgf) {
            "SRGF ${info?.string("srgf_version").orEmpty().ifBlank { "v1.0" }}"
        } else {
            "UIGF ${info?.string("uigf_version").orEmpty().ifBlank { "v2/v3" }}"
        }

        return ImportParseResult(
            detectedFormat = formatName,
            syncSource = SyncSource.IMPORT_UIGF,
            batches = listOf(
                ParsedAccountBatch(
                    gameId = gameId,
                    serverChannel = channel,
                    uid = uid,
                    timezoneOffset = timezone,
                    records = records
                )
            )
        )
    }

    /**
     * 导出为 UIGF v4.0 标准 JSON（支持单账号或多账号打包）
     */
    fun exportV4(
        accounts: List<ParsedAccountBatch>,
        appVersion: String = BuildConfig.VERSION_NAME
    ): String {
        val nowSeconds = System.currentTimeMillis() / 1000L
        val groupedByGame = accounts.groupBy { it.gameId }

        val root = buildJsonObject {
            put(
                "info",
                buildJsonObject {
                    put("export_timestamp", nowSeconds)
                    put("export_app", "GachaLog")
                    put("export_app_version", appVersion)
                    put("version", "v4.0")
                }
            )

            groupedByGame.forEach { (gameId, gameBatches) ->
                val sectionKey = when (gameId) {
                    GameId.HSR -> "hkrpg"
                    GameId.GENSHIN -> "hk4e"
                    GameId.ZZZ -> "nap"
                    else -> return@forEach
                }
                put(
                    sectionKey,
                    buildJsonArray {
                        gameBatches.forEach { batch ->
                            add(buildV4AccountObject(batch))
                        }
                    }
                )
            }
        }

        return json.encodeToString(JsonObject.serializer(), root)
    }

    private fun parseV4GameSection(
        section: JsonArray?,
        gameId: GameId,
        hintChannel: ServerChannel?,
        outBatches: MutableList<ParsedAccountBatch>,
        warnings: MutableList<String>
    ) {
        if (section == null) return
        for (element in section) {
            val accObj = element as? JsonObject ?: continue
            val uid = accObj.string("uid").orEmpty()
            if (uid.isBlank()) {
                warnings.add("跳过缺少 uid 的 ${gameId.displayName} 账号条目")
                continue
            }
            val timezone = accObj.int("timezone") ?: accObj.int("region_time_zone") ?: 8
            val lang = accObj.string("lang").orEmpty()
            val channel = hintChannel ?: inferHoyoServerChannel(gameId, uid)
            val list = accObj["list"] as? JsonArray ?: JsonArray(emptyList())

            val records = parseRecordList(
                array = list,
                gameId = gameId,
                channel = channel,
                uid = uid,
                timezoneOffset = timezone,
                defaultLang = lang
            )
            outBatches.add(
                ParsedAccountBatch(
                    gameId = gameId,
                    serverChannel = channel,
                    uid = uid,
                    timezoneOffset = timezone,
                    records = records
                )
            )
        }
    }

    private fun parseRecordList(
        array: JsonArray,
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        timezoneOffset: Int,
        defaultLang: String
    ): List<GachaRecordEntity> {
        val result = ArrayList<GachaRecordEntity>(array.size)
        array.forEachIndexed { index, element ->
            val obj = element as? JsonObject ?: return@forEachIndexed
            val id = obj.string("id").orEmpty()
            val rawTime = obj.string("time").orEmpty()
            val pulledAt = TimeFormatters.parseToEpochMillis(rawTime, timezoneOffset)
            val rawType = obj.string("gacha_type")
                ?: obj.string("uigf_gacha_type")
                ?: ""
            val uigfType = obj.string("uigf_gacha_type") ?: rawType
            val gachaId = obj.string("gacha_id").orEmpty()
            val itemId = obj.string("item_id").orEmpty()
            val name = obj.string("name").orEmpty()
            val itemType = obj.string("item_type").orEmpty()
            val rankType = obj.string("rank_type")?.toIntOrNull() ?: 3
            val count = obj.string("count") ?: "1"
            val lang = obj.string("lang") ?: defaultLang

            val category = PoolRulesRegistry.normalizePoolCategory(gameId, uigfType.ifBlank { rawType })
            val rule = PoolRulesRegistry.ruleFor(gameId, category)
            val recordId = id.ifBlank { "uigf_${pulledAt}_${category}_$index" }

            val extra = buildJsonObject {
                if (uigfType.isNotBlank()) put("uigf_gacha_type", uigfType)
                if (count != "1") put("count", count)
                if (lang.isNotBlank()) put("lang", lang)
            }

            result.add(
                GachaRecordEntity(
                    gameId = gameId,
                    serverChannel = channel,
                    uid = uid,
                    recordId = recordId,
                    poolCategory = category,
                    rawPoolType = rawType.ifBlank { uigfType },
                    poolId = gachaId,
                    poolName = rule.displayName,
                    itemId = itemId,
                    itemName = name.ifBlank { itemId.ifBlank { "未知物品" } },
                    itemType = itemType,
                    rarity = rankType,
                    pulledAt = pulledAt,
                    rawTimeText = rawTime.ifBlank { TimeFormatters.formatEpochMillis(pulledAt, timezoneOffset) },
                    sortOrder = 0,
                    extraJson = if (extra.isEmpty()) null else extra.toString()
                )
            )
        }
        return result
    }

    private fun buildV4AccountObject(batch: ParsedAccountBatch): JsonObject {
        val sorted = batch.records.sortedWith(
            compareBy<GachaRecordEntity> { it.pulledAt }
                .thenBy { it.sortOrder }
                .thenBy { it.recordId }
        )
        val detectedLang = sorted.firstNotNullOfOrNull { rec ->
            rec.extraJson?.let { raw ->
                runCatching { json.parseToJsonElement(raw).jsonObject.string("lang") }.getOrNull()
            }
        }?.ifBlank { "zh-cn" } ?: "zh-cn"

        return buildJsonObject {
            put("uid", batch.uid)
            put("timezone", batch.timezoneOffset)
            put("lang", detectedLang)
            put(
                "list",
                buildJsonArray {
                    sorted.forEach { rec ->
                        val extraObj = rec.extraJson?.let { raw ->
                            runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull()
                        }
                        val uigfType = extraObj?.string("uigf_gacha_type")
                            ?.takeIf { it.isNotBlank() }
                            ?: PoolRulesRegistry.toUigfGachaType(batch.gameId, rec.poolCategory, rec.rawPoolType)
                        val count = extraObj?.string("count")?.takeIf { it.isNotBlank() } ?: "1"
                        val timeText = rec.rawTimeText.ifBlank {
                            TimeFormatters.formatEpochMillis(rec.pulledAt, batch.timezoneOffset)
                        }

                        add(
                            buildJsonObject {
                                put("gacha_id", rec.poolId)
                                put("gacha_type", rec.rawPoolType.ifBlank { uigfType })
                                put("uigf_gacha_type", uigfType)
                                put("item_id", rec.itemId)
                                put("count", count)
                                put("time", timeText)
                                put("name", rec.itemName)
                                put("item_type", rec.itemType)
                                put("rank_type", rec.rarity.toString())
                                put("id", rec.recordId)
                            }
                        )
                    }
                }
            )
        }
    }

    private fun inferHoyoServerChannel(gameId: GameId, uid: String): ServerChannel {
        val first = uid.trim().firstOrNull() ?: return ServerChannel.CN_OFFICIAL
        return when (gameId) {
            GameId.HSR, GameId.GENSHIN -> when (first) {
                '5' -> ServerChannel.CN_BILIBILI
                '6', '7', '8', '9' -> ServerChannel.GLOBAL_OFFICIAL
                else -> ServerChannel.CN_OFFICIAL
            }
            GameId.ZZZ -> ServerChannel.CN_OFFICIAL
            else -> ServerChannel.CN_OFFICIAL
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()
}
