package com.gachalog.app.core.io

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import org.robolectric.annotation.Config
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class ImportExportCodecTest {

    private lateinit var database: GachaLogDatabase
    private lateinit var repository: GachaRepository
    private lateinit var manager: GachaImportExportManager

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, GachaLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = GachaRepository(database, DummyCredentialStore())
        manager = GachaImportExportManager(repository)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun uigfV4_roundTripAndLegacySrgfCompatibility_deduplicatesCleanly() = runTest {
        // 1. 先导入旧版 SRGF v1.0（星铁）
        val srgfV1 = """
            {
              "info": {
                "uid": "100861234",
                "lang": "zh-cn",
                "region_time_zone": 8,
                "srgf_version": "v1.0"
              },
              "list": [
                {
                  "gacha_id": "2024",
                  "gacha_type": "11",
                  "item_id": "1310",
                  "count": "1",
                  "time": "2026-05-01 20:00:00",
                  "name": "流萤",
                  "item_type": "角色",
                  "rank_type": "5",
                  "id": "1714564800000000001"
                },
                {
                  "gacha_id": "3024",
                  "gacha_type": "12",
                  "item_id": "23025",
                  "count": "1",
                  "time": "2026-05-01 20:01:00",
                  "name": "梦应归于何处",
                  "item_type": "光锥",
                  "rank_type": "5",
                  "id": "1714564800000000002"
                }
              ]
            }
        """.trimIndent()

        val firstImport = manager.importFromText(srgfV1)
        assertTrue(firstImport.detectedFormat.startsWith("SRGF"))
        assertEquals(2, firstImport.insertedCount)
        assertEquals(0, firstImport.skippedCount)

        // 2. 导出为标准 UIGF v4.0
        val exported = manager.exportAccount(
            gameId = GameId.HSR,
            channel = ServerChannel.CN_OFFICIAL,
            uid = "100861234",
            format = ExportFormat.UIGF_V4
        )
        assertTrue(exported.content.contains("\"version\": \"v4.0\""))
        assertTrue(exported.content.contains("\"hkrpg\""))
        assertTrue(exported.content.contains("\"uigf_gacha_type\": \"11\""))

        // 3. 重新导入导出的 UIGF v4.0 文件：应全部识别为重复并跳过
        val secondImport = manager.importFromText(exported.content)
        assertTrue(secondImport.detectedFormat.startsWith("UIGF"))
        assertEquals(0, secondImport.insertedCount)
        assertEquals(2, secondImport.skippedCount)
    }

    @Test
    fun arknightsCommunityTimestampJson_parsesZeroBasedRarityAndExportsCsv() = runTest {
        val akCommunityJson = """
            {
              "info": {
                "uid": "77889900",
                "nickName": "博士#1234",
                "channel": "2"
              },
              "data": {
                "1730000000": {
                  "p": "限定寻访·庆典",
                  "c": [
                    ["芬", 2, false],
                    ["维什戴尔", 5, true]
                  ]
                }
              }
            }
        """.trimIndent()

        val res = manager.importFromText(akCommunityJson)
        assertEquals(2, res.insertedCount)

        val records = repository.getRecordsAscending(GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, "77889900")
        assertEquals(2, records.size)
        assertEquals("芬", records[0].itemName)
        assertEquals(3, records[0].rarity) // 0-based 2 -> 3★
        assertEquals("维什戴尔", records[1].itemName)
        assertEquals(6, records[1].rarity) // 0-based 5 -> 6★
        assertEquals(PoolRulesRegistry.AK_LIMITED, records[1].poolCategory)

        // 导出 CSV 再回导验证幂等性与 UTF-8 BOM
        val csvPayload = manager.exportAccount(
            gameId = GameId.ARKNIGHTS,
            channel = ServerChannel.CN_BILIBILI,
            uid = "77889900",
            format = ExportFormat.CSV
        )
        assertTrue(csvPayload.content.startsWith("\uFEFF"))
        assertTrue(csvPayload.content.contains("维什戴尔"))

        val reimportCsv = manager.importFromText(csvPayload.content)
        assertEquals(0, reimportCsv.insertedCount)
        assertEquals(2, reimportCsv.skippedCount)
    }

    @Test
    fun endfieldCommunityJson_parsesCharAndWeaponPoolsAndExportsBackupJson() = runTest {
        val endfieldJson = """
            {
              "uid": "556677",
              "data": {
                "char": [
                  {
                    "seqId": "10001",
                    "poolId": "special_01",
                    "poolName": "熔火特许寻访",
                    "poolType": "E_CharacterGachaPoolType_Special",
                    "charId": "chr_001",
                    "charName": "莱万汀",
                    "rarity": 6,
                    "isFree": false,
                    "isNew": true,
                    "gachaTs": "1768000000000"
                  }
                ],
                "weapon": [
                  {
                    "seqId": "20001",
                    "poolId": "weap_01",
                    "poolName": "武库申领·焰刃",
                    "poolType": "weapon",
                    "weaponId": "wpn_001",
                    "weaponName": "熔铸之剑",
                    "rarity": 6,
                    "isFree": false,
                    "gachaTs": "1768000010000"
                  }
                ]
              }
            }
        """.trimIndent()

        val res = manager.importFromText(endfieldJson)
        assertEquals(2, res.insertedCount)

        val records = repository.getRecordsAscending(GameId.ENDFIELD, ServerChannel.CN_OFFICIAL, "556677")
        assertEquals(2, records.size)
        assertEquals(PoolRulesRegistry.EF_CHAR_EVENT, records[0].poolCategory)
        assertEquals(PoolRulesRegistry.EF_WEAPON, records[1].poolCategory)

        val backup = manager.exportAccount(
            gameId = GameId.ENDFIELD,
            channel = ServerChannel.CN_OFFICIAL,
            uid = "556677",
            format = ExportFormat.HYPERGRYPH_JSON
        )
        assertTrue(backup.content.contains(HypergryphJsonCodec.SCHEMA_VERSION))

        val reimport = manager.importFromText(backup.content)
        assertEquals(0, reimport.insertedCount)
        assertEquals(2, reimport.skippedCount)
    }

    private class DummyCredentialStore : CredentialStore {
        private val data = mutableMapOf<String, VendorCredentialPayload>()
        override fun saveCredential(credentialKey: String, payload: VendorCredentialPayload) { data[credentialKey] = payload }
        override fun getCredential(credentialKey: String): VendorCredentialPayload? = data[credentialKey]
        override fun removeCredential(credentialKey: String) { data.remove(credentialKey) }
        override fun hasCredential(credentialKey: String): Boolean = data.containsKey(credentialKey)
        override fun clearAll() = data.clear()
    }
}
