package com.gachalog.app.core.stats

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId

enum class DropOutcome(val label: String) {
    UP("UP"),
    GUARANTEED_UP("大保底"),
    OFF_BANNER("歪"),
    STANDARD("常驻"),
    UNKNOWN("出金")
}

enum class LuckLevel {
    GREAT,
    NORMAL,
    HARD
}

enum class AchievementTone {
    GREEN,
    PINK,
    AMBER,
    BLUE
}

/**
 * 顶部综合欧气评级（参考小黑盒「欧皇附体 / 中规中矩 / 非入骨髓」横幅）
 */
data class AccountLuckRating(
    val title: String,
    val subtitle: String,
    val tone: AchievementTone
)

/**
 * 顶部趣味成就/特征标签（如：十连双金 x3、小保底连胜 x4、不歪率 60%）
 */
data class AccountAchievementTag(
    val text: String,
    val tone: AchievementTone
)

/**
 * 单次出金期间顺带抽到的次高星物品（星铁 4★ / 方舟与终末地 5★），用于展示在出金抽数条下方的小头像排
 */
data class CompanionItem(
    val itemId: String,
    val itemName: String,
    val rarity: Int,
    val itemType: String
)

/**
 * 单次出金（6★ / 5★）历史条目
 */
data class HighRarityDrop(
    val record: GachaRecordEntity,
    val pullsSpent: Int,
    /** 若为跨池继承保底且本金部分垫抽来自上一个同类型池，标注“已垫 N 抽” */
    val carriedPityFromPrevBanner: Int = 0,
    val outcome: DropOutcome,
    val luckLevel: LuckLevel,
    val isGuaranteed: Boolean = false,
    val isFreeDrop: Boolean = false,
    val companionMidRarityItems: List<CompanionItem> = emptyList()
)

/**
 * 免费十连/赠送抽独立区块（如终末地 30 抽加急招募免费十连，不计保底）
 */
data class FreePullBlock(
    val pullCount: Int,
    val drops: List<HighRarityDrop>,
    val companionItems: List<CompanionItem>
)

/**
 * 按具体历史卡池分组的时间线卡片（对应小黑盒每期卡池一张卡片）
 */
data class BannerTimelineSection(
    val bannerKey: String,
    val poolId: String,
    val bannerName: String,
    val dateRangeText: String,
    val featuredItemName: String? = null,
    val featuredItemId: String? = null,
    val totalPulls: Int,
    val countedPulls: Int,
    val freePulls: Int,
    /** 对于不继承保底的独立池（如方舟限定池、终末地武器池），标记该卡池是否已结束（结束后遗留水位清零） */
    val isBannerEnded: Boolean = false,
    /** 本卡池是否已经抽出过当期 UP 高星（用于准确展示 120 抽一次性大保底已达成 / 切换 240 抽信物进度） */
    val hasObtainedUp: Boolean = false,
    /** 卡池进度文本（如“井契约 120/300”、“UP大保底 65/120”、“已出UP · 信物 135/240”） */
    val sparkProgressText: String? = null,
    /** 本卡池末尾未出金垫抽数（若为已结束的独立池，UI 展示为“已清零 · 未出金 X 抽”而非“至今 X 抽”） */
    val trailingPity: Int,
    val trailingCompanions: List<CompanionItem>,
    val drops: List<HighRarityDrop>,
    val freePullBlock: FreePullBlock? = null,
    val latestTimestamp: Long
)

/**
 * 顶部三列核心汇总栏位统计
 */
data class OverviewColumnStat(
    val title: String,
    val totalPulls: Int,
    val highRarityCount: Int,
    val upCount: Int,
    val avgPullsPerHigh: Double?,
    val avgPullsPerUp: Double?
)

/**
 * 单个独立保底卡池大类的完整统计结果（不共享保底的卡池严格分开）
 */
data class PoolStatSummary(
    val rule: PoolRule,
    val totalPulls: Int,
    val countedPulls: Int,
    /** 当前真实有效保底水位：若独立保底池的最新一期已结束，则自动归 0（下期新池从 0 开始） */
    val currentPity: Int,
    /** 若因为最新一期独立保底池已结束导致水位归 0，记录原本遗留的垫抽数用于友好说明 */
    val expiredPityFromEndedBanner: Int = 0,
    val nextIsGuaranteed: Boolean,
    val highRarityCount: Int,
    val midRarityCount: Int,
    val avgPullsPerHighRarity: Double?,
    val avgPullsPerUpHighRarity: Double?,
    val upDropCount: Int = 0,
    val totalPullsAcrossUpDrops: Int = 0,
    val smallPityTotalCount: Int,
    val smallPityWonCount: Int,
    val smallPityLostCount: Int,
    val offBannerRate: Double?,
    val winRate: Double?,
    val latestBannerName: String? = null,
    val latestBannerPulls: Int = 0,
    /** 倒序排列（最新出金在最前） */
    val highRarityHistory: List<HighRarityDrop>,
    /** 按具体历史卡池分组（最新卡池在最前），用于渲染小黑盒风格卡池卡片流 */
    val bannerSections: List<BannerTimelineSection> = emptyList()
) {
    val highRarityRate: Double
        get() = if (totalPulls == 0) 0.0 else highRarityCount.toDouble() / totalPulls

    val pityProgress: Float
        get() = if (rule.hardPity <= 0) 0f else (currentPity.toFloat() / rule.hardPity).coerceIn(0f, 1f)
}

/**
 * 单个角色账号的全局汇总统计
 */
data class AccountGachaSummary(
    val gameId: GameId,
    val totalPulls: Int,
    val totalHighRarity: Int,
    val totalMidRarity: Int,
    val overallHighRarityRate: Double,
    val overallAvgPullsPerHighRarity: Double?,
    val luckRating: AccountLuckRating? = null,
    val overviewColumns: List<OverviewColumnStat> = emptyList(),
    val achievementTags: List<AccountAchievementTag> = emptyList(),
    val poolStats: List<PoolStatSummary>
)
