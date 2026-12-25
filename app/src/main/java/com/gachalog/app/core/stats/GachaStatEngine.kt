package com.gachalog.app.core.stats

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import kotlinx.serialization.json.Json
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * 抽卡数据统计引擎（纯计算、无副作用）：
 * - 严格按不共享保底的卡池大类独立统计；
 * - 独立保底池（如方舟限定/联动池、终末地庆典/武器池）卡池结束后当前水位自动归 0，历史遗留垫抽标注“已清零”；
 * - 精确建模分层保底（终末地 80 小保底跨池 + 120 当期 UP 不跨池 + 240 信物 + 加急十连不计保底；星铁联动池与常规池隔离）；
 * - 生成每期卡池卡片、伴生次高星小头像排、顶部三栏加权统计、综合欧气评级与趣味标签。
 */
class GachaStatEngine(
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val monthDayFormatter = DateTimeFormatter.ofPattern("MM月dd日")

    companion object {
        /** 当独立保底池缺乏官方 endAt 元数据时，距离最后抽卡超过 21 天视为该限时池已结束（水位清零） */
        private const val FALLBACK_BANNER_EXPIRY_MS = 21L * 24 * 60 * 60 * 1000
    }

    fun computeAccountSummary(
        gameId: GameId,
        ascendingRecords: List<GachaRecordEntity>,
        poolMetadataList: List<PoolMetadataEntity> = emptyList(),
        nowMillis: Long = System.currentTimeMillis()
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
            computePoolSummary(gameId, rule, records, metadataMap, nowMillis)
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
        val luckRating = buildLuckRating(poolStats)

        return AccountGachaSummary(
            gameId = gameId,
            totalPulls = totalPulls,
            totalHighRarity = totalHigh,
            totalMidRarity = totalMid,
            overallHighRarityRate = if (totalPulls == 0) 0.0 else totalHigh.toDouble() / totalPulls,
            overallAvgPullsPerHighRarity = overallAvg,
            luckRating = luckRating,
            overviewColumns = overviewColumns,
            achievementTags = achievementTags,
            poolStats = poolStats
        )
    }

    fun computePoolSummary(
        gameId: GameId,
        rule: PoolRule,
        ascendingRecords: List<GachaRecordEntity>,
        metadataMap: Map<String, PoolMetadataEntity> = emptyMap(),
        nowMillis: Long = System.currentTimeMillis()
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
                        acc.hasObtainedUp = true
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

                if (acc.featuredItemName == null && outcome != DropOutcome.OFF_BANNER) {
                    acc.featuredItemName = record.itemName
                    acc.featuredItemId = record.itemId.takeIf { it.isNotBlank() }
                }
            }
        }

        // 生成按最新卡池倒序的 BannerTimelineSection 列表
        val sortedAccumulators = bannerBuilders.values.sortedByDescending { it.maxTimestamp }
        val bannerSections = sortedAccumulators.mapIndexed { idx, acc ->
            val isLatestBanner = idx == 0
            // 判定独立保底卡池是否已结束：
            // 1) 非最新一期独立池（后面已经出现更新一期独立池）-> 必然已结束；
            // 2) 元数据带有官方 endAt 且 nowMillis > endAt -> 已结束；
            // 3) 无 endAt 且距离最后抽卡已超过 21 天 -> 视为历史池已结束，水位清零。
            val isBannerEnded = if (rule.pityResetsPerBanner) {
                !isLatestBanner ||
                    (acc.metaEndAt != null && nowMillis > acc.metaEndAt) ||
                    (acc.metaEndAt == null && acc.maxTimestamp > 0L && (nowMillis - acc.maxTimestamp) > FALLBACK_BANNER_EXPIRY_MS)
            } else {
                !isLatestBanner || (acc.metaEndAt != null && nowMillis > acc.metaEndAt)
            }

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

            val sparkText = formatSparkProgress(rule, acc.countedPulls, acc.hasObtainedUp)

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
                isBannerEnded = isBannerEnded,
                hasObtainedUp = acc.hasObtainedUp,
                sparkProgressText = sparkText,
                trailingPity = trailingPity,
                trailingCompanions = trailingCompanions,
                drops = acc.drops.asReversed(),
                freePullBlock = freeBlock,
                latestTimestamp = acc.maxTimestamp
            )
        }

        // 核心真实规则：若为每期独立的卡池（如方舟限定/联动池、终末地武器/庆典池）且最新一期已结束，
        // 当前有效水位自动清零归 0，下期新池从 0 开始计算！
        val latestSection = bannerSections.firstOrNull()
        val rawLatestPity = if (rule.pityResetsPerBanner) {
            latestBannerKey?.let { bannerPityMap[it] } ?: 0
        } else {
            globalPity
        }
        val currentPity: Int
        val expiredPity: Int
        if (rule.pityResetsPerBanner && latestSection?.isBannerEnded == true) {
            currentPity = 0
            expiredPity = rawLatestPity
        } else {
            currentPity = rawLatestPity
            expiredPity = 0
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
            expiredPityFromEndedBanner = expiredPity,
            nextIsGuaranteed = nextIsGuaranteed && supportsCarryOverGuarantee(gameId, rule),
            highRarityCount = highCount,
            midRarityCount = midCount,
            avgPullsPerHighRarity = avgHigh,
            avgPullsPerUpHighRarity = avgUp,
            upDropCount = upDropCount,
            totalPullsAcrossUpDrops = totalPullsAcrossUpDrops,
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

    private fun formatSparkProgress(rule: PoolRule, countedPulls: Int, hasObtainedUp: Boolean): String? {
        val sparkLimit = rule.bannerSparkLimit ?: return null
        if (countedPulls <= 0) return null
        return if (rule.sparkConsumedOnFirstUp && hasObtainedUp) {
            val giftInterval = rule.recurringGiftInterval
            if (giftInterval != null) {
                val remainder = countedPulls % giftInterval
                val gifts = countedPulls / giftInterval
                if (gifts > 0) {
                    "已出UP · 信物x$gifts ($remainder/$giftInterval)"
                } else {
                    "已出UP · 信物 $countedPulls/$giftInterval"
                }
            } else {
                "已出当期UP"
            }
        } else {
            "${rule.bannerSparkLabel} $countedPulls/$sparkLimit"
        }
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
            val upCount = matched.sumOf { it.upDropCount }
            val totalPullsForUp = matched.sumOf { it.totalPullsAcrossUpDrops }

            val avgHigh = if (allDrops.isNotEmpty()) {
                allDrops.sumOf { it.pullsSpent }.toDouble() / allDrops.size
            } else {
                null
            }
            val avgUp = if (upCount > 0) {
                totalPullsForUp.toDouble() / upCount
            } else {
                null
            }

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

    /**
     * 结合各卡池理论期望均抽与实际平均抽数、不歪率计算综合欧气评级（小黑盒同款横幅）
     */
    private fun buildLuckRating(poolStats: List<PoolStatSummary>): AccountLuckRating? {
        val weightedDrops = poolStats.flatMap { stat ->
            stat.highRarityHistory.map { drop -> drop.pullsSpent.toDouble() / stat.rule.expectedPullsPerHigh }
        }
        if (weightedDrops.size < 2) {
            return AccountLuckRating(
                title = "样本积累中",
                subtitle = "出金满 2 次后生成欧气评级",
                tone = AchievementTone.BLUE
            )
        }

        // ratio < 1.0 表示比理论期望更省抽（更欧），> 1.0 表示更吃保底（更非）
        val avgRatio = weightedDrops.average()
        val totalSmall = poolStats.sumOf { it.smallPityTotalCount }
        val winRate = if (totalSmall > 0) poolStats.sumOf { it.smallPityWonCount }.toDouble() / totalSmall else 0.5
        // 将不歪率适度折算进综合评分
        val score = avgRatio + (0.5 - winRate) * 0.25
        val pctDiff = ((1.0 - avgRatio) * 100).toInt()
        val sub = if (pctDiff >= 0) {
            "比理论期望省 $pctDiff% 抽数"
        } else {
            "比理论期望多花 ${-pctDiff}% 抽数"
        }

        return when {
            score <= 0.78 -> AccountLuckRating("天选欧皇", sub, AchievementTone.GREEN)
            score <= 0.93 -> AccountLuckRating("欧气满满", sub, AchievementTone.GREEN)
            score <= 1.08 -> AccountLuckRating("中规中矩", sub, AchievementTone.AMBER)
            score <= 1.22 -> AccountLuckRating("小非一把", sub, AchievementTone.PINK)
            else -> AccountLuckRating("非入骨髓", sub, AchievementTone.PINK)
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

        val multiGoldCount = ascendingRecords
            .filter { it.pulledAt > 0L }
            .groupBy { Triple(it.poolCategory, it.poolId, it.pulledAt) }
            .values
            .count { batch -> batch.size >= 2 && batch.count { it.rarity >= maxRarity } >= 2 }
        if (multiGoldCount > 0) {
            tags.add(AccountAchievementTag("十连双金 x$multiGoldCount", AchievementTone.GREEN))
        }

        val allDrops = poolStats.flatMap { it.highRarityHistory }
        val hardPityDrops = allDrops.count { it.luckLevel == LuckLevel.HARD }
        if (hardPityDrops > 0) {
            tags.add(AccountAchievementTag("保底 x$hardPityDrops", AchievementTone.PINK))
        }

        val luckiest = allDrops.minByOrNull { it.pullsSpent }
        if (luckiest != null && luckiest.pullsSpent <= 20) {
            tags.add(AccountAchievementTag("最欧 ${luckiest.pullsSpent}抽", AchievementTone.GREEN))
        }

        val totalSmall = poolStats.sumOf { it.smallPityTotalCount }
        val totalWon = poolStats.sumOf { it.smallPityWonCount }
        val totalLost = poolStats.sumOf { it.smallPityLostCount }
        if (totalSmall > 0) {
            val winPct = String.format(Locale.US, "%.0f%%", totalWon * 100.0 / totalSmall)
            tags.add(
                AccountAchievementTag(
                    text = "不歪率 $winPct ($totalWon/$totalSmall)",
                    tone = if (totalWon * 2 >= totalSmall) AchievementTone.GREEN else AchievementTone.PINK
                )
            )
        }
        if (totalLost > 0) {
            tags.add(AccountAchievementTag("歪过 x$totalLost", AchievementTone.AMBER))
        }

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
        var hasObtainedUp: Boolean = false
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
