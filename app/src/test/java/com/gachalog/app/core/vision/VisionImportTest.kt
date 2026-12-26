package com.gachalog.app.core.vision

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.io.TimeFormatters
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class VisionImportTest {

    private lateinit var database: GachaLogDatabase
    private lateinit var credStore: InMemoryCredentialStore
    private lateinit var repository: GachaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, GachaLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        credStore = InMemoryCredentialStore()
        repository = GachaRepository(database, credStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun configStore_persistsDeepSeekPresetAndApiKeyInCredentialStore() {
        val store = VisionApiConfigStore(credStore)
        // 默认预选 DeepSeek deepseek-flash
        assertEquals(VisionProviderPresets.DEEPSEEK.id, store.getCurrentConfig().presetId)
        assertEquals("https://api.deepseek.com/v1", store.getCurrentConfig().baseUrl)
        assertEquals("deepseek-flash", store.getCurrentConfig().modelName)

        store.saveConfig(
            VisionApiConfig(
                presetId = VisionProviderPresets.DEEPSEEK.id,
                baseUrl = "https://api.deepseek.com/v1/",
                modelName = "deepseek-flash",
                apiKey = "sk-test-secret-123"
            )
        )

        val reloaded = VisionApiConfigStore(credStore).getCurrentConfig()
        assertEquals("https://api.deepseek.com/v1", reloaded.baseUrl)
        assertEquals("sk-test-secret-123", reloaded.apiKey)
        assertTrue(reloaded.isReady)
    }

    @Test
    fun openAiVisionClient_parsesMarkdownFencedJsonAndNormalizesPools() {
        val client = OpenAiVisionClient(OkHttpClient())
        val fenced = """
            好的，以下是识别到的《崩坏：星穹铁道》抽卡记录：
            ```json
            {
              "records": [
                {
                  "item_name": "流萤",
                  "rarity": 5,
                  "pool_category": "HSR_CHAR_EVENT",
                  "pool_name": "萤火虫之夏",
                  "time": "2026-06-01 12:30:00"
                },
                {
                  "item_name": "Saber",
                  "rarity": 5,
                  "pool_category": "联动角色",
                  "pool_name": "Fate联动角色跃迁",
                  "time": "2026-07-11 20:00:00"
                }
              ]
            }
            ```
        """.trimIndent()

        val parsed = client.parseModelOutput(fenced, GameId.HSR)
        assertEquals(2, parsed.size)
        assertEquals("流萤", parsed[0].itemName)
        assertEquals(PoolRulesRegistry.HSR_CHAR_EVENT, parsed[0].poolCategory)
        assertEquals("Saber", parsed[1].itemName)
        assertEquals(PoolRulesRegistry.HSR_COLLAB_CHAR, parsed[1].poolCategory)
    }

    @Test
    fun visionImportService_flagsOverlapDuplicatesAndCommitsOnlyVerifiedSelectedRows() = runTest {
        // 先在本地 DB 插入一条已存在的官方同步记录：2026-06-01 12:30:00 流萤 5★
        val existingTs = TimeFormatters.parseToEpochMillis("2026-06-01 12:30:00", 8)
        repository.insertRecordsIncremental(
            gameId = GameId.HSR,
            channel = ServerChannel.CN_OFFICIAL,
            uid = "10086",
            records = listOf(
                GachaRecordEntity(
                    gameId = GameId.HSR,
                    serverChannel = ServerChannel.CN_OFFICIAL,
                    uid = "10086",
                    recordId = "official_1001",
                    poolCategory = PoolRulesRegistry.HSR_CHAR_EVENT,
                    rawPoolType = "11",
                    poolName = "角色活动跃迁",
                    itemName = "流萤",
                    itemType = "角色",
                    rarity = 5,
                    pulledAt = existingTs,
                    rawTimeText = "2026-06-01 12:30:00"
                )
            ),
            source = SyncSource.OFFICIAL_SYNC
        )

        // Mock DeepSeek 视觉接口返回 2 条记录：1 条与本地 30 秒内重复（流萤），1 条新记录（黄泉）
        var requestAuthHeader = ""
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                requestAuthHeader = chain.request().header("Authorization").orEmpty()
                val responseJson = """
                    {
                      "choices": [
                        {
                          "message": {
                            "content": "{\"records\":[{\"item_name\":\"流萤\",\"rarity\":5,\"pool_category\":\"HSR_CHAR_EVENT\",\"time\":\"2026-06-01 12:30:30\"},{\"item_name\":\"黄泉\",\"rarity\":5,\"pool_category\":\"HSR_CHAR_EVENT\",\"time\":\"2026-04-01 10:00:00\"}]}"
                          }
                        }
                      ]
                    }
                """.trimIndent()
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(responseJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val configStore = VisionApiConfigStore(credStore).apply {
            saveConfig(
                VisionApiConfig(
                    presetId = VisionProviderPresets.DEEPSEEK.id,
                    baseUrl = "https://api.deepseek.com/v1",
                    modelName = "deepseek-flash",
                    apiKey = "sk-deepseek-unit-test"
                )
            )
        }
        val service = VisionImportService(
            configStore = configStore,
            visionClient = OpenAiVisionClient(mockHttp),
            repository = repository
        )

        // 1. 识别并生成预览报告（此时绝不会直接写入 Room！）
        val report = service.recognizePreparedSlices(
            base64Slices = listOf("ZmFrZV9qcGVnX3NsaWNl"),
            screenshotCount = 1,
            gameId = GameId.HSR,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "10086"
        ).getOrThrow()

        assertEquals("Bearer sk-deepseek-unit-test", requestAuthHeader)
        assertEquals(2, report.rows.size)
        assertNotNull(report.overlapWarningMessage)

        val dupRow = report.rows.first { it.itemName == "流萤" }
        assertTrue(dupRow.isDuplicateWarning)
        assertFalse(dupRow.selected) // 疑似重复默认取消勾选

        val freshRow = report.rows.first { it.itemName == "黄泉" }
        assertFalse(freshRow.isDuplicateWarning)
        assertTrue(freshRow.selected)

        // 确认预览阶段尚未写入数据库
        assertEquals(1, repository.getRecordsAscending(GameId.HSR, ServerChannel.CN_OFFICIAL, "10086").size)

        // 2. 用户人工确认后提交，应只写入新勾选的「黄泉」
        val commitRes = service.commitVerifiedRows(
            gameId = GameId.HSR,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "10086",
            rows = report.rows
        ).getOrThrow()
        assertEquals(1, commitRes.insertedCount)

        val allRecords = repository.getRecordsAscending(GameId.HSR, ServerChannel.CN_OFFICIAL, "10086")
        assertEquals(2, allRecords.size)
        assertTrue(allRecords.any { it.itemName == "黄泉" })

        // 3. 同一批已校对记录重复提交应幂等去重跳过
        val secondCommit = service.commitVerifiedRows(
            gameId = GameId.HSR,
            serverChannel = ServerChannel.CN_OFFICIAL,
            uid = "10086",
            rows = report.rows
        ).getOrThrow()
        assertEquals(0, secondCommit.insertedCount)
        assertEquals(1, secondCommit.skippedCount)
    }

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
