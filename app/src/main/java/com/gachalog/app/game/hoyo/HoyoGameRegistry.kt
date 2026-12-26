package com.gachalog.app.game.hoyo

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.stats.PoolRulesRegistry

/**
 * 米哈游单卡池拉取端点描述
 */
data class HoyoPoolFetchSpec(
    val rawGachaType: String,
    val poolCategory: String,
    val displayName: String,
    /** 星铁常规池走 getGachaLog，联动池（21/22）走 getLdGachaLog */
    val endpointPath: String = "getGachaLog"
)

/**
 * 单个米哈游游戏的拉取配置（星铁 v0.1 启用；原神 & 绝区零已完整预留注册位）
 */
data class HoyoGameConfig(
    val gameId: GameId,
    val gameBiz: String,
    val defaultRegion: String,
    val qrAppId: String,
    val gachaApiBaseUrl: String,
    val pools: List<HoyoPoolFetchSpec>
)

object HoyoGameRegistry {

    val hsrConfig = HoyoGameConfig(
        gameId = GameId.HSR,
        gameBiz = "hkrpg_cn",
        defaultRegion = "prod_gf_cn",
        qrAppId = "8",
        gachaApiBaseUrl = "https://public-operation-hkrpg.mihoyo.com/common/gacha_record/api",
        pools = listOf(
            HoyoPoolFetchSpec("11", PoolRulesRegistry.HSR_CHAR_EVENT, "角色活动跃迁", "getGachaLog"),
            HoyoPoolFetchSpec("12", PoolRulesRegistry.HSR_LC_EVENT, "光锥活动跃迁", "getGachaLog"),
            HoyoPoolFetchSpec("21", PoolRulesRegistry.HSR_COLLAB_CHAR, "联动角色跃迁", "getLdGachaLog"),
            HoyoPoolFetchSpec("22", PoolRulesRegistry.HSR_COLLAB_LC, "联动光锥跃迁", "getLdGachaLog"),
            HoyoPoolFetchSpec("1", PoolRulesRegistry.HSR_STANDARD, "群星跃迁（常驻）", "getGachaLog"),
            HoyoPoolFetchSpec("2", PoolRulesRegistry.HSR_NOVICE, "始发跃迁（新手）", "getGachaLog")
        )
    )

    // 预留：《原神》国服扩展位
    val genshinConfig = HoyoGameConfig(
        gameId = GameId.GENSHIN,
        gameBiz = "hk4e_cn",
        defaultRegion = "cn_gf01",
        qrAppId = "4",
        gachaApiBaseUrl = "https://public-operation-hk4e.mihoyo.com/gacha_info/api",
        pools = listOf(
            HoyoPoolFetchSpec("301", PoolRulesRegistry.GS_CHAR_EVENT, "角色活动祈愿", "getGachaLog"),
            HoyoPoolFetchSpec("302", PoolRulesRegistry.GS_WEAPON_EVENT, "武器活动祈愿", "getGachaLog"),
            HoyoPoolFetchSpec("500", PoolRulesRegistry.GS_CHRONICLED, "集录祈愿", "getGachaLog"),
            HoyoPoolFetchSpec("200", PoolRulesRegistry.GS_STANDARD, "常驻祈愿", "getGachaLog"),
            HoyoPoolFetchSpec("100", PoolRulesRegistry.GS_NOVICE, "新手祈愿", "getGachaLog")
        )
    )

    // 预留：《绝区零》国服扩展位
    val zzzConfig = HoyoGameConfig(
        gameId = GameId.ZZZ,
        gameBiz = "nap_cn",
        defaultRegion = "prod_gf_cn",
        qrAppId = "12",
        gachaApiBaseUrl = "https://public-operation-nap.mihoyo.com/common/gacha_record/api",
        pools = listOf(
            HoyoPoolFetchSpec("2", PoolRulesRegistry.ZZZ_CHAR_EVENT, "独家频段", "getGachaLog"),
            HoyoPoolFetchSpec("3", PoolRulesRegistry.ZZZ_WEAPON_EVENT, "音擎频段", "getGachaLog"),
            HoyoPoolFetchSpec("1", PoolRulesRegistry.ZZZ_STANDARD, "常驻频段", "getGachaLog"),
            HoyoPoolFetchSpec("5", PoolRulesRegistry.ZZZ_BANGBOO, "邦布频段", "getGachaLog")
        )
    )

    private val configsByGame: Map<GameId, HoyoGameConfig> = mapOf(
        GameId.HSR to hsrConfig,
        GameId.GENSHIN to genshinConfig,
        GameId.ZZZ to zzzConfig
    )

    private val configsByBiz: Map<String, HoyoGameConfig> = configsByGame.values.associateBy { it.gameBiz }

    fun configFor(gameId: GameId): HoyoGameConfig? = configsByGame[gameId]

    fun configForBiz(gameBiz: String): HoyoGameConfig? {
        val normalized = gameBiz.trim().lowercase()
        configsByBiz[normalized]?.let { return it }
        return when {
            normalized.startsWith("hkrpg") -> hsrConfig
            normalized.startsWith("hk4e") -> genshinConfig
            normalized.startsWith("nap") -> zzzConfig
            else -> null
        }
    }
}
