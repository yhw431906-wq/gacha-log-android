package com.gachalog.app.core.metadata

import android.content.Context
import com.gachalog.app.BuildConfig
import com.gachalog.app.core.database.dao.PoolMetadataDao
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.OkHttpClient
import okhttp3.Request

@Serializable
data class RemotePoolItem(
    val poolId: String,
    val poolCategory: String,
    val poolName: String,
    val upItems: List<String> = emptyList(),
    val startTime: String = "",
    val endTime: String = ""
)

@Serializable
data class RemotePoolManifest(
    val gameId: String,
    val version: Int = 1,
    val pools: List<RemotePoolItem> = emptyList(),
    /** 可选的 itemName -> avatarUrl 补充字典（尤其适合终末地等新游快速补充头像） */
    val itemAvatars: Map<String, String> = emptyMap()
)

data class MetadataRefreshResult(
    val poolsUpdated: Int,
    val avatarsIndexed: Int,
    val errors: List<String> = emptyList()
)

/**
 * 静态元数据与头像索引热更新管理器（零自建后端）：
 * 1. 从本仓库 metadata/（经 jsDelivr CDN，失败降级 raw.githubusercontent.com / 本地 assets）拉取最新卡池名、起止日期与 UP 角色；
 * 2. 从成熟开源社区仓（StarRailRes、ArknightsGameResource）拉取最新角色/光锥/干员头像映射；
 * 3. 全部结果持久化到本地 Room pool_metadata 与 filesDir/metadata_cache，离线可用、无需发版即可随新卡池更新。
 */
class MetadataSyncManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val poolMetadataDao: PoolMetadataDao,
    private val assetResolver: ItemAssetResolver,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val repoCdnBase =
        "https://cdn.jsdelivr.net/gh/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}@main/metadata"
    private val repoRawBase =
        "https://raw.githubusercontent.com/${BuildConfig.GITHUB_OWNER}/${BuildConfig.GITHUB_REPO}/main/metadata"

    /**
     * 先加载 APK 内置的离线基线卡池元数据（首次启动离线也有效）
     */
    suspend fun ensureBundledBaselineLoaded() = withContext(Dispatchers.IO) {
        val bundledFiles = listOf("pools_hsr.json", "pools_arknights.json", "pools_endfield.json")
        for (fileName in bundledFiles) {
            runCatching {
                context.assets.open("metadata/$fileName").bufferedReader().use { it.readText() }
            }.getOrNull()?.let { text ->
                applyPoolManifest(text)
            }
        }
    }

    /**
     * 刷新全部远端卡池元数据与开源社区角色头像索引
     */
    suspend fun refreshAllFromRemote(): MetadataRefreshResult = withContext(Dispatchers.IO) {
        var poolsUpdated = 0
        val newAvatars = mutableMapOf<String, String>()
        val newPreviews = mutableMapOf<String, String>()
        val errors = mutableListOf<String>()

        // 1. 拉取仓库托管的轻量卡池清单（按游戏）
        val manifestFiles = listOf("pools_hsr.json", "pools_arknights.json", "pools_endfield.json")
        for (fileName in manifestFiles) {
            val content = fetchFirstAvailable(
                "$repoCdnBase/$fileName",
                "$repoRawBase/$fileName"
            )
            if (content != null) {
                runCatching {
                    val (poolCount, avatarMap) = applyPoolManifest(content)
                    poolsUpdated += poolCount
                    newAvatars.putAll(avatarMap)
                }.onFailure { errors.add("$fileName 解析失败: ${it.message}") }
            }
        }

        // 2. 拉取星铁角色与光锥索引（Mar-7th/StarRailRes）
        runCatching {
            val charJson = fetchFirstAvailable("${ItemAssetResolver.HSR_CDN_BASE}/index_min/cn/characters.json")
            if (charJson != null) {
                val root = json.parseToJsonElement(charJson) as? JsonObject
                root?.forEach { (id, elem) ->
                    val obj = elem as? JsonObject ?: return@forEach
                    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val iconPath = (obj["icon"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val previewPath = (obj["preview"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (iconPath.isNotBlank()) {
                        val iconUrl = "${ItemAssetResolver.HSR_CDN_BASE}/$iconPath"
                        newAvatars["${GameId.HSR.name}|$id"] = iconUrl
                        if (name.isNotBlank()) newAvatars["${GameId.HSR.name}|name|$name"] = iconUrl
                    }
                    if (previewPath.isNotBlank()) {
                        val previewUrl = "${ItemAssetResolver.HSR_CDN_BASE}/$previewPath"
                        newPreviews["${GameId.HSR.name}|$id"] = previewUrl
                        if (name.isNotBlank()) newPreviews["${GameId.HSR.name}|name|$name"] = previewUrl
                    }
                }
            }
            val lcJson = fetchFirstAvailable("${ItemAssetResolver.HSR_CDN_BASE}/index_min/cn/light_cones.json")
            if (lcJson != null) {
                val root = json.parseToJsonElement(lcJson) as? JsonObject
                root?.forEach { (id, elem) ->
                    val obj = elem as? JsonObject ?: return@forEach
                    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    val iconPath = (obj["icon"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (iconPath.isNotBlank()) {
                        val iconUrl = "${ItemAssetResolver.HSR_CDN_BASE}/$iconPath"
                        newAvatars["${GameId.HSR.name}|$id"] = iconUrl
                        if (name.isNotBlank()) newAvatars["${GameId.HSR.name}|name|$name"] = iconUrl
                    }
                }
            }
        }.onFailure { errors.add("星铁头像索引更新失败: ${it.message}") }

        // 3. 拉取明日方舟干员名称→charId 映射（Kengxxiao/ArknightsGameData + ArknightsGameResource）
        runCatching {
            val akCharTable = fetchFirstAvailable(
                "https://cdn.jsdelivr.net/gh/Kengxxiao/ArknightsGameData@master/zh_CN/gamedata/excel/character_table.json"
            )
            if (akCharTable != null) {
                val root = json.parseToJsonElement(akCharTable) as? JsonObject
                root?.forEach { (charId, elem) ->
                    if (!charId.startsWith("char_")) return@forEach
                    val obj = elem as? JsonObject ?: return@forEach
                    val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                    if (name.isNotBlank()) {
                        val avatarUrl = "${ItemAssetResolver.AK_CDN_BASE}/avatar/$charId.png"
                        newAvatars["${GameId.ARKNIGHTS.name}|$charId"] = avatarUrl
                        newAvatars["${GameId.ARKNIGHTS.name}|name|$name"] = avatarUrl
                    }
                }
            }
        }.onFailure { errors.add("明日方舟头像索引更新失败: ${it.message}") }

        if (newAvatars.isNotEmpty() || newPreviews.isNotEmpty()) {
            assetResolver.mergeAndPersist(newAvatars, newPreviews)
        }

        MetadataRefreshResult(
            poolsUpdated = poolsUpdated,
            avatarsIndexed = newAvatars.size,
            errors = errors
        )
    }

    private suspend fun applyPoolManifest(rawText: String): Pair<Int, Map<String, String>> {
        val manifest = json.decodeFromString<RemotePoolManifest>(rawText)
        val gameId = runCatching { GameId.valueOf(manifest.gameId.uppercase()) }.getOrNull()
            ?: return 0 to emptyMap()

        val entities = manifest.pools.map { item ->
            PoolMetadataEntity(
                gameId = gameId,
                poolId = item.poolId,
                poolCategory = item.poolCategory,
                poolName = item.poolName,
                upHighRarityJson = json.encodeToString(item.upItems),
                startAt = item.startTime.takeIf { it.isNotBlank() }?.let { TimeFormatters.parseToEpochMillis(it, 8) },
                endAt = item.endTime.takeIf { it.isNotBlank() }?.let { TimeFormatters.parseToEpochMillis(it, 8) }
            )
        }
        if (entities.isNotEmpty()) {
            poolMetadataDao.upsertAll(entities)
        }

        val avatarOverrides = manifest.itemAvatars.mapKeys { (key, _) ->
            "${gameId.name}|name|$key"
        }
        return entities.size to avatarOverrides
    }

    private fun fetchFirstAvailable(vararg urls: String): String? {
        for (url in urls) {
            val result = runCatching {
                val request = Request.Builder()
                    .url(url)
                    .header("User-Agent", "GachaLog-Android/${BuildConfig.VERSION_NAME}")
                    .build()
                okHttpClient.newCall(request).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                }
            }.getOrNull()
            if (!result.isNullOrBlank()) return result
        }
        return null
    }
}
