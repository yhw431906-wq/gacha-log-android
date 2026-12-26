package com.gachalog.app.game.hypergryph

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

data class ArknightsGachaCategory(
    val id: String,
    val name: String
)

/**
 * 《明日方舟》新版寻访记录拉取客户端（支持官服与 B服）：
 * 1. GET /user/api/inquiry/gacha/cate?uid={uid} 获取账号可用卡池分类
 * 2. GET /user/api/inquiry/gacha/history?uid={uid}&category={cateId}&size=10&gachaTs={ts}&pos={pos}
 *    基于 (gachaTs, pos) 游标分页拉取，自动识别 0-based (0..5) 与 1-based (1..6) 稀有度并归一化，
 *    支持 300~450ms 节流与按本地已有 record_id 增量早停。
 */
class ArknightsGachaClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = HypergryphPassportClient.DEFAULT_AK_BASE_URL,
    private val minDelayMs: Long = 320L,
    private val maxDelayMs: Long = 450L
) {

    /**
     * 拉取指定方舟账号（官服或 B服）所有卡池分类的寻访记录
     */
    suspend fun fetchAllRecords(
        session: ArknightsWebSession,
        incremental: Boolean = true,
        existsLocally: suspend (recordId: String) -> Boolean = { false },
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<List<GachaRecordEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val categories = fetchCategories(session).getOrElse {
                // 若 cate 接口偶发失败但会话有效，降级查询标准/中坚分类；若凭证失效会在 history 时明确报错
                DEFAULT_FALLBACK_CATEGORIES
            }.ifEmpty { DEFAULT_FALLBACK_CATEGORIES }

            val allRecords = mutableListOf<GachaRecordEntity>()
            var firstRequest = true

            for (cate in categories) {
                var cursorTs: String? = null
                var cursorPos: Int? = null
                var page = 1
                var fetchedInCate = 0

                while (true) {
                    if (!firstRequest) {
                        throttle()
                    }
                    firstRequest = false

                    val pageResp = fetchHistoryPage(
                        session = session,
                        categoryId = cate.id,
                        gachaTs = cursorTs,
                        pos = cursorPos
                    )

                    if (pageResp.items.isEmpty()) break

                    // 方舟官方 inquiry/gacha/history 接口返回的 rarity 固定为 0-based（0..5 代表 1..6★）；
                    // 仅当整页明确出现 >= 6（兼容未来改 1-based）时保留原值，否则统一 +1 归一化为 1..6★
                    val isZeroBased = pageResp.items.none { it.rawRarity >= 6 }

                    var newCountOnPage = 0
                    for (item in pageResp.items) {
                        val normalizedRarity = if (isZeroBased) item.rawRarity + 1 else item.rawRarity
                        val pulledAt = normalizeTimestampMillis(item.gachaTs)
                        val recordId = buildRecordId(item.poolId.ifBlank { cate.id }, item.gachaTs, item.pos)

                        val exists = if (incremental) existsLocally(recordId) else false
                        if (!exists) {
                            newCountOnPage++
                        }

                        val rawTypeHint = buildString {
                            append(cate.id)
                            if (item.poolId.isNotBlank()) append("_${item.poolId}")
                        }
                        val poolCategory = PoolRulesRegistry.normalizePoolCategory(
                            gameId = GameId.ARKNIGHTS,
                            rawPoolType = rawTypeHint,
                            poolName = item.poolName.ifBlank { cate.name }
                        )

                        allRecords.add(
                            GachaRecordEntity(
                                gameId = GameId.ARKNIGHTS,
                                serverChannel = session.serverChannel,
                                uid = session.uid,
                                recordId = recordId,
                                poolCategory = poolCategory,
                                rawPoolType = cate.id,
                                poolId = item.poolId.ifBlank { item.poolName },
                                poolName = item.poolName.ifBlank { cate.name },
                                itemId = item.charId,
                                itemName = item.charName,
                                itemType = "干员",
                                rarity = normalizedRarity.coerceIn(1, 6),
                                isNew = item.isNew,
                                isFree = false,
                                pulledAt = pulledAt,
                                rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, 8),
                                sortOrder = item.pos
                            )
                        )
                    }

                    fetchedInCate += pageResp.items.size
                    onProgress(
                        HypergryphSyncProgress(
                            gameId = GameId.ARKNIGHTS,
                            poolName = cate.name.ifBlank { cate.id },
                            page = page,
                            fetchedInPool = fetchedInCate,
                            totalFetched = allRecords.size
                        )
                    )

                    if (incremental && newCountOnPage == 0) break
                    if (!pageResp.hasMore) break

                    val last = pageResp.items.last()
                    if (last.gachaTs == cursorTs && last.pos == cursorPos) break
                    cursorTs = last.gachaTs
                    cursorPos = last.pos
                    page++
                }
            }
            allRecords
        }
    }

    /**
     * 查询可用卡池分类列表
     */
    suspend fun fetchCategories(session: ArknightsWebSession): Result<List<ArknightsGachaCategory>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val urlBuilder = "$baseUrl/user/api/inquiry/gacha/cate".toHttpUrl().newBuilder()
                    .addQueryParameter("uid", session.uid)
                if (session.serverChannel == com.gachalog.app.core.model.ServerChannel.CN_BILIBILI) {
                    urlBuilder.addQueryParameter("channelMasterId", "2")
                }

                val root = executeGetJson(urlBuilder.build().toString(), session)
                val code = root.int("code") ?: root.int("status") ?: -1
                if (code != 0) {
                    error("获取方舟卡池分类失败 ($code): ${root.string("msg").orEmpty()}")
                }

                val dataArr = root["data"] as? JsonArray ?: JsonArray(emptyList())
                dataArr.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    val id = obj.string("id") ?: obj.string("cateId") ?: return@mapNotNull null
                    if (id.isBlank()) return@mapNotNull null
                    ArknightsGachaCategory(
                        id = id,
                        name = obj.string("name") ?: id
                    )
                }
            }
        }

    private suspend fun fetchHistoryPage(
        session: ArknightsWebSession,
        categoryId: String,
        gachaTs: String?,
        pos: Int?
    ): RawAkHistoryPage {
        val urlBuilder = "$baseUrl/user/api/inquiry/gacha/history".toHttpUrl().newBuilder()
            .addQueryParameter("uid", session.uid)
            .addQueryParameter("category", categoryId)
            .addQueryParameter("size", PAGE_SIZE.toString())
        if (session.serverChannel == com.gachalog.app.core.model.ServerChannel.CN_BILIBILI) {
            urlBuilder.addQueryParameter("channelMasterId", "2")
        }
        if (!gachaTs.isNullOrBlank()) {
            urlBuilder.addQueryParameter("gachaTs", gachaTs)
        }
        if (pos != null) {
            urlBuilder.addQueryParameter("pos", pos.toString())
        }

        val root = executeGetJson(urlBuilder.build().toString(), session)
        val code = root.int("code") ?: root.int("status") ?: -1
        if (code == 3000 || code == 401 || code == -100) {
            error("明日方舟登录态已过期（$code），请重新登录")
        }
        if (code != 0) {
            error("拉取方舟寻访记录失败 ($code): ${root.string("msg").orEmpty()}")
        }

        val data = root["data"] as? JsonObject
        val hasMore = data?.bool("hasMore") ?: false
        val list = data?.get("list") as? JsonArray ?: JsonArray(emptyList())
        val items = list.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val charName = obj.string("charName") ?: obj.string("name") ?: return@mapNotNull null
            val tsStr = obj.string("gachaTs") ?: obj.long("gachaTs")?.toString() ?: return@mapNotNull null
            RawAkHistoryItem(
                poolId = obj.string("poolId").orEmpty(),
                poolName = obj.string("poolName").orEmpty(),
                charId = obj.string("charId").orEmpty(),
                charName = charName,
                rawRarity = obj.int("rarity") ?: 2,
                isNew = obj.bool("isNew"),
                gachaTs = tsStr,
                pos = obj.int("pos") ?: 0
            )
        }
        return RawAkHistoryPage(items = items, hasMore = hasMore)
    }

    private fun executeGetJson(url: String, session: ArknightsWebSession): JsonObject {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json")
            .header("Referer", "$baseUrl/user/home")
            .get()

        if (session.akUserCenterCookie.isNotBlank()) {
            val cookieValue = if (session.akUserCenterCookie.contains("=")) {
                session.akUserCenterCookie
            } else {
                "ak-user-center=${session.akUserCenterCookie}"
            }
            reqBuilder.header("Cookie", cookieValue)
        }
        if (session.roleToken.isNotBlank()) {
            reqBuilder.header("x-role-token", session.roleToken)
        }

        return okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("方舟寻访接口请求失败（HTTP ${resp.code}）")
            }
            val bodyStr = resp.body?.string().orEmpty()
            if (bodyStr.trimStart().startsWith("<")) {
                error("明日方舟登录态失效或被重定向，请重新登录")
            }
            json.parseToJsonElement(bodyStr).jsonObject
        }
    }

    private suspend fun throttle() {
        val waitMs = if (maxDelayMs > minDelayMs) {
            Random.nextLong(minDelayMs, maxDelayMs + 1)
        } else {
            minDelayMs
        }
        if (waitMs > 0L) delay(waitMs)
    }

    private fun normalizeTimestampMillis(rawTs: String): Long {
        val numeric = rawTs.toLongOrNull() ?: return System.currentTimeMillis()
        return if (numeric < 100_000_000_000L) numeric * 1000L else numeric
    }

    private fun buildRecordId(poolKey: String, gachaTs: String, pos: Int): String {
        val cleanPool = poolKey.replace(Regex("[^A-Za-z0-9_-]"), "").take(24)
        return if (cleanPool.isNotBlank()) {
            "ak_${cleanPool}_${gachaTs}_$pos"
        } else {
            "ak_${gachaTs}_$pos"
        }
    }

    private data class RawAkHistoryPage(
        val items: List<RawAkHistoryItem>,
        val hasMore: Boolean
    )

    private data class RawAkHistoryItem(
        val poolId: String,
        val poolName: String,
        val charId: String,
        val charName: String,
        val rawRarity: Int,
        val isNew: Boolean?,
        val gachaTs: String,
        val pos: Int
    )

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

    companion object {
        private const val PAGE_SIZE = 10
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        private val DEFAULT_FALLBACK_CATEGORIES = listOf(
            ArknightsGachaCategory("normal", "标准寻访"),
            ArknightsGachaCategory("classic", "中坚寻访")
        )
    }
}
