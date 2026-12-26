package com.gachalog.app.game.hoyo

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

data class HoyoSyncProgress(
    val poolName: String,
    val page: Int,
    val fetchedInPool: Int,
    val totalFetched: Int
)

data class HoyoFetchBatchResult(
    val discoveredUid: String,
    val timezoneOffset: Int,
    val records: List<GachaRecordEntity>
)

/**
 * 通用米哈游抽卡记录分页拉取器（支持星铁常规池 getGachaLog + 联动池 getLdGachaLog，并兼容原神/绝区零）
 * 严格控制 300~500ms 请求节流、自动退避 -110 频控，并支持按本地已有 record_id 增量早停。
 */
class HoyoGachaClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val minDelayMs: Long = 350L,
    private val maxDelayMs: Long = 480L
) {
    suspend fun fetchAllPools(
        config: HoyoGameConfig,
        apiBaseUrl: String = config.gachaApiBaseUrl,
        authKey: String,
        authKeyVer: Int = 1,
        signType: Int = 2,
        gameBiz: String = config.gameBiz,
        region: String = config.defaultRegion,
        lang: String = "zh-cn",
        serverChannel: ServerChannel = ServerChannel.CN_OFFICIAL,
        knownUid: String = "",
        incremental: Boolean = true,
        existsLocally: suspend (uid: String, recordId: String) -> Boolean = { _, _ -> false },
        onProgress: (HoyoSyncProgress) -> Unit = {}
    ): Result<HoyoFetchBatchResult> = withContext(Dispatchers.IO) {
        runCatching {
            val allRecords = mutableListOf<GachaRecordEntity>()
            var resolvedUid = knownUid
            var timezoneOffset = 8
            var firstRequest = true

            for (poolSpec in config.pools) {
                var endId = "0"
                var page = 1
                var fetchedInPool = 0

                while (true) {
                    if (!firstRequest) {
                        val waitMs = if (maxDelayMs > minDelayMs) {
                            Random.nextLong(minDelayMs, maxDelayMs + 1)
                        } else {
                            minDelayMs
                        }
                        if (waitMs > 0L) delay(waitMs)
                    }
                    firstRequest = false

                    val pageResp = fetchSinglePageWithRetry(
                        apiBaseUrl = apiBaseUrl,
                        endpointPath = poolSpec.endpointPath,
                        authKey = authKey,
                        authKeyVer = authKeyVer,
                        signType = signType,
                        gameBiz = gameBiz,
                        region = region,
                        lang = lang,
                        gachaType = poolSpec.rawGachaType,
                        page = page,
                        endId = endId
                    )

                    if (pageResp.regionTimeZone != null) {
                        timezoneOffset = pageResp.regionTimeZone
                    }

                    if (pageResp.items.isEmpty()) break

                    var newItemsOnThisPage = 0
                    for (rawItem in pageResp.items) {
                        val itemUid = rawItem.uid.ifBlank { resolvedUid }
                        if (resolvedUid.isBlank() && itemUid.isNotBlank()) {
                            resolvedUid = itemUid
                        }
                        val uidForRecord = itemUid.ifBlank { "unknown" }

                        val alreadyExists = if (incremental && uidForRecord != "unknown") {
                            existsLocally(uidForRecord, rawItem.id)
                        } else {
                            false
                        }
                        if (!alreadyExists) {
                            newItemsOnThisPage++
                        }

                        val category = PoolRulesRegistry.normalizePoolCategory(
                            gameId = config.gameId,
                            rawPoolType = rawItem.gachaType.ifBlank { poolSpec.rawGachaType }
                        )
                        val uigfType = PoolRulesRegistry.toUigfGachaType(
                            gameId = config.gameId,
                            poolCategory = category,
                            fallbackRaw = rawItem.gachaType.ifBlank { poolSpec.rawGachaType }
                        )
                        val pulledAt = TimeFormatters.parseToEpochMillis(rawItem.time, timezoneOffset)
                        val extra = buildJsonObject {
                            put("uigf_gacha_type", uigfType)
                            if (rawItem.count != "1") put("count", rawItem.count)
                            if (rawItem.lang.isNotBlank()) put("lang", rawItem.lang)
                        }

                        allRecords.add(
                            GachaRecordEntity(
                                gameId = config.gameId,
                                serverChannel = serverChannel,
                                uid = uidForRecord,
                                recordId = rawItem.id,
                                poolCategory = category,
                                rawPoolType = rawItem.gachaType.ifBlank { poolSpec.rawGachaType },
                                poolId = rawItem.gachaId,
                                poolName = poolSpec.displayName,
                                itemId = rawItem.itemId,
                                itemName = rawItem.name,
                                itemType = rawItem.itemType,
                                rarity = rawItem.rankType.toIntOrNull() ?: 3,
                                pulledAt = pulledAt,
                                rawTimeText = rawItem.time,
                                sortOrder = 0,
                                extraJson = extra.toString()
                            )
                        )
                    }

                    fetchedInPool += pageResp.items.size
                    onProgress(
                        HoyoSyncProgress(
                            poolName = poolSpec.displayName,
                            page = page,
                            fetchedInPool = fetchedInPool,
                            totalFetched = allRecords.size
                        )
                    )

                    // 增量同步模式下，若整页记录在本地都已存在，说明已追平历史，立即停止翻页
                    if (incremental && newItemsOnThisPage == 0) {
                        break
                    }

                    // 不满一页（20 条）说明已拉到官方历史末尾
                    if (pageResp.items.size < PAGE_SIZE) {
                        break
                    }

                    val lastId = pageResp.items.last().id
                    if (lastId.isBlank() || lastId == endId) break
                    endId = lastId
                    page++
                }
            }

            HoyoFetchBatchResult(
                discoveredUid = resolvedUid,
                timezoneOffset = timezoneOffset,
                records = allRecords
            )
        }
    }

    private suspend fun fetchSinglePageWithRetry(
        apiBaseUrl: String,
        endpointPath: String,
        authKey: String,
        authKeyVer: Int,
        signType: Int,
        gameBiz: String,
        region: String,
        lang: String,
        gachaType: String,
        page: Int,
        endId: String
    ): RawGachaPageResponse {
        var attempt = 0
        while (true) {
            attempt++
            val url = "$apiBaseUrl/$endpointPath".toHttpUrl().newBuilder()
                .addQueryParameter("authkey_ver", authKeyVer.toString())
                .addQueryParameter("sign_type", signType.toString())
                .addQueryParameter("auth_appid", "webview_gacha")
                .addQueryParameter("game_biz", gameBiz)
                .addQueryParameter("region", region)
                .addQueryParameter("lang", lang)
                .addQueryParameter("gacha_type", gachaType)
                .addQueryParameter("page", page.toString())
                .addQueryParameter("size", PAGE_SIZE.toString())
                .addQueryParameter("end_id", endId)
                .addQueryParameter("authkey", authKey)
                .build()

            val request = Request.Builder().url(url).get().build()
            val bodyStr = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("抽卡接口请求失败（HTTP ${resp.code}）")
                }
                resp.body?.string().orEmpty()
            }

            val root = json.parseToJsonElement(bodyStr).jsonObject
            val retcode = root.int("retcode") ?: -1
            val message = root.string("message").orEmpty()

            when {
                retcode == 0 -> {
                    val data = root["data"] as? JsonObject
                    val tz = data?.int("region_time_zone")
                    val list = data?.get("list") as? JsonArray ?: JsonArray(emptyList())
                    val items = list.mapNotNull { elem ->
                        val obj = elem as? JsonObject ?: return@mapNotNull null
                        val id = obj.string("id").orEmpty()
                        if (id.isBlank()) return@mapNotNull null
                        RawGachaItem(
                            uid = obj.string("uid").orEmpty(),
                            gachaId = obj.string("gacha_id").orEmpty(),
                            gachaType = obj.string("gacha_type").orEmpty(),
                            itemId = obj.string("item_id").orEmpty(),
                            count = obj.string("count") ?: "1",
                            time = obj.string("time").orEmpty(),
                            name = obj.string("name").orEmpty(),
                            lang = obj.string("lang").orEmpty(),
                            itemType = obj.string("item_type").orEmpty(),
                            rankType = obj.string("rank_type") ?: "3",
                            id = id
                        )
                    }
                    return RawGachaPageResponse(tz, items)
                }
                retcode == -110 && attempt <= 3 -> {
                    // 触发米哈游频控：指数退避重试
                    delay(1200L * attempt)
                }
                retcode == -101 -> {
                    error("抽卡鉴权（authkey）已过期，请重新刷新登录或粘贴最新链接")
                }
                retcode == -100 -> {
                    error("登录态无效（-100），请重新登录米游社")
                }
                else -> {
                    // 联动接口若当前无历史或返回特定空码时，若非 21/22 则抛错
                    if ((gachaType == "21" || gachaType == "22") && endpointPath == "getLdGachaLog") {
                        return RawGachaPageResponse(null, emptyList())
                    }
                    error("拉取失败 ($retcode): ${message.ifBlank { "未知错误" }}")
                }
            }
        }
    }

    private data class RawGachaPageResponse(
        val regionTimeZone: Int?,
        val items: List<RawGachaItem>
    )

    private data class RawGachaItem(
        val uid: String,
        val gachaId: String,
        val gachaType: String,
        val itemId: String,
        val count: String,
        val time: String,
        val name: String,
        val lang: String,
        val itemType: String,
        val rankType: String,
        val id: String
    )

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    companion object {
        private const val PAGE_SIZE = 20
    }
}
