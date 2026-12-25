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
 * 顶部趣味成就/特征标签（如：十连双金 x3、小保底连胜 x4、歪率 40%）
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
 * 免费十连/赠送抽独立区块（对应终末地等游戏的“免费十连”标注）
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
    /** 仅当该卡池末尾仍有未出金垫抽时 > 0（用于顶部渲染「? 至今 X 抽」） */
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
    val currentPity: Int,
    val nextIsGuaranteed: Boolean,
    val highRarityCount: Int,
    val midRarityCount: Int,
    val avgPullsPerHighRarity: Double?,
    val avgPullsPerUpHighRarity: Double?,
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
    val overviewColumns: List<OverviewColumnStat> = emptyList(),
    val achievementTags: List<AccountAchievementTag> = emptyList(),
    val poolStats: List<PoolStatSummary>
)
