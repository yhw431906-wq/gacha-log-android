package com.gachalog.app.core.stats

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * 抽卡数据统计引擎（纯计算、无副作用）：
 * - 严格按不共享保底的卡池大类独立统计；
 * - 每个大类内再按具体历史卡池切片，生成每期卡池卡片、跨池垫抽标记、每金伴生 5★/4★ 小头像排；
 * - 自动生成顶部三栏汇总数据与趣味成就标签（十连双金、小保底连胜、连续吃保底等）。
 */
class GachaStatEngine(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val monthDayFormatter = DateTimeFormatter.ofPattern("MM月dd日")

    fun computeAccountSummary(
        gameId: GameId,
        ascendingRecords: List<GachaRecordEntity>,
        poolMetadataList: List<PoolMetadataEntity> = emptyList()
    ): AccountGachaSummary {
        val metadataMap = buildMap {
            poolMetadataList.forEach { meta ->
                if (meta.poolId.isNotBlank()) put(meta.poolId, meta)
                if (meta.poolName.isNotBlank()) putIfAbsent(meta.poolName, meta)
            }
        }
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

        val allDrops = poolStats.flatMap { it.highRarityHistory }
        val overallAvg = if (allDrops.isNotEmpty()) {
            allDrops.sumOf { it.pullsSpent }.toDouble() / allDrops.size
        } else {
            null
        }

        val overviewColumns = buildOverviewColumns(gameId, poolStats)
        val achievementTags = buildAchievementTags(gameId, ascendingRecords, poolStats)

        return AccountGachaSummary(
            gameId = gameId,
            totalPulls = totalPulls,
            totalHighRarity = totalHigh,
            totalMidRarity = totalMid,
            overallHighRarityRate = if (totalPulls == 0) 0.0 else totalHigh.toDouble() / totalPulls,
            overallAvgPullsPerHighRarity = overallAvg,
            overviewColumns = overviewColumns,
            achievementTags = achievementTags,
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

        val bannerPityMap = mutableMapOf<String, Int>()
        val bannerTotalPullsMap = mutableMapOf<String, Int>()
        val bannerCompanionsBuffer = mutableMapOf<String, MutableList<CompanionItem>>()
        val globalCompanionsBuffer = mutableListOf<CompanionItem>()

        // 追踪跨池继承时上一个卡池的已垫水位，用于展示“已垫 N 抽”
        var currentBannerKey: String? = null
        var carriedPityIntoBanner = 0
        var hasDroppedInCurrentBanner = false

        var latestBannerKey: String? = null
        var latestBannerDisplayName: String? = null

        var smallPityTotal = 0
        var smallPityWon = 0
        var smallPityLost = 0
        var upDropCount = 0
        var pullsSpentForUpTracking = 0
        var totalPullsAcrossUpDrops = 0

        // 按具体卡池聚合的临时工作区（保持出现顺序，最后按最新时间倒序输出）
        val bannerBuilders = linkedMapOf<String, MutableBannerAccumulator>()

        for (record in sorted) {
            val bannerKey = bannerKeyOf(record)
            val meta = metadataMap[record.poolId] ?: metadataMap[record.poolName]
            val resolvedName = meta?.poolName?.takeIf { it.isNotBlank() }
                ?: record.poolName.takeIf { it.isNotBlank() }
                ?: rule.displayName

            if (currentBannerKey != bannerKey) {
                carriedPityIntoBanner = if (!rule.pityResetsPerBanner) globalPity else 0
                hasDroppedInCurrentBanner = false
                currentBannerKey = bannerKey
            }

            latestBannerKey = bannerKey
            latestBannerDisplayName = resolvedName

            val acc = bannerBuilders.getOrPut(bannerKey) {
                val upList = meta?.let { parseUpList(it.upHighRarityJson) }.orEmpty()
                MutableBannerAccumulator(
                    bannerKey = bannerKey,
                    poolId = record.poolId,
                    bannerName = resolvedName,
                    metaStartAt = meta?.startAt,
                    metaEndAt = meta?.endAt,
                    featuredItemName = upList.firstOrNull()
                )
            }
            acc.recordTimestamp(record.pulledAt)
            acc.totalPulls++

            val countsTowardPity = !record.isFree
            if (!countsTowardPity) {
                acc.freePulls++
                if (record.rarity == rule.midRarity) {
                    acc.freeCompanions.add(record.toCompanion())
                }
            } else {
                acc.countedPulls++
                countedPulls++
                pullsSpentForUpTracking++
                bannerTotalPullsMap[bannerKey] = (bannerTotalPullsMap[bannerKey] ?: 0) + 1
                if (rule.pityResetsPerBanner) {
                    bannerPityMap[bannerKey] = (bannerPityMap[bannerKey] ?: 0) + 1
                } else {
                    globalPity++
                }
                if (record.rarity == rule.midRarity) {
                    val comp = record.toCompanion()
                    if (rule.pityResetsPerBanner) {
                        bannerCompanionsBuffer.getOrPut(bannerKey) { mutableListOf() }.add(comp)
                    } else {
                        globalCompanionsBuffer.add(comp)
                    }
                }
            }

            if (record.rarity >= rule.highRarity) {
                val pullsSpent: Int
                val carried: Int
                val companionsForThisDrop: List<CompanionItem>

                if (!countsTowardPity) {
                    pullsSpent = 1
                    carried = 0
                    companionsForThisDrop = emptyList()
                } else if (rule.pityResetsPerBanner) {
                    pullsSpent = bannerPityMap[bannerKey] ?: 1
                    bannerPityMap[bannerKey] = 0
                    carried = 0
                    companionsForThisDrop = bannerCompanionsBuffer.remove(bannerKey)?.toList().orEmpty()
                } else {
                    pullsSpent = globalPity
                    globalPity = 0
                    carried = if (!hasDroppedInCurrentBanner && carriedPityIntoBanner > 0) carriedPityIntoBanner else 0
                    hasDroppedInCurrentBanner = true
                    companionsForThisDrop = globalCompanionsBuffer.toList()
                    globalCompanionsBuffer.clear()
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
                    else -> DropOutcome.UNKNOWN
                }

                val drop = HighRarityDrop(
                    record = record,
                    pullsSpent = pullsSpent,
                    carriedPityFromPrevBanner = carried,
                    outcome = outcome,
                    luckLevel = classifyLuck(rule, pullsSpent),
                    isGuaranteed = wasGuaranteed,
                    isFreeDrop = !countsTowardPity,
                    companionMidRarityItems = companionsForThisDrop
                )

                drops.add(drop)
                if (!countsTowardPity) {
                    acc.freeDrops.add(drop)
                } else {
                    acc.drops.add(drop)
                }

                // 如果该卡池尚无元数据头图角色，以首个不歪（或首个）高星角色作为头图兜底
                if (acc.featuredItemName == null && outcome != DropOutcome.OFF_BANNER) {
                    acc.featuredItemName = record.itemName
                    acc.featuredItemId = record.itemId.takeIf { it.isNotBlank() }
                }
            }
        }

        val currentPity = if (rule.pityResetsPerBanner) {
            latestBannerKey?.let { bannerPityMap[it] } ?: 0
        } else {
            globalPity
        }

        // 生成按最新卡池倒序的 BannerTimelineSection 列表
        val bannerSections = bannerBuilders.values
            .sortedByDescending { it.maxTimestamp }
            .mapIndexed { idx, acc ->
                val isLatestBanner = idx == 0
                val trailingPity = when {
                    rule.pityResetsPerBanner -> bannerPityMap[acc.bannerKey] ?: 0
                    isLatestBanner -> globalPity
                    else -> 0
                }
                val trailingCompanions = when {
                    rule.pityResetsPerBanner -> bannerCompanionsBuffer[acc.bannerKey]?.toList().orEmpty()
                    isLatestBanner -> globalCompanionsBuffer.toList()
                    else -> emptyList()
                }
                val freeBlock = if (acc.freePulls > 0) {
                    FreePullBlock(
                        pullCount = acc.freePulls,
                        drops = acc.freeDrops.asReversed(),
                        companionItems = acc.freeCompanions.toList()
                    )
                } else {
                    null
                }
                BannerTimelineSection(
                    bannerKey = acc.bannerKey,
                    poolId = acc.poolId,
                    bannerName = acc.bannerName,
                    dateRangeText = formatDateRange(
                        startAt = acc.metaStartAt ?: acc.minTimestamp,
                        endAt = acc.metaEndAt ?: acc.maxTimestamp
                    ),
                    featuredItemName = acc.featuredItemName,
                    featuredItemId = acc.featuredItemId,
                    totalPulls = acc.totalPulls,
                    countedPulls = acc.countedPulls,
                    freePulls = acc.freePulls,
                    trailingPity = trailingPity,
                    trailingCompanions = trailingCompanions,
                    drops = acc.drops.asReversed(),
                    freePullBlock = freeBlock,
                    latestTimestamp = acc.maxTimestamp
                )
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
            highRarityHistory = drops.asReversed(),
            bannerSections = bannerSections
        )
    }

    private fun buildOverviewColumns(
        gameId: GameId,
        poolStats: List<PoolStatSummary>
    ): List<OverviewColumnStat> {
        val byCategory = poolStats.associateBy { it.rule.category }
        return PoolRulesRegistry.overviewColumnsFor(gameId).map { spec ->
            val matched = spec.categories.mapNotNull { byCategory[it] }
            val totalPulls = matched.sumOf { it.totalPulls }
            val highCount = matched.sumOf { it.highRarityCount }
            val allDrops = matched.flatMap { it.highRarityHistory }
            val upCount = allDrops.count { it.outcome == DropOutcome.UP || it.outcome == DropOutcome.GUARANTEED_UP }
            val avgHigh = if (allDrops.isNotEmpty()) {
                allDrops.sumOf { it.pullsSpent }.toDouble() / allDrops.size
            } else {
                null
            }
            val avgUp = matched.mapNotNull { it.avgPullsPerUpHighRarity }
                .takeIf { it.isNotEmpty() }
                ?.average()

            OverviewColumnStat(
                title = spec.title,
                totalPulls = totalPulls,
                highRarityCount = highCount,
                upCount = upCount,
                avgPullsPerHigh = avgHigh,
                avgPullsPerUp = avgUp
            )
        }
    }

    private fun buildAchievementTags(
        gameId: GameId,
        ascendingRecords: List<GachaRecordEntity>,
        poolStats: List<PoolStatSummary>
    ): List<AccountAchievementTag> {
        if (ascendingRecords.isEmpty()) return emptyList()
        val tags = mutableListOf<AccountAchievementTag>()
        val maxRarity = gameId.maxRarity

        // 1. 十连双金 / 多金（按相同时间戳 + 相同卡池分组判定）
        val multiGoldCount = ascendingRecords
            .filter { it.pulledAt > 0L }
            .groupBy { Triple(it.poolCategory, it.poolId, it.pulledAt) }
            .values
            .count { batch -> batch.size >= 2 && batch.count { it.rarity >= maxRarity } >= 2 }
        if (multiGoldCount > 0) {
            tags.add(AccountAchievementTag("十连双金 x$multiGoldCount", AchievementTone.GREEN))
        }

        // 2. 连续吃软保底次数
        val allDrops = poolStats.flatMap { it.highRarityHistory }
        val hardPityDrops = allDrops.count { it.luckLevel == LuckLevel.HARD }
        if (hardPityDrops > 0) {
            tags.add(AccountAchievementTag("保底 x$hardPityDrops", AchievementTone.PINK))
        }

        // 3. 最欧一金
        val luckiest = allDrops.minByOrNull { it.pullsSpent }
        if (luckiest != null && luckiest.pullsSpent <= 20) {
            tags.add(AccountAchievementTag("最欧 ${luckiest.pullsSpent}抽", AchievementTone.GREEN))
        }

        // 4. 小保底连胜 / 总不歪率
        val totalSmall = poolStats.sumOf { it.smallPityTotalCount }
        val totalWon = poolStats.sumOf { it.smallPityWonCount }
        val totalLost = poolStats.sumOf { it.smallPityLostCount }
        if (totalSmall > 0) {
            val winPct = (totalWon * 100.0 / totalSmall).toInt()
            tags.add(
                AccountAchievementTag(
                    text = "不歪率 $winPct% ($totalWon/$totalSmall)",
                    tone = if (winPct >= 50) AchievementTone.GREEN else AchievementTone.PINK
                )
            )
        }
        if (totalLost > 0) {
            tags.add(AccountAchievementTag("歪过 x$totalLost", AchievementTone.AMBER))
        }

        // 5. 欧气出金统计
        val greatDrops = allDrops.count { it.luckLevel == LuckLevel.GREAT }
        if (greatDrops > 0) {
            tags.add(AccountAchievementTag("提前出金 x$greatDrops", AchievementTone.BLUE))
        }

        return tags.take(6)
    }

    private fun evaluateOffBanner(
        gameId: GameId,
        rule: PoolRule,
        record: GachaRecordEntity,
        metadataMap: Map<String, PoolMetadataEntity>
    ): Boolean? {
        if (!rule.supportsOffBannerRate) return null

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
        return when {
            pullsSpent <= rule.luckGreatMax -> LuckLevel.GREAT
            pullsSpent <= rule.luckNormalMax -> LuckLevel.NORMAL
            else -> LuckLevel.HARD
        }
    }

    private fun bannerKeyOf(record: GachaRecordEntity): String {
        return when {
            record.poolId.isNotBlank() -> record.poolId
            record.poolName.isNotBlank() -> record.poolName
            else -> record.poolCategory
        }
    }

    private fun formatDateRange(startAt: Long, endAt: Long): String {
        if (startAt <= 0L && endAt <= 0L) return ""
        val zone = ZoneOffset.ofHours(8)
        val s = if (startAt > 0L) Instant.ofEpochMilli(startAt).atOffset(zone).toLocalDate().format(monthDayFormatter) else ""
        val e = if (endAt > 0L) Instant.ofEpochMilli(endAt).atOffset(zone).toLocalDate().format(monthDayFormatter) else ""
        return when {
            s.isNotBlank() && e.isNotBlank() && s != e -> "$s - $e"
            s.isNotBlank() -> s
            else -> e
        }
    }

    private fun GachaRecordEntity.toCompanion() = CompanionItem(
        itemId = itemId,
        itemName = itemName,
        rarity = rarity,
        itemType = itemType
    )

    private fun parseUpList(rawJson: String): List<String> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        return runCatching { json.decodeFromString<List<String>>(rawJson) }.getOrDefault(emptyList())
    }

    private class MutableBannerAccumulator(
        val bannerKey: String,
        val poolId: String,
        val bannerName: String,
        val metaStartAt: Long?,
        val metaEndAt: Long?,
        var featuredItemName: String? = null,
        var featuredItemId: String? = null
    ) {
        var totalPulls: Int = 0
        var countedPulls: Int = 0
        var freePulls: Int = 0
        var minTimestamp: Long = Long.MAX_VALUE
        var maxTimestamp: Long = 0L
        val drops = mutableListOf<HighRarityDrop>()
        val freeDrops = mutableListOf<HighRarityDrop>()
        val freeCompanions = mutableListOf<CompanionItem>()

        fun recordTimestamp(ts: Long) {
            if (ts <= 0L) return
            if (ts < minTimestamp) minTimestamp = ts
            if (ts > maxTimestamp) maxTimestamp = ts
        }
    }
}
