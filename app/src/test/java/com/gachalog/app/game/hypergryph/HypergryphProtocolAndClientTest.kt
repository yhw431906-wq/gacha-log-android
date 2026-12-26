package com.gachalog.app.game.hypergryph

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.flow.first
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
class HypergryphProtocolAndClientTest {

    private lateinit var database: GachaLogDatabase
    private lateinit var memoryCredStore: InMemoryCredentialStore
    private lateinit var repository: GachaRepository

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        database = Room.inMemoryDatabaseBuilder(context, GachaLogDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        memoryCredStore = InMemoryCredentialStore()
        repository = GachaRepository(database, memoryCredStore)
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun passportClient_handlesCaptchaAndParsesArknightsAndEndfieldBindings() = runTest {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url
                val path = url.encodedPath
                val responseBuilder = Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")

                val body = when {
                    path.endsWith("/user/auth/v1/token_by_phone_password") -> {
                        // 返回极验 v4 人机验证挑战
                        """{"status":1001,"msg":"需要安全验证","data":{"captcha":{"geetestId":"hg_gt4_id","riskType":"slide"}}}"""
                    }
                    path.endsWith("/user/oauth2/v2/grant") -> {
                        """{"status":0,"msg":"OK","data":{"token":"oauth_token_123"}}"""
                    }
                    path.endsWith("/account/binding/v1/binding_list") && url.queryParameter("appCode") == "arknights" -> {
                        """
                        {
                          "status": 0,
                          "data": {
                            "list": [
                              {
                                "appCode": "arknights",
                                "bindingList": [
                                  { "uid": "88001122", "nickName": "博士官服", "channelMasterId": "1", "channelName": "官服", "isOfficial": true },
                                  { "uid": "99002233", "nickName": "博士B服", "channelMasterId": "2", "channelName": "bilibili", "isOfficial": false }
                                ]
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    path.endsWith("/account/binding/v1/binding_list") && url.queryParameter("appCode") == "endfield" -> {
                        """
                        {
                          "status": 0,
                          "data": {
                            "list": [
                              {
                                "appCode": "endfield",
                                "bindingList": [
                                  {
                                    "channelMasterId": "1",
                                    "channelName": "官服",
                                    "isOfficial": true,
                                    "roles": [
                                      { "roleId": "500123456", "nickname": "管理员A", "serverId": "1", "serverName": "官服" }
                                    ]
                                  }
                                ]
                              }
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    path.endsWith("/account/binding/v1/u8_token_by_uid") -> {
                        """{"status":0,"data":{"token":"u8_tok_xyz"}}"""
                    }
                    path.endsWith("/user/api/role/login") -> {
                        responseBuilder.addHeader("Set-Cookie", "ak-user-center=cookie_ak_999; Path=/; HttpOnly")
                        """{"code":0,"msg":"ok","data":{"uid":"88001122","token":"role_tok_777"}}"""
                    }
                    else -> """{"status":0,"data":{}}"""
                }

                responseBuilder
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val client = HypergryphPassportClient(mockHttp)

        // 1. 密码登录触发极验 v4
        val loginRes = client.loginByPassword("13800138000", "secret_pwd")
        assertTrue(loginRes is HgLoginResult.CaptchaRequired)
        val challenge = (loginRes as HgLoginResult.CaptchaRequired).challenge
        assertTrue(challenge.useV4)
        assertEquals("hg_gt4_id", challenge.gt)

        // 2. OAuth grant
        val oauth = client.grantOAuthToken("hg_main_token").getOrThrow()
        assertEquals("oauth_token_123", oauth)

        // 3. 方舟角色绑定解析（官服 + B服）
        val akRoles = client.getBoundRoles(oauth, GameId.ARKNIGHTS).getOrThrow()
        assertEquals(2, akRoles.size)
        assertEquals(ServerChannel.CN_OFFICIAL, akRoles[0].serverChannel)
        assertEquals("88001122", akRoles[0].uid)
        assertEquals(ServerChannel.CN_BILIBILI, akRoles[1].serverChannel)
        assertEquals("99002233", akRoles[1].uid)

        // 4. 终末地嵌套 roles[] 绑定解析
        val efRoles = client.getBoundRoles(oauth, GameId.ENDFIELD).getOrThrow()
        assertEquals(1, efRoles.size)
        assertEquals("500123456", efRoles[0].uid)
        assertEquals("管理员A", efRoles[0].nickname)
        assertEquals("1", efRoles[0].serverId)

        // 5. u8_token + role/login 提取 ak-user-center Cookie 与 x-role-token
        val u8 = client.getU8TokenByUid(oauth, "88001122").getOrThrow()
        assertEquals("u8_tok_xyz", u8)
        val akSession = client.loginArknightsRole(u8, "88001122", "博士官服").getOrThrow()
        assertEquals("cookie_ak_999", akSession.akUserCenterCookie)
        assertEquals("role_tok_777", akSession.roleToken)
    }

    @Test
    fun arknightsGachaClient_paginatesNormalizesZeroBasedRarityAndPassesBilibiliChannel() = runTest {
        val seenQueries = mutableListOf<String>()

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url
                seenQueries.add(url.toString())
                assertEquals("ak-user-center=bili_cookie_1", chain.request().header("Cookie"))
                assertEquals("bili_role_tok", chain.request().header("x-role-token"))
                assertEquals("2", url.queryParameter("channelMasterId"))

                val body = when {
                    url.encodedPath.endsWith("/inquiry/gacha/cate") -> {
                        """{"code":0,"data":[{"id":"fes_2026","name":"春节限定寻访"},{"id":"classic","name":"中坚寻访"}]}"""
                    }
                    url.queryParameter("category") == "fes_2026" && url.queryParameter("gachaTs") == null -> {
                        """
                        {
                          "code": 0,
                          "data": {
                            "hasMore": true,
                            "list": [
                              {"poolId":"LIMITED_2026","poolName":"岁时限定寻访","charId":"char_001","charName":"维什戴尔","rarity":5,"isNew":true,"gachaTs":"1770697079082","pos":1},
                              {"poolId":"LIMITED_2026","poolName":"岁时限定寻访","charId":"char_002","charName":"芬","rarity":2,"isNew":false,"gachaTs":"1770697079082","pos":0}
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    url.queryParameter("category") == "fes_2026" && url.queryParameter("gachaTs") == "1770697079082" -> {
                        // 第 2 页只有已存在记录 -> 增量早停
                        """
                        {
                          "code": 0,
                          "data": {
                            "hasMore": true,
                            "list": [
                              {"poolId":"LIMITED_2026","poolName":"岁时限定寻访","charId":"char_003","charName":"克洛丝","rarity":2,"isNew":false,"gachaTs":"1770697000000","pos":0}
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    url.queryParameter("category") == "classic" -> {
                        """
                        {
                          "code": 0,
                          "data": {
                            "hasMore": false,
                            "list": [
                              {"poolId":"CLASSIC_01","poolName":"中坚寻访","charId":"char_103_angel","charName":"能天使","rarity":5,"isNew":false,"gachaTs":"1770500000000","pos":0}
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"code":0,"data":{"hasMore":false,"list":[]}}"""
                }

                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val akClient = ArknightsGachaClient(mockHttp, minDelayMs = 0L, maxDelayMs = 0L)
        val biliSession = ArknightsWebSession(
            uid = "99002233",
            nickname = "B服博士",
            serverChannel = ServerChannel.CN_BILIBILI,
            akUserCenterCookie = "bili_cookie_1",
            roleToken = "bili_role_tok"
        )

        val records = akClient.fetchAllRecords(
            session = biliSession,
            incremental = true,
            existsLocally = { recId -> recId == "ak_LIMITED_2026_1770697000000_0" }
        ).getOrThrow()

        // 应正确归一化 0-based (5 -> 6★, 2 -> 3★) 且只拉取 2 页限定池（因第 2 页全已存在而增量早停）+ 1 页中坚池
        assertEquals(4, records.size)
        val sixStarLimited = records.first { it.itemName == "维什戴尔" }
        assertEquals(6, sixStarLimited.rarity)
        assertEquals(PoolRulesRegistry.AK_LIMITED, sixStarLimited.poolCategory)
        assertEquals(ServerChannel.CN_BILIBILI, sixStarLimited.serverChannel)

        val threeStar = records.first { it.itemName == "芬" }
        assertEquals(3, threeStar.rarity)

        val classicSix = records.first { it.itemName == "能天使" }
        assertEquals(PoolRulesRegistry.AK_CLASSIC, classicSix.poolCategory)
        assertEquals(6, classicSix.rarity)

        // 确认未请求限定池第 3 页
        assertFalse(seenQueries.any { it.contains("1770697000000") })
    }

    @Test
    fun endfieldClientAndUrlParser_fetchCharWithIsFreeAndWeaponPools() = runTest {
        val parsed = EndfieldUrlParser.parse(
            "https://ef-webview.hypergryph.com/page/gacha?lang=zh-cn&token=ef_u8_tok_99&server_id=1"
        ).getOrThrow()
        assertEquals("ef_u8_tok_99", parsed.u8Token)
        assertEquals("1", parsed.serverId)

        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url
                val path = url.encodedPath
                val body = when {
                    path.endsWith("/api/record/char/meta") -> {
                        """{"code":0,"data":{"list":[{"poolType":"E_CharacterGachaPoolType_Special","poolName":"特许寻访"}]}}"""
                    }
                    path.endsWith("/api/record/char") && url.queryParameter("pool_type") == "E_CharacterGachaPoolType_Special" -> {
                        if (url.queryParameter("seq_id") == null) {
                            """
                            {
                              "code": 0,
                              "data": {
                                "hasMore": true,
                                "list": [
                                  {"seqId":"1002","poolId":"ef_sp_01","poolName":"熔火铸魂","charId":"chr_001","charName":"莱万汀","rarity":6,"isFree":false,"isNew":true,"gachaTs":"1771000002000"},
                                  {"seqId":"1001","poolId":"ef_sp_01","poolName":"熔火铸魂","charId":"chr_002","charName":"佩丽卡","rarity":5,"isFree":true,"isNew":false,"gachaTs":"1771000001000"}
                                ]
                              }
                            }
                            """.trimIndent()
                        } else {
                            """{"code":0,"data":{"hasMore":false,"list":[]}}"""
                        }
                    }
                    path.endsWith("/api/record/weapon/pool") -> {
                        """{"code":0,"data":{"list":[{"poolId":"weap_01","poolName":"熔铸武库"}]}}"""
                    }
                    path.endsWith("/api/record/weapon") && url.queryParameter("pool_id") == "weap_01" -> {
                        """
                        {
                          "code": 0,
                          "data": {
                            "hasMore": false,
                            "list": [
                              {"seqId":"2001","poolId":"weap_01","poolName":"熔铸武库","weaponId":"wpn_001","weaponName":"炽焰长刃","rarity":6,"isFree":false,"isNew":true,"gachaTs":"1771000005000"}
                            ]
                          }
                        }
                        """.trimIndent()
                    }
                    else -> """{"code":0,"data":{"hasMore":false,"list":[]}}"""
                }
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(body.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val efClient = EndfieldGachaClient(mockHttp, minDelayMs = 0L, maxDelayMs = 0L)
        val records = efClient.fetchAllRecords(
            uid = "500123456",
            u8Token = parsed.u8Token,
            serverId = parsed.serverId,
            incremental = false
        ).getOrThrow()

        assertEquals(3, records.size)
        val freePull = records.first { it.itemName == "佩丽卡" }
        assertTrue(freePull.isFree)
        assertEquals(PoolRulesRegistry.EF_CHAR_EVENT, freePull.poolCategory)

        val weaponPull = records.first { it.itemName == "炽焰长刃" }
        assertEquals(PoolRulesRegistry.EF_WEAPON, weaponPull.poolCategory)
        assertEquals("武器", weaponPull.itemType)
        assertEquals(6, weaponPull.rarity)
    }

    @Test
    fun hypergryphSyncService_sharesSinglePassportAcrossArknightsAndEndfield() = runTest {
        val mockHttp = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url
                val path = url.encodedPath
                val builder = Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")

                val body = when {
                    path.endsWith("/user/oauth2/v2/grant") -> """{"status":0,"data":{"token":"shared_oauth_tok"}}"""
                    path.endsWith("/account/binding/v1/binding_list") && url.queryParameter("appCode") == "arknights" ->
                        """{"status":0,"data":{"list":[{"appCode":"arknights","bindingList":[{"uid":"112233","nickName":"双游博士","channelMasterId":"1","isOfficial":true}]}]}}"""
                    path.endsWith("/account/binding/v1/binding_list") && url.queryParameter("appCode") == "endfield" ->
                        """{"status":0,"data":{"list":[{"appCode":"endfield","bindingList":[{"channelMasterId":"1","isOfficial":true,"roles":[{"roleId":"778899","nickname":"双游管理员","serverId":"1"}]}]}]}}"""
                    path.endsWith("/account/binding/v1/u8_token_by_uid") -> """{"status":0,"data":{"token":"u8_shared"}}"""
                    path.endsWith("/user/api/role/login") -> {
                        builder.addHeader("Set-Cookie", "ak-user-center=ak_sess_ok; Path=/")
                        """{"code":0,"data":{"uid":"112233","token":"role_ok"}}"""
                    }
                    path.endsWith("/inquiry/gacha/cate") -> """{"code":0,"data":[{"id":"normal","name":"标准寻访"}]}"""
                    path.endsWith("/inquiry/gacha/history") ->
                        """{"code":0,"data":{"hasMore":false,"list":[{"poolId":"STD_1","poolName":"标准寻访","charId":"c1","charName":"银灰","rarity":5,"isNew":true,"gachaTs":"1771000100000","pos":0}]}}"""
                    path.endsWith("/api/record/char/meta") ->
                        """{"code":0,"data":{"list":[{"poolType":"E_CharacterGachaPoolType_Special","poolName":"特许寻访"}]}}"""
                    path.endsWith("/api/record/char") && url.queryParameter("pool_type") == "E_CharacterGachaPoolType_Special" ->
                        """{"code":0,"data":{"hasMore":false,"list":[{"seqId":"501","poolId":"ef_p1","poolName":"特许寻访","charId":"e1","charName":"陈千语","rarity":6,"isFree":false,"isNew":true,"gachaTs":"1771000200000"}]}}"""
                    path.endsWith("/api/record/weapon/pool") -> """{"code":0,"data":{"list":[]}}"""
                    else -> """{"code":0,"data":{"hasMore":false,"list":[]}}"""
                }
                builder.body(body.toResponseBody("application/json".toMediaType())).build()
            })
            .build()

        val syncService = HypergryphSyncService(
            passportClient = HypergryphPassportClient(mockHttp),
            arknightsClient = ArknightsGachaClient(mockHttp, minDelayMs = 0L, maxDelayMs = 0L),
            endfieldClient = EndfieldGachaClient(mockHttp, minDelayMs = 0L, maxDelayMs = 0L),
            repository = repository
        )

        val summary = syncService.bindHypergryphSessionAndSync(
            session = HypergryphPassportSession(
                hgToken = "hg_master_token_abc",
                accountLabel = "138****8000",
                accountId = "hg_uid_01"
            ),
            authMethod = AuthMethod.HG_PASSWORD,
            syncArknights = true,
            syncEndfield = true
        ).getOrThrow()

        assertEquals(2, summary.syncedRolesCount)
        assertEquals(listOf(GameId.ARKNIGHTS, GameId.ENDFIELD), summary.syncedGames)
        assertEquals(2, summary.insertedCount)

        // 验证两款游戏角色共用同一个 VendorAccountEntity！
        val vendors = repository.observeVendorAccounts().first()
        assertEquals(1, vendors.size)
        val allAccounts = repository.observeAllGameAccounts().first()
        assertEquals(2, allAccounts.size)
        assertTrue(allAccounts.all { it.vendorAccountId == vendors[0].id })

        // 验证本地加密仓库里仅保存 token，不包含任何密码字段
        val savedCred = repository.getVendorCredential(vendors[0].id)
        assertNotNull(savedCred)
        assertEquals("hg_master_token_abc", savedCred!!.primaryToken)

        // 再次通过 syncLinkedAccount 对终末地执行增量同步，应幂等去重跳过
        val efAccount = allAccounts.first { it.gameId == GameId.ENDFIELD }
        val resync = syncService.syncLinkedAccount(efAccount, incremental = true).getOrThrow()
        assertEquals(0, resync.insertedCount)
        assertEquals(1, resync.skippedCount)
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
