package com.gachalog.app.core.stats

import com.gachalog.app.core.model.GameId

/**
 * 单个卡池大类的规则配置（包含各游戏独立的保底上限与欧/平/非抽数阈值）
 */
data class PoolRule(
    val category: String,
    val displayName: String,
    val shortTabName: String,
    val highRarity: Int,
    val midRarity: Int,
    val hardPity: Int,
    val softPityStart: Int,
    /** <= luckGreatMax 标为翠绿（欧）；<= luckNormalMax 标为明黄（平）；> luckNormalMax 标为粉红/珊瑚红（非） */
    val luckGreatMax: Int,
    val luckNormalMax: Int,
    val supportsOffBannerRate: Boolean = false,
    /**
     * true 表示不同具体卡池（按 poolId / poolName 区分）的保底水位互相独立不继承
     * 例如：明日方舟限定寻访、联动寻访；终末地武库申领池
     */
    val pityResetsPerBanner: Boolean = false,
    /**
     * 当期卡池固定井/硬保底 UP 阈值（例如终末地角色池 120 抽必出当期 UP、方舟限定池 300 抽井），null 表示无
     */
    val bannerSparkLimit: Int? = null,
    val displayOrder: Int = 0
)

/**
 * 顶部三列汇总卡的列定义（各游戏自定义 3 个主栏位，严格区分不共享保底的卡池）
 */
data class OverviewColumnSpec(
    val title: String,
    val categories: List<String>
)

/**
 * 各游戏卡池分类常量、原始类型映射与常驻歪池内置名单
 */
object PoolRulesRegistry {

    // ===== 崩坏：星穹铁道 =====
    const val HSR_CHAR_EVENT = "HSR_CHAR_EVENT"
    const val HSR_LC_EVENT = "HSR_LC_EVENT"
    const val HSR_STANDARD = "HSR_STANDARD"
    const val HSR_NOVICE = "HSR_NOVICE"
    const val HSR_COLLAB_CHAR = "HSR_COLLAB_CHAR"
    const val HSR_COLLAB_LC = "HSR_COLLAB_LC"

    // ===== 明日方舟 =====
    const val AK_STANDARD = "AK_STANDARD"
    const val AK_CLASSIC = "AK_CLASSIC"
    const val AK_LIMITED = "AK_LIMITED"
    const val AK_COLLAB = "AK_COLLAB"
    const val AK_SPECIAL = "AK_SPECIAL"

    // ===== 明日方舟：终末地 =====
    const val EF_CHAR_EVENT = "EF_CHAR_EVENT"
    const val EF_CHAR_STANDARD = "EF_CHAR_STANDARD"
    const val EF_CHAR_NOVICE = "EF_CHAR_NOVICE"
    const val EF_WEAPON = "EF_WEAPON"

    // ===== 预留：原神 =====
    const val GS_CHAR_EVENT = "GS_CHAR_EVENT"
    const val GS_WEAPON_EVENT = "GS_WEAPON_EVENT"
    const val GS_STANDARD = "GS_STANDARD"
    const val GS_CHRONICLED = "GS_CHRONICLED"
    const val GS_NOVICE = "GS_NOVICE"

    // ===== 预留：绝区零 =====
    const val ZZZ_CHAR_EVENT = "ZZZ_CHAR_EVENT"
    const val ZZZ_WEAPON_EVENT = "ZZZ_WEAPON_EVENT"
    const val ZZZ_STANDARD = "ZZZ_STANDARD"
    const val ZZZ_BANGBOO = "ZZZ_BANGBOO"

    val hsrStandard5StarChars: Set<String> = setOf(
        "姬子", "瓦尔特", "布洛妮娅", "杰帕德", "克拉拉", "彦卿", "白露",
        "Himeko", "Welt", "Bronya", "Gepard", "Clara", "Yanqing", "Bailu",
        "1003", "1004", "1101", "1104", "1107", "1209", "1211"
    )

    val hsrStandard5StarLightCones: Set<String> = setOf(
        "银河铁道之夜", "以世界之名", "但战斗还未结束", "制胜的瞬间",
        "无可取代的东西", "如泥酣眠", "时节不居",
        "Night on the Milky Way", "In the Name of the World", "But the Battle Isn't Over",
        "Moment of Victory", "Something Irreplaceable", "Sleep Like the Dead", "Time Waits for No One",
        "23000", "23001", "23002", "23003", "23004", "23005", "23006"
    )

    val genshinStandard5StarChars: Set<String> = setOf(
        "琴", "迪卢克", "七七", "莫娜", "刻晴", "提纳里", "迪希雅", "梦见月瑞希",
        "Jean", "Diluc", "Qiqi", "Mona", "Keqing", "Tighnari", "Dehya", "Yumemizuki Mizuki"
    )

    val zzzStandardSChars: Set<String> = setOf(
        "猫又", "「11号」", "11号", "珂蕾妲", "冯·莱卡恩", "格莉丝", "丽娜",
        "Nekomata", "Soldier 11", "Koleda", "Lycaon", "Grace", "Rina"
    )

    private val rulesByGame: Map<GameId, List<PoolRule>> = mapOf(
        GameId.HSR to listOf(
            PoolRule(HSR_CHAR_EVENT, "角色活动跃迁", "角色池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = true, displayOrder = 0),
            PoolRule(HSR_LC_EVENT, "光锥活动跃迁", "光锥池", highRarity = 5, midRarity = 4, hardPity = 80, softPityStart = 66, luckGreatMax = 40, luckNormalMax = 65, supportsOffBannerRate = true, displayOrder = 1),
            PoolRule(HSR_COLLAB_CHAR, "联动角色跃迁", "联动角色", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = true, displayOrder = 2),
            PoolRule(HSR_COLLAB_LC, "联动光锥跃迁", "联动光锥", highRarity = 5, midRarity = 4, hardPity = 80, softPityStart = 66, luckGreatMax = 40, luckNormalMax = 65, supportsOffBannerRate = true, displayOrder = 3),
            PoolRule(HSR_STANDARD, "群星跃迁（常驻）", "常驻池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = false, displayOrder = 4),
            PoolRule(HSR_NOVICE, "始发跃迁（新手）", "新手池", highRarity = 5, midRarity = 4, hardPity = 50, softPityStart = 50, luckGreatMax = 25, luckNormalMax = 45, supportsOffBannerRate = false, displayOrder = 5)
        ),
        GameId.ARKNIGHTS to listOf(
            PoolRule(AK_LIMITED, "限定寻访", "限定池", highRarity = 6, midRarity = 5, hardPity = 99, softPityStart = 51, luckGreatMax = 30, luckNormalMax = 55, supportsOffBannerRate = true, pityResetsPerBanner = true, bannerSparkLimit = 300, displayOrder = 0),
            PoolRule(AK_STANDARD, "标准寻访", "标准池", highRarity = 6, midRarity = 5, hardPity = 99, softPityStart = 51, luckGreatMax = 30, luckNormalMax = 55, supportsOffBannerRate = true, pityResetsPerBanner = false, displayOrder = 1),
            PoolRule(AK_CLASSIC, "中坚寻访", "中坚池", highRarity = 6, midRarity = 5, hardPity = 99, softPityStart = 51, luckGreatMax = 30, luckNormalMax = 55, supportsOffBannerRate = true, pityResetsPerBanner = false, displayOrder = 2),
            PoolRule(AK_COLLAB, "联动寻访", "联动池", highRarity = 6, midRarity = 5, hardPity = 99, softPityStart = 51, luckGreatMax = 30, luckNormalMax = 55, supportsOffBannerRate = true, pityResetsPerBanner = true, bannerSparkLimit = 120, displayOrder = 3),
            PoolRule(AK_SPECIAL, "特殊/新手寻访", "特殊池", highRarity = 6, midRarity = 5, hardPity = 99, softPityStart = 51, luckGreatMax = 30, luckNormalMax = 55, supportsOffBannerRate = false, pityResetsPerBanner = true, displayOrder = 4)
        ),
        GameId.ENDFIELD to listOf(
            PoolRule(EF_CHAR_EVENT, "特许寻访", "限定角色", highRarity = 6, midRarity = 5, hardPity = 80, softPityStart = 66, luckGreatMax = 35, luckNormalMax = 60, supportsOffBannerRate = true, pityResetsPerBanner = false, bannerSparkLimit = 120, displayOrder = 0),
            PoolRule(EF_WEAPON, "武库申领", "武器池", highRarity = 6, midRarity = 5, hardPity = 40, softPityStart = 40, luckGreatMax = 20, luckNormalMax = 32, supportsOffBannerRate = true, pityResetsPerBanner = true, bannerSparkLimit = 80, displayOrder = 1),
            PoolRule(EF_CHAR_STANDARD, "基础寻访", "常驻池", highRarity = 6, midRarity = 5, hardPity = 80, softPityStart = 66, luckGreatMax = 35, luckNormalMax = 60, supportsOffBannerRate = false, pityResetsPerBanner = false, displayOrder = 2),
            PoolRule(EF_CHAR_NOVICE, "启程寻访", "新手池", highRarity = 6, midRarity = 5, hardPity = 40, softPityStart = 40, luckGreatMax = 20, luckNormalMax = 32, supportsOffBannerRate = false, pityResetsPerBanner = true, displayOrder = 3)
        ),
        GameId.GENSHIN to listOf(
            PoolRule(GS_CHAR_EVENT, "角色活动祈愿", "角色池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = true, displayOrder = 0),
            PoolRule(GS_WEAPON_EVENT, "武器活动祈愿", "武器池", highRarity = 5, midRarity = 4, hardPity = 80, softPityStart = 63, luckGreatMax = 40, luckNormalMax = 62, supportsOffBannerRate = true, displayOrder = 1),
            PoolRule(GS_CHRONICLED, "集录祈愿", "集录池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = true, displayOrder = 2),
            PoolRule(GS_STANDARD, "常驻祈愿", "常驻池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = false, displayOrder = 3),
            PoolRule(GS_NOVICE, "新手祈愿", "新手池", highRarity = 5, midRarity = 4, hardPity = 20, softPityStart = 20, luckGreatMax = 10, luckNormalMax = 18, supportsOffBannerRate = false, displayOrder = 4)
        ),
        GameId.ZZZ to listOf(
            PoolRule(ZZZ_CHAR_EVENT, "独家频段", "独家池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = true, displayOrder = 0),
            PoolRule(ZZZ_WEAPON_EVENT, "音擎频段", "音擎池", highRarity = 5, midRarity = 4, hardPity = 80, softPityStart = 65, luckGreatMax = 40, luckNormalMax = 64, supportsOffBannerRate = true, displayOrder = 1),
            PoolRule(ZZZ_STANDARD, "常驻频段", "常驻池", highRarity = 5, midRarity = 4, hardPity = 90, softPityStart = 74, luckGreatMax = 45, luckNormalMax = 73, supportsOffBannerRate = false, displayOrder = 2),
            PoolRule(ZZZ_BANGBOO, "邦布频段", "邦布池", highRarity = 5, midRarity = 4, hardPity = 80, softPityStart = 65, luckGreatMax = 40, luckNormalMax = 64, supportsOffBannerRate = false, displayOrder = 3)
        )
    )

    fun overviewColumnsFor(gameId: GameId): List<OverviewColumnSpec> = when (gameId) {
        GameId.HSR -> listOf(
            OverviewColumnSpec("角色", listOf(HSR_CHAR_EVENT, HSR_COLLAB_CHAR)),
            OverviewColumnSpec("光锥", listOf(HSR_LC_EVENT, HSR_COLLAB_LC)),
            OverviewColumnSpec("常驻", listOf(HSR_STANDARD, HSR_NOVICE))
        )
        GameId.ARKNIGHTS -> listOf(
            OverviewColumnSpec("限定", listOf(AK_LIMITED, AK_COLLAB)),
            OverviewColumnSpec("标准", listOf(AK_STANDARD)),
            OverviewColumnSpec("中坚", listOf(AK_CLASSIC, AK_SPECIAL))
        )
        GameId.ENDFIELD -> listOf(
            OverviewColumnSpec("限定", listOf(EF_CHAR_EVENT)),
            OverviewColumnSpec("基础", listOf(EF_CHAR_STANDARD, EF_CHAR_NOVICE)),
            OverviewColumnSpec("武器", listOf(EF_WEAPON))
        )
        GameId.GENSHIN -> listOf(
            OverviewColumnSpec("角色", listOf(GS_CHAR_EVENT, GS_CHRONICLED)),
            OverviewColumnSpec("武器", listOf(GS_WEAPON_EVENT)),
            OverviewColumnSpec("常驻", listOf(GS_STANDARD, GS_NOVICE))
        )
        GameId.ZZZ -> listOf(
            OverviewColumnSpec("独家", listOf(ZZZ_CHAR_EVENT)),
            OverviewColumnSpec("音擎", listOf(ZZZ_WEAPON_EVENT)),
            OverviewColumnSpec("常驻", listOf(ZZZ_STANDARD, ZZZ_BANGBOO))
        )
    }

    fun rulesFor(gameId: GameId): List<PoolRule> = rulesByGame[gameId].orEmpty()

    fun ruleFor(gameId: GameId, poolCategory: String): PoolRule {
        return rulesFor(gameId).firstOrNull { it.category == poolCategory }
            ?: PoolRule(
                category = poolCategory,
                displayName = poolCategory,
                shortTabName = poolCategory,
                highRarity = gameId.maxRarity,
                midRarity = gameId.maxRarity - 1,
                hardPity = if (gameId.maxRarity == 6) 80 else 90,
                softPityStart = if (gameId.maxRarity == 6) 51 else 74,
                luckGreatMax = 35,
                luckNormalMax = 65,
                displayOrder = 99
            )
    }

    fun normalizePoolCategory(
        gameId: GameId,
        rawPoolType: String,
        poolName: String = ""
    ): String {
        val raw = rawPoolType.trim()
        val name = poolName.trim()
        return when (gameId) {
            GameId.HSR -> when (raw) {
                "11", HSR_CHAR_EVENT -> HSR_CHAR_EVENT
                "12", HSR_LC_EVENT -> HSR_LC_EVENT
                "21", HSR_COLLAB_CHAR -> HSR_COLLAB_CHAR
                "22", HSR_COLLAB_LC -> HSR_COLLAB_LC
                "1", HSR_STANDARD -> HSR_STANDARD
                "2", HSR_NOVICE -> HSR_NOVICE
                else -> when {
                    name.contains("光锥") -> HSR_LC_EVENT
                    name.contains("常驻") || name.contains("群星") -> HSR_STANDARD
                    name.contains("新手") || name.contains("始发") -> HSR_NOVICE
                    else -> HSR_CHAR_EVENT
                }
            }
            GameId.ARKNIGHTS -> {
                val lowerRaw = raw.lowercase()
                when {
                    raw == AK_LIMITED || lowerRaw.contains("limited") || lowerRaw.contains("fes") ||
                        name.contains("限定") || name.contains("庆典") || name.contains("春节") ||
                        name.contains("夏日") || name.contains("地生五金") || name.contains("岁") -> AK_LIMITED
                    raw == AK_COLLAB || lowerRaw.contains("collab") || lowerRaw.contains("linkage") ||
                        name.contains("联动") || name.contains("彩虹六号") || name.contains("怪猎") ||
                        name.contains("迷宫饭") || name.contains("母鸡卡") -> AK_COLLAB
                    raw == AK_CLASSIC || lowerRaw.contains("classic") || lowerRaw.contains("kernel") ||
                        name.contains("中坚") -> AK_CLASSIC
                    raw == AK_SPECIAL || lowerRaw.contains("newbie") || lowerRaw.contains("boot") ||
                        name.contains("新手") || name.contains("定向") || name.contains("联合行动") -> AK_SPECIAL
                    else -> AK_STANDARD
                }
            }
            GameId.ENDFIELD -> {
                val lowerRaw = raw.lowercase()
                when {
                    raw == EF_WEAPON || lowerRaw.contains("weapon") || lowerRaw.contains("arsenal") ||
                        name.contains("武库") || name.contains("武器") -> EF_WEAPON
                    raw == EF_CHAR_NOVICE || lowerRaw.contains("beginner") || lowerRaw.contains("novice") ||
                        name.contains("启程") || name.contains("新手") -> EF_CHAR_NOVICE
                    raw == EF_CHAR_STANDARD || lowerRaw.contains("standard") ||
                        name.contains("基础") || name.contains("常驻") -> EF_CHAR_STANDARD
                    else -> EF_CHAR_EVENT
                }
            }
            GameId.GENSHIN -> when (raw) {
                "301", "400", GS_CHAR_EVENT -> GS_CHAR_EVENT
                "302", GS_WEAPON_EVENT -> GS_WEAPON_EVENT
                "500", GS_CHRONICLED -> GS_CHRONICLED
                "200", GS_STANDARD -> GS_STANDARD
                "100", GS_NOVICE -> GS_NOVICE
                else -> GS_CHAR_EVENT
            }
            GameId.ZZZ -> when (raw) {
                "2", ZZZ_CHAR_EVENT -> ZZZ_CHAR_EVENT
                "3", ZZZ_WEAPON_EVENT -> ZZZ_WEAPON_EVENT
                "5", ZZZ_BANGBOO -> ZZZ_BANGBOO
                "1", ZZZ_STANDARD -> ZZZ_STANDARD
                else -> ZZZ_CHAR_EVENT
            }
        }
    }

    fun toUigfGachaType(gameId: GameId, poolCategory: String, fallbackRaw: String): String {
        return when (gameId) {
            GameId.HSR -> when (poolCategory) {
                HSR_CHAR_EVENT -> "11"
                HSR_LC_EVENT -> "12"
                HSR_STANDARD -> "1"
                HSR_NOVICE -> "2"
                HSR_COLLAB_CHAR -> "21"
                HSR_COLLAB_LC -> "22"
                else -> fallbackRaw.ifBlank { "11" }
            }
            GameId.GENSHIN -> when (poolCategory) {
                GS_CHAR_EVENT -> "301"
                GS_WEAPON_EVENT -> "302"
                GS_STANDARD -> "200"
                GS_CHRONICLED -> "500"
                GS_NOVICE -> "100"
                else -> fallbackRaw.ifBlank { "301" }
            }
            GameId.ZZZ -> when (poolCategory) {
                ZZZ_CHAR_EVENT -> "2"
                ZZZ_WEAPON_EVENT -> "3"
                ZZZ_STANDARD -> "1"
                ZZZ_BANGBOO -> "5"
                else -> fallbackRaw.ifBlank { "2" }
            }
            else -> fallbackRaw
        }
    }
}
