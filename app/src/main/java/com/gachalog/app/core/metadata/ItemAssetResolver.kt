package com.gachalog.app.core.metadata

import android.content.Context
import com.gachalog.app.core.model.GameId
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class CachedAssetIndex(
    /** key = "${gameId.name}|${itemId}" 或 "${gameId.name}|name|${itemName}" -> 完整头像 URL */
    val avatarUrls: Map<String, String> = emptyMap(),
    /** key = "${gameId.name}|${itemId}" 或 "${gameId.name}|name|${itemName}" -> 卡池横幅/立绘预览 URL */
    val previewUrls: Map<String, String> = emptyMap(),
    val updatedAt: Long = 0L
)

/**
 * 角色/干员/光锥/武器头像与横幅立绘 URL 解析器：
 * 1. 优先读取本地持久化的热更新索引（来自开源社区 CDN 与仓库 metadata）；
 * 2. 对星铁等拥有稳定官方 item_id 规则的游戏，即使离线未同步也能直接推导 jsDelivr CDN 地址；
 * 3. 配合 Coil 磁盘缓存实现一次加载、离线秒开；未命中时 UI 自动降级为星级圆章。
 */
class ItemAssetResolver(
    context: Context,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
) {
    private val cacheFile = File(context.applicationContext.filesDir, "metadata_cache/asset_index.json")

    private val _index = MutableStateFlow(loadFromDisk())
    val index: StateFlow<CachedAssetIndex> = _index.asStateFlow()

    fun resolveAvatarUrl(
        gameId: GameId,
        itemId: String = "",
        itemName: String = "",
        itemType: String = ""
    ): String? {
        val current = _index.value
        val trimmedId = itemId.trim()
        val trimmedName = itemName.trim()

        if (trimmedId.isNotEmpty()) {
            current.avatarUrls["${gameId.name}|$trimmedId"]?.let { return it }
        }
        if (trimmedName.isNotEmpty()) {
            current.avatarUrls["${gameId.name}|name|$trimmedName"]?.let { return it }
        }

        // 零配置兜底推导：星铁 item_id 规则非常稳定（4 位数字为角色，5 位 2xxxx 为光锥）
        if (gameId == GameId.HSR && trimmedId.all { it.isDigit() } && trimmedId.isNotEmpty()) {
            return when {
                trimmedId.length == 4 || itemType.contains("角色") || itemType.equals("Character", true) ->
                    "$HSR_CDN_BASE/icon/character/$trimmedId.png"
                trimmedId.startsWith("2") || itemType.contains("光锥") || itemType.contains("Light Cone", true) ->
                    "$HSR_CDN_BASE/icon/light_cone/$trimmedId.png"
                else -> null
            }
        }

        // 明日方舟官方 char_xxx ID 直接映射开源社区头像仓
        if (gameId == GameId.ARKNIGHTS && trimmedId.startsWith("char_")) {
            return "$AK_CDN_BASE/avatar/$trimmedId.png"
        }

        return null
    }

    fun resolveBannerPreviewUrl(
        gameId: GameId,
        itemId: String = "",
        itemName: String = "",
        itemType: String = ""
    ): String? {
        val current = _index.value
        val trimmedId = itemId.trim()
        val trimmedName = itemName.trim()

        if (trimmedId.isNotEmpty()) {
            current.previewUrls["${gameId.name}|$trimmedId"]?.let { return it }
        }
        if (trimmedName.isNotEmpty()) {
            current.previewUrls["${gameId.name}|name|$trimmedName"]?.let { return it }
        }

        if (gameId == GameId.HSR && trimmedId.length == 4 && trimmedId.all { it.isDigit() }) {
            return "$HSR_CDN_BASE/image/character_preview/$trimmedId.png"
        }

        // 无专属横幅图时直接复用来电头像作为渐变底图
        return resolveAvatarUrl(gameId, trimmedId, trimmedName, itemType)
    }

    fun mergeAndPersist(
        newAvatars: Map<String, String>,
        newPreviews: Map<String, String> = emptyMap()
    ) {
        val merged = CachedAssetIndex(
            avatarUrls = _index.value.avatarUrls + newAvatars,
            previewUrls = _index.value.previewUrls + newPreviews,
            updatedAt = System.currentTimeMillis()
        )
        _index.value = merged
        runCatching {
            cacheFile.parentFile?.mkdirs()
            cacheFile.writeText(json.encodeToString(merged))
        }
    }

    private fun loadFromDisk(): CachedAssetIndex {
        if (!cacheFile.exists()) return CachedAssetIndex()
        return runCatching {
            json.decodeFromString<CachedAssetIndex>(cacheFile.readText())
        }.getOrDefault(CachedAssetIndex())
    }

    companion object {
        const val HSR_CDN_BASE = "https://cdn.jsdelivr.net/gh/Mar-7th/StarRailRes@master"
        const val AK_CDN_BASE = "https://cdn.jsdelivr.net/gh/yuanyan3060/ArknightsGameResource@main"
        const val ENDFIELD_ICONS_CDN_BASE = "https://cdn.jsdelivr.net/gh/Yue-plus/endfield_icons@main"
    }
}
