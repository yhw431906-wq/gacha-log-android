package com.gachalog.app.game.hypergryph

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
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
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.random.Random

data class ParsedEndfieldUrl(
    val apiBaseUrl: String,
    val u8Token: String,
    val serverId: String,
    val lang: String
)

/**
 * 终末地抽卡记录网页链接兜底解析器（支持粘贴 ef-webview.hypergryph.com / gryphline 链接）
 */
object EndfieldUrlParser {
    private val URL_REGEX = Regex("https?://[^\\s\"'<>]+")

    fun parse(rawInput: String): Result<ParsedEndfieldUrl> = runCatching {
        val candidate = URL_REGEX.find(rawInput.trim())?.value
            ?: error("未找到有效的终末地抽卡记录链接")
        val httpUrl = candidate.toHttpUrlOrNull()
            ?: error("链接格式无效，请完整复制抽卡记录 URL")

        val token = httpUrl.queryParameter("token")
            ?: httpUrl.queryParameter("u8_token")
            ?: error("链接中缺少 token / u8_token 参数")
        val serverId = httpUrl.queryParameter("server_id")
            ?: httpUrl.queryParameter("server")
            ?: "1"
        val lang = httpUrl.queryParameter("lang") ?: "zh-cn"
        val host = httpUrl.host.lowercase()
        val apiBase = if (host.contains("gryphline")) {
            "https://ef-webview.gryphline.com"
        } else {
            EndfieldGachaClient.DEFAULT_EF_BASE_URL
        }

        ParsedEndfieldUrl(
            apiBaseUrl = apiBase,
            u8Token = token,
            serverId = serverId,
            lang = lang
        )
    }
}

/**
 * 《明日方舟：终末地》官服抽卡记录拉取客户端：
 * - 角色寻访：先查询 /api/record/char/meta（回退内置全枚举），再按 seq_id 游标分页拉取 /api/record/char，
 *   精准保留 isFree（30 抽加急免费十连不计保底）与 poolId/poolName；
 * - 武器寻访（武库申领）：先查询 /api/record/weapon/pool 获取有记录的武器池 pool_id，
 *   再按 seq_id 游标分页拉取 /api/record/weapon。
 */
class EndfieldGachaClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val baseUrl: String = DEFAULT_EF_BASE_URL,
    private val minDelayMs: Long = 320L,
    private val maxDelayMs: Long = 450L
) {

    suspend fun fetchAllRecords(
        uid: String,
        u8Token: String,
        serverId: String = "1",
        serverChannel: ServerChannel = ServerChannel.CN_OFFICIAL,
        apiBaseUrl: String = baseUrl,
        lang: String = "zh-cn",
        incremental: Boolean = true,
        existsLocally: suspend (recordId: String) -> Boolean = { false },
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<List<GachaRecordEntity>> = withContext(Dispatchers.IO) {
        runCatching {
            val allRecords = mutableListOf<GachaRecordEntity>()
            var firstRequest = true

            // 1. 拉取角色池（优先用 meta 动态发现，并合并内置枚举确保不漏庆典/复刻池）
            val discoveredCharTypes = fetchCharPoolTypes(apiBaseUrl, u8Token, serverId, lang)
            val charPoolTypes = (discoveredCharTypes + DEFAULT_CHAR_POOL_TYPES)
                .distinctBy { it.first }

            for ((poolType, poolLabel) in charPoolTypes) {
                var cursorSeqId: String? = null
                var page = 1
                var fetchedInPool = 0

                while (true) {
                    if (!firstRequest) throttle()
                    firstRequest = false

                    val pageResp = fetchCharPage(
                        apiBaseUrl = apiBaseUrl,
                        u8Token = u8Token,
                        serverId = serverId,
                        lang = lang,
                        poolType = poolType,
                        seqId = cursorSeqId
                    )

                    if (pageResp.items.isEmpty()) break

                    var newCountOnPage = 0
                    for (item in pageResp.items) {
                        val recordId = "ef_char_${item.seqId}"
                        val exists = if (incremental) existsLocally(recordId) else false
                        if (!exists) newCountOnPage++

                        val pulledAt = normalizeTimestampMillis(item.gachaTs)
                        val category = PoolRulesRegistry.normalizePoolCategory(
                            gameId = GameId.ENDFIELD,
                            rawPoolType = poolType,
                            poolName = item.poolName
                        )

                        allRecords.add(
                            GachaRecordEntity(
                                gameId = GameId.ENDFIELD,
                                serverChannel = serverChannel,
                                uid = uid,
                                recordId = recordId,
                                poolCategory = category,
                                rawPoolType = poolType,
                                poolId = item.poolId.ifBlank { item.poolName },
                                poolName = item.poolName.ifBlank { poolLabel },
                                itemId = item.itemId,
                                itemName = item.itemName,
                                itemType = "干员",
                                rarity = item.rarity.coerceIn(1, 6),
                                isNew = item.isNew,
                                isFree = item.isFree,
                                pulledAt = pulledAt,
                                rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, 8),
                                sortOrder = item.seqId.toIntOrNull() ?: 0
                            )
                        )
                    }

                    fetchedInPool += pageResp.items.size
                    onProgress(
                        HypergryphSyncProgress(
                            gameId = GameId.ENDFIELD,
                            poolName = poolLabel,
                            page = page,
                            fetchedInPool = fetchedInPool,
                            totalFetched = allRecords.size
                        )
                    )

                    if (incremental && newCountOnPage == 0) break
                    if (!pageResp.hasMore) break

                    val nextSeq = pageResp.items.last().seqId
                    if (nextSeq.isBlank() || nextSeq == cursorSeqId) break
                    cursorSeqId = nextSeq
                    page++
                }
            }

            // 2. 拉取武器池（武库申领）
            val weaponPools = fetchWeaponPools(apiBaseUrl, u8Token, serverId, lang)
            val weaponQueries: List<Pair<String?, String>> = if (weaponPools.isNotEmpty()) {
                weaponPools.map { it.first to it.second }
            } else {
                listOf(null to "武库申领")
            }

            for ((weaponPoolId, weaponPoolName) in weaponQueries) {
                var cursorSeqId: String? = null
                var page = 1
                var fetchedInPool = 0

                while (true) {
                    if (!firstRequest) throttle()
                    firstRequest = false

                    val pageResp = fetchWeaponPage(
                        apiBaseUrl = apiBaseUrl,
                        u8Token = u8Token,
                        serverId = serverId,
                        lang = lang,
                        poolId = weaponPoolId,
                        seqId = cursorSeqId
                    )

                    if (pageResp.items.isEmpty()) break

                    var newCountOnPage = 0
                    for (item in pageResp.items) {
                        val recordId = "ef_weapon_${item.seqId}"
                        val exists = if (incremental) existsLocally(recordId) else false
                        if (!exists) newCountOnPage++

                        val pulledAt = normalizeTimestampMillis(item.gachaTs)
                        allRecords.add(
                            GachaRecordEntity(
                                gameId = GameId.ENDFIELD,
                                serverChannel = serverChannel,
                                uid = uid,
                                recordId = recordId,
                                poolCategory = PoolRulesRegistry.EF_WEAPON,
                                rawPoolType = "weapon",
                                poolId = item.poolId.ifBlank { weaponPoolId.orEmpty() },
                                poolName = item.poolName.ifBlank { weaponPoolName },
                                itemId = item.itemId,
                                itemName = item.itemName,
                                itemType = "武器",
                                rarity = item.rarity.coerceIn(1, 6),
                                isNew = item.isNew,
                                isFree = item.isFree,
                                pulledAt = pulledAt,
                                rawTimeText = TimeFormatters.formatEpochMillis(pulledAt, 8),
                                sortOrder = item.seqId.toIntOrNull() ?: 0
                            )
                        )
                    }

                    fetchedInPool += pageResp.items.size
                    onProgress(
                        HypergryphSyncProgress(
                            gameId = GameId.ENDFIELD,
                            poolName = weaponPoolName,
                            page = page,
                            fetchedInPool = fetchedInPool,
                            totalFetched = allRecords.size
                        )
                    )

                    if (incremental && newCountOnPage == 0) break
                    if (!pageResp.hasMore) break

                    val nextSeq = pageResp.items.last().seqId
                    if (nextSeq.isBlank() || nextSeq == cursorSeqId) break
                    cursorSeqId = nextSeq
                    page++
                }
            }

            allRecords
        }
    }

    private fun fetchCharPoolTypes(
        apiBaseUrl: String,
        u8Token: String,
        serverId: String,
        lang: String
    ): List<Pair<String, String>> {
        return runCatching {
            val url = "$apiBaseUrl/api/record/char/meta".toHttpUrl().newBuilder()
                .addQueryParameter("lang", lang)
                .addQueryParameter("token", u8Token)
                .addQueryParameter("server_id", serverId)
                .build()
            val root = executeGetJson(url.toString())
            val code = root.int("code") ?: -1
            if (code != 0) return@runCatching emptyList()

            val data = root["data"]
            val list = when (data) {
                is JsonArray -> data
                is JsonObject -> (data["list"] ?: data["poolTypes"] ?: data["pools"]) as? JsonArray
                else -> null
            } ?: return@runCatching emptyList()

            list.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val type = obj.string("poolType") ?: obj.string("pool_type") ?: obj.string("type")
                    ?: return@mapNotNull null
                val name = obj.string("poolName") ?: obj.string("name") ?: labelForCharPoolType(type)
                type to name
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchWeaponPools(
        apiBaseUrl: String,
        u8Token: String,
        serverId: String,
        lang: String
    ): List<Pair<String, String>> {
        return runCatching {
            val url = "$apiBaseUrl/api/record/weapon/pool".toHttpUrl().newBuilder()
                .addQueryParameter("lang", lang)
                .addQueryParameter("token", u8Token)
                .addQueryParameter("server_id", serverId)
                .build()
            val root = executeGetJson(url.toString())
            val code = root.int("code") ?: -1
            if (code != 0) return@runCatching emptyList()

            val data = root["data"]
            val list = when (data) {
                is JsonArray -> data
                is JsonObject -> (data["list"] ?: data["pools"]) as? JsonArray
                else -> null
            } ?: return@runCatching emptyList()

            list.mapNotNull { elem ->
                val obj = elem as? JsonObject ?: return@mapNotNull null
                val id = obj.string("poolId") ?: obj.string("pool_id") ?: return@mapNotNull null
                val name = obj.string("poolName") ?: obj.string("pool_name") ?: "武库申领"
                id to name
            }
        }.getOrDefault(emptyList())
    }

    private fun fetchCharPage(
        apiBaseUrl: String,
        u8Token: String,
        serverId: String,
        lang: String,
        poolType: String,
        seqId: String?
    ): RawEfPage {
        val urlBuilder = "$apiBaseUrl/api/record/char".toHttpUrl().newBuilder()
            .addQueryParameter("lang", lang)
            .addQueryParameter("pool_type", poolType)
            .addQueryParameter("token", u8Token)
            .addQueryParameter("server_id", serverId)
        if (!seqId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("seq_id", seqId)
        }

        val root = executeGetJson(urlBuilder.build().toString())
        val code = root.int("code") ?: -1
        if (code == 401 || code == 10001 || code == 10002) {
            error("终末地 u8_token 鉴权失效（$code），请重新刷新登录")
        }
        if (code != 0) {
            // 部分未开放的卡池枚举（如复刻/庆典尚未开启）返回空列表而非阻断整个同步
            if (poolType.contains("Rerun", ignoreCase = true) || poolType.contains("Festival", ignoreCase = true)) {
                return RawEfPage(emptyList(), false)
            }
            error("拉取终末地角色记录失败 ($code): ${root.string("msg").orEmpty()}")
        }

        return parseEfPage(root, isWeapon = false)
    }

    private fun fetchWeaponPage(
        apiBaseUrl: String,
        u8Token: String,
        serverId: String,
        lang: String,
        poolId: String?,
        seqId: String?
    ): RawEfPage {
        val urlBuilder = "$apiBaseUrl/api/record/weapon".toHttpUrl().newBuilder()
            .addQueryParameter("lang", lang)
            .addQueryParameter("token", u8Token)
            .addQueryParameter("server_id", serverId)
        if (!poolId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("pool_id", poolId)
        }
        if (!seqId.isNullOrBlank()) {
            urlBuilder.addQueryParameter("seq_id", seqId)
        }

        val root = executeGetJson(urlBuilder.build().toString())
        val code = root.int("code") ?: -1
        if (code == 401 || code == 10001 || code == 10002) {
            error("终末地武器记录鉴权失效（$code），请重新刷新登录")
        }
        if (code != 0) {
            return RawEfPage(emptyList(), false)
        }

        return parseEfPage(root, isWeapon = true)
    }

    private fun parseEfPage(root: JsonObject, isWeapon: Boolean): RawEfPage {
        val data = root["data"] as? JsonObject
        val hasMore = data?.bool("hasMore") ?: false
        val list = data?.get("list") as? JsonArray ?: JsonArray(emptyList())

        val items = list.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val seqId = obj.string("seqId") ?: obj.string("seq_id") ?: return@mapNotNull null
            val itemName = if (isWeapon) {
                obj.string("weaponName") ?: obj.string("name")
            } else {
                obj.string("charName") ?: obj.string("name")
            } ?: return@mapNotNull null

            val itemId = if (isWeapon) {
                obj.string("weaponId").orEmpty()
            } else {
                obj.string("charId").orEmpty()
            }

            RawEfItem(
                seqId = seqId,
                poolId = obj.string("poolId") ?: obj.string("pool_id") ?: "",
                poolName = obj.string("poolName") ?: obj.string("pool_name") ?: "",
                itemId = itemId,
                itemName = itemName,
                rarity = obj.int("rarity") ?: 4,
                isFree = obj.bool("isFree") ?: obj.bool("is_free") ?: false,
                isNew = obj.bool("isNew") ?: obj.bool("is_new"),
                gachaTs = obj.string("gachaTs") ?: obj.long("gachaTs")?.toString() ?: ""
            )
        }

        return RawEfPage(items = items, hasMore = hasMore)
    }

    private fun executeGetJson(url: String): JsonObject {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        return okHttpClient.newCall(request).execute().use { resp ->
            if (!resp.isSuccessful) {
                error("终末地抽卡接口请求失败（HTTP ${resp.code}）")
            }
            val bodyStr = resp.body?.string().orEmpty()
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

    private fun labelForCharPoolType(type: String): String = when {
        type.contains("Special", ignoreCase = true) -> "特许寻访"
        type.contains("Festival", ignoreCase = true) -> "庆典寻访"
        type.contains("Rerun", ignoreCase = true) -> "复刻寻访"
        type.contains("Standard", ignoreCase = true) -> "基础寻访"
        type.contains("Beginner", ignoreCase = true) -> "启程寻访"
        else -> "角色寻访"
    }

    private data class RawEfPage(
        val items: List<RawEfItem>,
        val hasMore: Boolean
    )

    private data class RawEfItem(
        val seqId: String,
        val poolId: String,
        val poolName: String,
        val itemId: String,
        val itemName: String,
        val rarity: Int,
        val isFree: Boolean,
        val isNew: Boolean?,
        val gachaTs: String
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
        const val DEFAULT_EF_BASE_URL = "https://ef-webview.hypergryph.com"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

        val DEFAULT_CHAR_POOL_TYPES = listOf(
            "E_CharacterGachaPoolType_Special" to "特许寻访",
            "E_CharacterGachaPoolType_Rerun" to "复刻寻访",
            "E_CharacterGachaPoolType_Standard" to "基础寻访",
            "E_CharacterGachaPoolType_Beginner" to "启程寻访"
        )
    }
}
