package com.gachalog.app.core.repository

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.annotation.Config
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.VendorType
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class GachaRepositoryTest {

    private lateinit var database: GachaLogDatabase
    private lateinit var credentialStore: InMemoryCredentialStore
    private lateinit var repository: GachaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GachaLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        credentialStore = InMemoryCredentialStore()
        repository = GachaRepository(database, credentialStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun incrementalInsert_deduplicatesByCompositeKeyAndPreservesMultiPullOrder() = runTest {
        repository.upsertGameAccount(
            gameId = GameId.HSR,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "100012345",
            nickname = "开拓者"
        )

        val batch1 = listOf(
            sampleRecord(GameId.HSR, ServerChannel.CN_OFFICIAL, "100012345", "1002", "希儿", 5, 1700000000000L, sortOrder = 1),
            sampleRecord(GameId.HSR, ServerChannel.CN_OFFICIAL, "100012345", "1001", "停云", 4, 1700000000000L, sortOrder = 0)
        )
        val firstRes = repository.insertRecordsIncremental(
            gameId = GameId.HSR,
            channel = ServerChannel.CN_OFFICIAL,
            uid = "100012345",
            records = batch1,
            source = SyncSource.OFFICIAL_SYNC
        )
        assertEquals(2, firstRes.insertedCount)
        assertEquals(0, firstRes.skippedCount)

        // 第二次插入包含 1 条重复 + 1 条新记录
        val batch2 = listOf(
            sampleRecord(GameId.HSR, ServerChannel.CN_OFFICIAL, "100012345", "1002", "希儿", 5, 1700000000000L, sortOrder = 1),
            sampleRecord(GameId.HSR, ServerChannel.CN_OFFICIAL, "100012345", "1003", "布洛妮娅", 5, 1700000010000L, sortOrder = 0)
        )
        val secondRes = repository.insertRecordsIncremental(
            gameId = GameId.HSR,
            channel = ServerChannel.CN_OFFICIAL,
            uid = "100012345",
            records = batch2,
            source = SyncSource.OFFICIAL_SYNC
        )
        assertEquals(1, secondRes.insertedCount)
        assertEquals(1, secondRes.skippedCount)

        val ordered = repository.getRecordsAscending(GameId.HSR, ServerChannel.CN_OFFICIAL, "100012345")
        assertEquals(listOf("1001", "1002", "1003"), ordered.map { it.recordId })
    }

    @Test
    fun sameRecordIdAcrossDifferentChannelsOrGames_doesNotCollide() = runTest {
        val akOfficial = sampleRecord(GameId.ARKNIGHTS, ServerChannel.CN_OFFICIAL, "8888", "rec_1", "维什戴尔", 6, 1700000000000L)
        val akBili = sampleRecord(GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, "8888", "rec_1", "逻各斯", 6, 1700000000000L)

        val res1 = repository.insertRecordsIncremental(
            GameId.ARKNIGHTS, ServerChannel.CN_OFFICIAL, "8888", listOf(akOfficial), SyncSource.OFFICIAL_SYNC
        )
        val res2 = repository.insertRecordsIncremental(
            GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, "8888", listOf(akBili), SyncSource.OFFICIAL_SYNC
        )

        assertEquals(1, res1.insertedCount)
        assertEquals(1, res2.insertedCount)
        assertEquals("维什戴尔", repository.getRecordsAscending(GameId.ARKNIGHTS, ServerChannel.CN_OFFICIAL, "8888").single().itemName)
        assertEquals("逻各斯", repository.getRecordsAscending(GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, "8888").single().itemName)
    }

    @Test
    fun sharedHypergryphVendor_linksArknightsAndEndfield_andLogoutKeepsRecords() = runTest {
        val vendor = repository.upsertVendorAccount(
            vendorType = VendorType.HYPERGRYPH,
            externalAccountId = "hg_uid_999",
            displayLabel = "138****8888",
            authMethod = AuthMethod.HG_SMS,
            credentialPayload = VendorCredentialPayload(primaryToken = "hg_secret_token")
        )
        assertNotNull(repository.getVendorCredential(vendor.id))

        val akAccount = repository.upsertGameAccount(
            gameId = GameId.ARKNIGHTS,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "ak_1001",
            nickname = "博士",
            vendorAccountId = vendor.id
        )
        val efAccount = repository.upsertGameAccount(
            gameId = GameId.ENDFIELD,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "ef_2001",
            nickname = "管理员",
            vendorAccountId = vendor.id
        )

        assertEquals(vendor.id, akAccount.vendorAccountId)
        assertEquals(vendor.id, efAccount.vendorAccountId)

        repository.insertRecordsIncremental(
            GameId.ENDFIELD,
            ServerChannel.CN_OFFICIAL,
            "ef_2001",
            listOf(sampleRecord(GameId.ENDFIELD, ServerChannel.CN_OFFICIAL, "ef_2001", "seq_1", "佩丽卡", 6, 1700000000000L)),
            SyncSource.OFFICIAL_SYNC
        )

        // 清除登录凭证后，凭证消失但历史抽卡记录完整保留
        repository.clearVendorCredential(vendor.id)
        assertNull(repository.getVendorCredential(vendor.id))
        assertEquals(1, repository.getRecordsAscending(GameId.ENDFIELD, ServerChannel.CN_OFFICIAL, "ef_2001").size)
    }

    @Test
    fun switchActiveAccount_updatesOnlyTargetGame() = runTest {
        val acc1 = repository.upsertGameAccount(GameId.HSR, ServerChannel.CN_OFFICIAL, "1001", "大号")
        val acc2 = repository.upsertGameAccount(GameId.HSR, ServerChannel.CN_OFFICIAL, "1002", "小号", activateIfFirst = false)

        assertTrue(acc1.isActive)
        assertFalse(acc2.isActive)

        repository.switchActiveAccount(GameId.HSR, acc2.id)
        val active = repository.observeActiveAccount(GameId.HSR).first()
        assertEquals("1002", active?.uid)
    }

    private fun sampleRecord(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        recordId: String,
        itemName: String,
        rarity: Int,
        pulledAt: Long,
        sortOrder: Int = 0
    ) = GachaRecordEntity(
        gameId = gameId,
        serverChannel = channel,
        uid = uid,
        recordId = recordId,
        poolCategory = "EVENT_CHAR",
        rawPoolType = "11",
        poolId = "2001",
        poolName = "限定池",
        itemId = "item_$recordId",
        itemName = itemName,
        itemType = "角色",
        rarity = rarity,
        pulledAt = pulledAt,
        rawTimeText = "2026-01-01 12:00:00",
        sortOrder = sortOrder
    )

    private class InMemoryCredentialStore : CredentialStore {
        private val map = mutableMapOf<String, VendorCredentialPayload>()
        override fun saveCredential(credentialKey: String, payload: VendorCredentialPayload) {
            map[credentialKey] = payload
        }
        override fun getCredential(credentialKey: String): VendorCredentialPayload? = map[credentialKey]
        override fun removeCredential(credentialKey: String) {
            map.remove(credentialKey)
        }
        override fun hasCredential(credentialKey: String): Boolean = map.containsKey(credentialKey)
        override fun clearAll() = map.clear()
    }
}
