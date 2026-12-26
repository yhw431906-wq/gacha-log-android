package com.gachalog.app.game.hoyo

import com.gachalog.app.core.model.GameId
import java.net.URI
import java.net.URLDecoder

data class ParsedHoyoGachaUrl(
    val gameConfig: HoyoGameConfig,
    val apiBaseUrl: String,
    val authKey: String,
    val authKeyVer: Int,
    val signType: Int,
    val gameBiz: String,
    val region: String,
    val lang: String
)

/**
 * 米哈游抽卡记录链接（URL 兜底入口）解析器：
 * 支持直接粘贴星铁 / 原神 / 绝区零抽卡链接（甚至混在多行日志文本中），自动提取 authkey 与区服参数。
 */
object HoyoUrlParser {

    private val urlRegex = Regex("""https?://[^\s"'<>]+""")

    fun parse(rawInput: String, fallbackGame: GameId = GameId.HSR): Result<ParsedHoyoGachaUrl> = runCatching {
        val candidate = urlRegex.find(rawInput.trim())?.value
            ?: error("未在粘贴内容中找到有效的 http(s) 链接")

        // 去掉 URL fragment（如 #/log）
        val withoutFragment = candidate.substringBefore("#")
        val uri = URI(withoutFragment)
        val rawQuery = uri.rawQuery.orEmpty()
        if (rawQuery.isBlank()) {
            error("链接中缺少查询参数")
        }

        val params = mutableMapOf<String, String>()
        rawQuery.split("&").forEach { pair ->
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = pair.substring(0, idx).lowercase()
                val rawV = pair.substring(idx + 1)
                params[k] = runCatching { URLDecoder.decode(rawV, "UTF-8") }.getOrDefault(rawV)
            }
        }

        val authKey = params["authkey"].orEmpty()
        if (authKey.isBlank()) {
            error("链接中缺少 authkey 参数，请确认复制的是完整的抽卡记录链接")
        }

        val biz = params["game_biz"].orEmpty()
        val inferredConfig = when {
            biz.isNotBlank() -> HoyoGameRegistry.configForBiz(biz)
            withoutFragment.contains("hkrpg", ignoreCase = true) -> HoyoGameRegistry.hsrConfig
            withoutFragment.contains("hk4e", ignoreCase = true) -> HoyoGameRegistry.genshinConfig
            withoutFragment.contains("nap", ignoreCase = true) -> HoyoGameRegistry.zzzConfig
            else -> HoyoGameRegistry.configFor(fallbackGame)
        } ?: HoyoGameRegistry.hsrConfig

        // 如果粘贴的是标准 getGachaLog / getLdGachaLog 接口地址，保留原域名与路径前缀；否则使用国服标准端点
        val host = uri.host.orEmpty()
        val path = uri.path.orEmpty()
        val apiBaseUrl = if (
            host.isNotBlank() &&
            (path.contains("gacha_record/api", ignoreCase = true) || path.contains("gacha_info/api", ignoreCase = true))
        ) {
            val basePath = path.substringBeforeLast("/")
            "${uri.scheme ?: "https"}://$host$basePath"
        } else {
            inferredConfig.gachaApiBaseUrl
        }

        ParsedHoyoGachaUrl(
            gameConfig = inferredConfig,
            apiBaseUrl = apiBaseUrl,
            authKey = authKey,
            authKeyVer = params["authkey_ver"]?.toIntOrNull() ?: 1,
            signType = params["sign_type"]?.toIntOrNull() ?: 2,
            gameBiz = biz.ifBlank { inferredConfig.gameBiz },
            region = params["region"].orEmpty().ifBlank { inferredConfig.defaultRegion },
            lang = params["lang"].orEmpty().ifBlank { "zh-cn" }
        )
    }
}
