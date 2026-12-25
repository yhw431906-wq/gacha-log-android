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

/**
 * 单次出金（6★ / 5★）历史条目
 */
data class HighRarityDrop(
    val record: GachaRecordEntity,
    val pullsSpent: Int,
    val outcome: DropOutcome,
    val luckLevel: LuckLevel,
    val isGuaranteed: Boolean = false
)

/**
 * 单个卡池大类的完整统计结果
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
    /** 倒序排列（最新出金在最前），方便 UI 直接渲染时间线 */
    val highRarityHistory: List<HighRarityDrop>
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
    val poolStats: List<PoolStatSummary>
)
