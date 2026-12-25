package com.gachalog.app.core.stats

import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GachaStatEngineTest {

    private val engine = GachaStatEngine()

    @Test
    fun hsrCharEvent_calculatesPityGuaranteeAndSmallPityOffBannerRate() {
        val records = mutableListOf<GachaRecordEntity>()
        var seq = 1L

        fun addFiller(count: Int) {
            repeat(count) {
                records.add(
                    makeRecord(
                        gameId = GameId.HSR,
                        id = seq++.toString(),
                        category = PoolRulesRegistry.HSR_CHAR_EVENT,
                        rawType = "11",
                        poolId = "2001",
                        name = "三星光锥",
                        rarity = 3,
                        ts = 1_700_000_000_000L + seq * 1000L
                    )
                )
            }
        }

        // 第 1 金：第 75 抽歪常驻「姬子」（触发小保底歪）
        addFiller(74)
        records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "2001", "姬子", 5, 1_700_000_000_000L + seq * 1000L))

        // 第 2 金：第 20 抽出当期 UP「流萤」（大保底，不计入小保底分母）
        addFiller(19)
        records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "2001", "流萤", 5, 1_700_000_000_000L + seq * 1000L))

        // 第 3 金：第 50 抽出当期 UP「阮·梅」（小保底不歪）
        addFiller(49)
        records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "2002", "阮·梅", 5, 1_700_000_000_000L + seq * 1000L))

        // 之后垫了 12 抽
        addFiller(12)

        val summary = engine.computeAccountSummary(GameId.HSR, records)
        assertEquals(157, summary.totalPulls)
        assertEquals(3, summary.totalHighRarity)

        val charPool = summary.poolStats.single { it.rule.category == PoolRulesRegistry.HSR_CHAR_EVENT }
        assertEquals(12, charPool.currentPity)
        assertFalse(charPool.nextIsGuaranteed)
        // 3 个五星耗时：75 + 20 + 50 = 145 -> 均值 48.333...
        assertEquals(145.0 / 3.0, charPool.avgPullsPerHighRarity!!, 0.001)
        // 2 个 UP 五星耗时：(75+20)=95 + 50 = 145 -> UP 均值 72.5
        assertEquals(72.5, charPool.avgPullsPerUpHighRarity!!, 0.001)
        // 小保底共 2 次：1 歪（姬子）、1 赢（阮·梅），大保底流萤不计入小保底分母
        assertEquals(2, charPool.smallPityTotalCount)
        assertEquals(1, charPool.smallPityLostCount)
        assertEquals(1, charPool.smallPityWonCount)
        assertEquals(0.5, charPool.offBannerRate!!, 0.001)
        assertEquals(0.5, charPool.winRate!!, 0.001)

        // 历史列表为倒序（最新在前）
        assertEquals(listOf("阮·梅", "流萤", "姬子"), charPool.highRarityHistory.map { it.record.itemName })
        assertEquals(
            listOf(DropOutcome.UP, DropOutcome.GUARANTEED_UP, DropOutcome.OFF_BANNER),
            charPool.highRarityHistory.map { it.outcome }
        )
        assertEquals(listOf(50, 20, 75), charPool.highRarityHistory.map { it.pullsSpent })
    }

    @Test
    fun arknightsLimitedPool_resetsPityPerBannerAndUsesPoolMetadataForOffBanner() {
        val records = mutableListOf<GachaRecordEntity>()
        var seq = 1L

        // 限定池 A：抽了 30 抽未出 6★
        repeat(30) {
            records.add(makeRecord(GameId.ARKNIGHTS, seq++.toString(), PoolRulesRegistry.AK_LIMITED, "limited", "pool_A", "三星干员", 3, 1_700_000_000_000L + seq * 1000L, poolName = "限定池A"))
        }
        // 限定池 B：独立水位，第 15 抽出当期 UP「维什戴尔」，之后垫了 5 抽
        repeat(14) {
            records.add(makeRecord(GameId.ARKNIGHTS, seq++.toString(), PoolRulesRegistry.AK_LIMITED, "limited", "pool_B", "四星干员", 4, 1_700_100_000_000L + seq * 1000L, poolName = "限定池B"))
        }
        records.add(makeRecord(GameId.ARKNIGHTS, seq++.toString(), PoolRulesRegistry.AK_LIMITED, "limited", "pool_B", "维什戴尔", 6, 1_700_100_000_000L + seq * 1000L, poolName = "限定池B"))
        repeat(5) {
            records.add(makeRecord(GameId.ARKNIGHTS, seq++.toString(), PoolRulesRegistry.AK_LIMITED, "limited", "pool_B", "四星干员", 4, 1_700_100_000_000L + seq * 1000L, poolName = "限定池B"))
        }

        val metadata = listOf(
            PoolMetadataEntity(
                gameId = GameId.ARKNIGHTS,
                poolId = "pool_B",
                poolCategory = PoolRulesRegistry.AK_LIMITED,
                poolName = "限定池B",
                upHighRarityJson = """["维什戴尔","逻各斯"]"""
            )
        )

        val summary = engine.computeAccountSummary(GameId.ARKNIGHTS, records, metadata)
        val limitedPool = summary.poolStats.single { it.rule.category == PoolRulesRegistry.AK_LIMITED }

        assertEquals(50, limitedPool.totalPulls)
        // 独立水位：只计算限定池 B 的 15 抽，不会把限定池 A 的 30 抽混进来
        assertEquals(15, limitedPool.highRarityHistory.single().pullsSpent)
        assertEquals(DropOutcome.UP, limitedPool.highRarityHistory.single().outcome)
        assertEquals(5, limitedPool.currentPity)
        assertEquals("限定池B", limitedPool.latestBannerName)
        assertEquals(20, limitedPool.latestBannerPulls)
        assertEquals(0.0, limitedPool.offBannerRate!!, 0.001)
    }

    @Test
    fun endfieldCharPool_excludesFreePullsFromPityCounter() {
        val records = mutableListOf<GachaRecordEntity>()
        var seq = 1L

        // 10 抽免费赠送抽不计入保底水位
        repeat(10) {
            records.add(
                makeRecord(
                    gameId = GameId.ENDFIELD,
                    id = seq++.toString(),
                    category = PoolRulesRegistry.EF_CHAR_EVENT,
                    rawType = "char_event",
                    poolId = "ef_p1",
                    name = "四星角色",
                    rarity = 4,
                    ts = 1_710_000_000_000L + seq * 1000L,
                    isFree = true
                )
            )
        }
        // 18 抽付费寻访后出 6★
        repeat(17) {
            records.add(makeRecord(GameId.ENDFIELD, seq++.toString(), PoolRulesRegistry.EF_CHAR_EVENT, "char_event", "ef_p1", "五星角色", 5, 1_710_000_000_000L + seq * 1000L))
        }
        records.add(makeRecord(GameId.ENDFIELD, seq++.toString(), PoolRulesRegistry.EF_CHAR_EVENT, "char_event", "ef_p1", "莱万汀", 6, 1_710_000_000_000L + seq * 1000L))

        val summary = engine.computeAccountSummary(GameId.ENDFIELD, records)
        val efPool = summary.poolStats.single { it.rule.category == PoolRulesRegistry.EF_CHAR_EVENT }

        assertEquals(28, efPool.totalPulls)
        assertEquals(18, efPool.countedPulls)
        assertEquals(18, efPool.highRarityHistory.single().pullsSpent)
        assertNotNull(efPool.avgPullsPerHighRarity)
        assertTrue(efPool.currentPity == 0)

        // 验证免费十连被单独拆分至 freePullBlock，并且不污染常规付费出金行
        val banner = efPool.bannerSections.single()
        assertEquals(10, banner.freePullBlock?.pullCount)
        assertEquals(1, banner.drops.size)
        // 17 抽 5★ 伴生角色全部挂在该 6★ 下面用于小头像排展示
        assertEquals(17, banner.drops.single().companionMidRarityItems.size)
    }

    @Test
    fun bannerSections_trackCarriedPityAndSeparateCharacterFromWeaponPools() {
        val records = mutableListOf<GachaRecordEntity>()
        var seq = 1L

        // 角色池 A 垫了 10 抽未出金（含 1 个 4★ 伴生）
        repeat(9) {
            records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "banner_A", "三星光锥", 3, 1_720_000_000_000L + seq * 1000L, poolName = "角色池A"))
        }
        records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "banner_A", "停云", 4, 1_720_000_000_000L + seq * 1000L, poolName = "角色池A"))

        // 角色池 B 抽 5 抽出金 -> 总消耗 15 抽，其中已垫 10 抽来自角色池 A
        repeat(4) {
            records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "banner_B", "三星光锥", 3, 1_721_000_000_000L + seq * 1000L, poolName = "角色池B"))
        }
        records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_CHAR_EVENT, "11", "banner_B", "飞霄", 5, 1_721_000_000_000L + seq * 1000L, poolName = "角色池B"))

        // 光锥池独立抽了 3 抽，绝不与角色池混算保底
        repeat(3) {
            records.add(makeRecord(GameId.HSR, seq++.toString(), PoolRulesRegistry.HSR_LC_EVENT, "12", "lc_B", "三星光锥", 3, 1_721_100_000_000L + seq * 1000L, poolName = "光锥池B"))
        }

        val summary = engine.computeAccountSummary(GameId.HSR, records)
        assertEquals(2, summary.poolStats.size)
        assertEquals(3, summary.overviewColumns.size)
        assertEquals(15, summary.overviewColumns[0].totalPulls) // 角色列
        assertEquals(3, summary.overviewColumns[1].totalPulls)  // 光锥列

        val charPool = summary.poolStats.single { it.rule.category == PoolRulesRegistry.HSR_CHAR_EVENT }
        val lcPool = summary.poolStats.single { it.rule.category == PoolRulesRegistry.HSR_LC_EVENT }

        assertEquals(0, charPool.currentPity)
        assertEquals(3, lcPool.currentPity)

        // 角色池按最新卡池倒序：banner_B 在前，banner_A 在后
        assertEquals(listOf("角色池B", "角色池A"), charPool.bannerSections.map { it.bannerName })
        val dropInB = charPool.bannerSections.first().drops.single()
        assertEquals(15, dropInB.pullsSpent)
        assertEquals(10, dropInB.carriedPityFromPrevBanner)
        assertEquals(listOf("停云"), dropInB.companionMidRarityItems.map { it.itemName })
    }

    private fun makeRecord(
        gameId: GameId,
        id: String,
        category: String,
        rawType: String,
        poolId: String,
        name: String,
        rarity: Int,
        ts: Long,
        poolName: String = "测试卡池",
        isFree: Boolean = false
    ) = GachaRecordEntity(
        gameId = gameId,
        serverChannel = ServerChannel.CN_OFFICIAL,
        uid = "10001",
        recordId = id,
        poolCategory = category,
        rawPoolType = rawType,
        poolId = poolId,
        poolName = poolName,
        itemId = "item_$name",
        itemName = name,
        itemType = "角色",
        rarity = rarity,
        isFree = isFree,
        pulledAt = ts,
        rawTimeText = "2026-01-01 12:00:00"
    )
}
