package com.gachalog.app.core.stats

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import kotlinx.serialization.json.Json

/**
 * 抽卡数据统计引擎（纯计算、无副作用、支持分游戏保底与小保底歪率规则）
 */
class GachaStatEngine(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {

    fun computeAccountSummary(
        gameId: GameId,
        ascendingRecords: List<GachaRecordEntity>,
        poolMetadataList: List<PoolMetadataEntity> = emptyList()
    ): AccountGachaSummary {
        val metadataMap = poolMetadataList.associateBy { it.poolId }
        val groupedByCategory = ascendingRecords.groupBy { it.poolCategory }

        val definedCategories = PoolRulesRegistry.rulesFor(gameId).map { it.category }
        val extraCategories = groupedByCategory.keys.filterNot { it in definedCategories }
        val orderedCategories = (definedCategories + extraCategories)
            .filter { category -> groupedByCategory[category].orEmpty().isNotEmpty() }

        val poolStats = orderedCategories.map { category ->
            val rule = PoolRulesRegistry.ruleFor(gameId, category)
            val records = groupedByCategory[category].orEmpty()
            computePoolSummary(gameId, rule, records, metadataMap)
        }

        val totalPulls = ascendingRecords.size
        val maxRarity = gameId.maxRarity
        val totalHigh = ascendingRecords.count { it.rarity >= maxRarity }
        val totalMid = ascendingRecords.count { it.rarity == maxRarity - 1 }

        // 全局平均出金抽数只汇总已出金消耗抽数之和 / 总出金数（口径清晰准确）
        val allDrops = poolStats.flatMap { it.highRarityHistory }
        val overallAvg = if (allDrops.isNotEmpty()) {
            allDrops.sumOf { it.pullsSpent }.toDouble() / allDrops.size
        } else {
            null
        }

        return AccountGachaSummary(
            gameId = gameId,
            totalPulls = totalPulls,
            totalHighRarity = totalHigh,
            totalMidRarity = totalMid,
            overallHighRarityRate = if (totalPulls == 0) 0.0 else totalHigh.toDouble() / totalPulls,
            overallAvgPullsPerHighRarity = overallAvg,
            poolStats = poolStats
        )
    }

    fun computePoolSummary(
        gameId: GameId,
        rule: PoolRule,
        ascendingRecords: List<GachaRecordEntity>,
        metadataMap: Map<String, PoolMetadataEntity> = emptyMap()
    ): PoolStatSummary {
        val sorted = ascendingRecords.sortedWith(
            compareBy<GachaRecordEntity> { it.pulledAt }
                .thenBy { it.sortOrder }
                .thenBy { it.recordId }
        )

        val drops = mutableListOf<HighRarityDrop>()
        var globalPity = 0
        var countedPulls = 0
        var nextIsGuaranteed = false

        // 独立水位池（如方舟限定池/联动池、终末地武器池）按具体 bannerKey 追踪水位与井进度
        val bannerPityMap = mutableMapOf<String, Int>()
        val bannerTotalPullsMap = mutableMapOf<String, Int>()
        var latestBannerKey: String? = null
        var latestBannerDisplayName: String? = null

        var smallPityTotal = 0
        var smallPityWon = 0
        var smallPityLost = 0
        var upDropCount = 0
        var pullsSpentForUpTracking = 0
        var totalPullsAcrossUpDrops = 0

        for (record in sorted) {
            val bannerKey = bannerKeyOf(record)
            latestBannerKey = bannerKey
            if (record.poolName.isNotBlank()) {
                latestBannerDisplayName = record.poolName
            }

            // 特殊免费赠送抽（如终末地赠送十连）计入总抽数，但不计入常规保底水位
            val countsTowardPity = !record.isFree
            if (countsTowardPity) {
                countedPulls++
                pullsSpentForUpTracking++
                bannerTotalPullsMap[bannerKey] = (bannerTotalPullsMap[bannerKey] ?: 0) + 1
                if (rule.pityResetsPerBanner) {
                    bannerPityMap[bannerKey] = (bannerPityMap[bannerKey] ?: 0) + 1
                } else {
                    globalPity++
                }
            }

            if (record.rarity >= rule.highRarity) {
                val pullsSpent = if (!countsTowardPity) {
                    1
                } else if (rule.pityResetsPerBanner) {
                    val spent = bannerPityMap[bannerKey] ?: 1
                    bannerPityMap[bannerKey] = 0
                    spent
                } else {
                    val spent = globalPity
                    globalPity = 0
                    spent
                }

                val isOffBanner = evaluateOffBanner(gameId, rule, record, metadataMap)
                val wasGuaranteed = nextIsGuaranteed && supportsCarryOverGuarantee(gameId, rule)

                val outcome = when {
                    !rule.supportsOffBannerRate -> DropOutcome.STANDARD
                    isOffBanner == true -> {
                        if (!wasGuaranteed) {
                            smallPityTotal++
                            smallPityLost++
                        }
                        if (supportsCarryOverGuarantee(gameId, rule)) {
                            nextIsGuaranteed = true
                        }
                        DropOutcome.OFF_BANNER
                    }
                    isOffBanner == false -> {
                        upDropCount++
                        totalPullsAcrossUpDrops += pullsSpentForUpTracking
                        pullsSpentForUpTracking = 0
                        if (wasGuaranteed) {
                            nextIsGuaranteed = false
                            DropOutcome.GUARANTEED_UP
                        } else {
                            smallPityTotal++
                            smallPityWon++
                            DropOutcome.UP
                        }
                    }
                    else -> {
                        // 尚无当期 UP 元数据时保持中性，不误判歪率
                        DropOutcome.UNKNOWN
                    }
                }

                drops.add(
                    HighRarityDrop(
                        record = record,
                        pullsSpent = pullsSpent,
                        outcome = outcome,
                        luckLevel = classifyLuck(rule, pullsSpent),
                        isGuaranteed = wasGuaranteed
                    )
                )
            }
        }

        val currentPity = if (rule.pityResetsPerBanner) {
            latestBannerKey?.let { bannerPityMap[it] } ?: 0
        } else {
            globalPity
        }

        val highCount = sorted.count { it.rarity >= rule.highRarity }
        val midCount = sorted.count { it.rarity == rule.midRarity }

        val avgHigh = if (drops.isNotEmpty()) {
            drops.sumOf { it.pullsSpent }.toDouble() / drops.size
        } else {
            null
        }

        val avgUp = if (upDropCount > 0) {
            totalPullsAcrossUpDrops.toDouble() / upDropCount
        } else {
            null
        }

        val offBannerRate = if (smallPityTotal > 0) {
            smallPityLost.toDouble() / smallPityTotal
        } else {
            null
        }
        val winRate = if (smallPityTotal > 0) {
            smallPityWon.toDouble() / smallPityTotal
        } else {
            null
        }

        return PoolStatSummary(
            rule = rule,
            totalPulls = sorted.size,
            countedPulls = countedPulls,
            currentPity = currentPity,
            nextIsGuaranteed = nextIsGuaranteed && supportsCarryOverGuarantee(gameId, rule),
            highRarityCount = highCount,
            midRarityCount = midCount,
            avgPullsPerHighRarity = avgHigh,
            avgPullsPerUpHighRarity = avgUp,
            smallPityTotalCount = smallPityTotal,
            smallPityWonCount = smallPityWon,
            smallPityLostCount = smallPityLost,
            offBannerRate = offBannerRate,
            winRate = winRate,
            latestBannerName = latestBannerDisplayName,
            latestBannerPulls = latestBannerKey?.let { bannerTotalPullsMap[it] } ?: 0,
            highRarityHistory = drops.asReversed()
        )
    }

    /**
     * 判断单次高星是否歪了：
     * - 返回 true：确认歪（非当期 UP / 常驻池物品）
     * - 返回 false：确认不歪（当期 UP）
     * - 返回 null：缺少当期 UP 元数据，无法判定
     */
    private fun evaluateOffBanner(
        gameId: GameId,
        rule: PoolRule,
        record: GachaRecordEntity,
        metadataMap: Map<String, PoolMetadataEntity>
    ): Boolean? {
        if (!rule.supportsOffBannerRate) return null

        // 1. 优先依据 pool_metadata 表中的当期 UP 列表判定
        val meta = metadataMap[record.poolId] ?: metadataMap[record.poolName]
        if (meta != null) {
            val upList = parseUpList(meta.upHighRarityJson)
            if (upList.isNotEmpty()) {
                val matchedUp = upList.any { up ->
                    up.equals(record.itemName, ignoreCase = true) ||
                        (record.itemId.isNotBlank() && up.equals(record.itemId, ignoreCase = true))
                }
                return !matchedUp
            }
        }

        // 2. 米家活动池回退：根据内置常驻 5★ 名单判定
        return when (gameId) {
            GameId.HSR -> when (rule.category) {
                PoolRulesRegistry.HSR_CHAR_EVENT, PoolRulesRegistry.HSR_COLLAB_CHAR -> {
                    record.itemName in PoolRulesRegistry.hsrStandard5StarChars ||
                        (record.itemId.isNotBlank() && record.itemId in PoolRulesRegistry.hsrStandard5StarChars)
                }
                PoolRulesRegistry.HSR_LC_EVENT, PoolRulesRegistry.HSR_COLLAB_LC -> {
                    record.itemName in PoolRulesRegistry.hsrStandard5StarLightCones ||
                        (record.itemId.isNotBlank() && record.itemId in PoolRulesRegistry.hsrStandard5StarLightCones)
                }
                else -> null
            }
            GameId.GENSHIN -> when (rule.category) {
                PoolRulesRegistry.GS_CHAR_EVENT -> record.itemName in PoolRulesRegistry.genshinStandard5StarChars
                else -> null
            }
            GameId.ZZZ -> when (rule.category) {
                PoolRulesRegistry.ZZZ_CHAR_EVENT -> record.itemName in PoolRulesRegistry.zzzStandardSChars
                else -> null
            }
            // 方舟与终末地若无当期 UP 元数据则返回 null（不误报）
            GameId.ARKNIGHTS, GameId.ENDFIELD -> null
        }
    }

    private fun supportsCarryOverGuarantee(gameId: GameId, rule: PoolRule): Boolean {
        return when (gameId) {
            GameId.HSR, GameId.GENSHIN, GameId.ZZZ -> rule.supportsOffBannerRate
            else -> false
        }
    }

    private fun classifyLuck(rule: PoolRule, pullsSpent: Int): LuckLevel {
        val greatThreshold = (rule.softPityStart * 0.6).toInt().coerceAtLeast(15)
        val hardThreshold = (rule.softPityStart * 0.98).toInt().coerceAtLeast(greatThreshold + 10)
        return when {
            pullsSpent <= greatThreshold -> LuckLevel.GREAT
            pullsSpent >= hardThreshold -> LuckLevel.HARD
            else -> LuckLevel.NORMAL
        }
    }

    private fun bannerKeyOf(record: GachaRecordEntity): String {
        return when {
            record.poolId.isNotBlank() -> record.poolId
            record.poolName.isNotBlank() -> record.poolName
            else -> record.poolCategory
        }
    }

    private fun parseUpList(rawJson: String): List<String> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        return runCatching { json.decodeFromString<List<String>>(rawJson) }.getOrDefault(emptyList())
    }
}
