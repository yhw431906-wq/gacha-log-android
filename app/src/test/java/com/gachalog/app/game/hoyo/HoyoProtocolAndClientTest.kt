package com.gachalog.app.game.hoyo

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class HoyoProtocolAndClientTest {

    @Test
    fun dsAndRsaAndAigis_matchOfficialAlgorithms() {
        val ds1 = HoyoCryptoAndDs.generateDs1(
            salt = "testSalt",
            timestampSec = 1700000000L,
            randomStr = "AbCd12"
        )
        val expectedHash = HoyoCryptoAndDs.md5Hex("salt=testSalt&t=1700000000&r=AbCd12")
        assertEquals("1700000000,AbCd12,$expectedHash", ds1)

        // DS2 会自动按参数名升序排序 query
        val ds2 = HoyoCryptoAndDs.generateDs2(
            salt = "s4x",
            body = "",
            query = "server=prod_gf_cn&role_id=10001",
            timestampSec = 1700000000L,
            randomInt = 123456
        )
        val expectedDs2Hash = HoyoCryptoAndDs.md5Hex("salt=s4x&t=1700000000&r=123456&b=&q=role_id=10001&server=prod_gf_cn")
        assertEquals("1700000000,123456,$expectedDs2Hash", ds2)

        // RSA-1024 公钥加密输出 128 字节 -> Base64 长度 172
        val encrypted = HoyoCryptoAndDs.encryptCnPassportField("13800138000")
        assertEquals(128, Base64.getDecoder().decode(encrypted).size)

        // x-rpc-aigis 格式：session_id;base64(json)
        val aigis = HoyoCryptoAndDs.formatAigisHeader("sess_99", """{"pass_token":"ok"}""")
        assertTrue(aigis.startsWith("sess_99;"))
        val decoded = String(Base64.getDecoder().decode(aigis.substringAfter(";")), Charsets.UTF_8)
        assertEquals("""{"pass_token":"ok"}""", decoded)
    }

    @Test
    fun parseAigisChallenge_handlesBothGeetestV4AndV3() {
        val client = MiyoushePassportClient(OkHttpClient())

        val v4Header = """{"session_id":"sid_v4","data":"{\"gt\":\"gt_id_4\",\"use_v4\":true,\"risk_type\":\"slide\",\"new_captcha\":1}"}"""
        val c4 = client.parseAigisChallenge(v4Header)
        assertNotNull(c4)
        assertTrue(c4!!.useV4)
        assertEquals("sid_v4", c4.sessionId)
        assertEquals("gt_id_4", c4.gt)

        val v3Header = """{"session_id":"sid_v3","data":{"gt":"gt_id_3","challenge":"ch_123","new_captcha":1}}"""
        val c3 = client.parseAigisChallenge(v3Header)
        assertNotNull(c3)
        assertFalse(c3!!.useV4)
        assertEquals("ch_123", c3.challenge)
    }

    @Test
    fun urlParser_extractsAuthKeyAndGameBizForHsrGenshinAndZzz() {
        val pastedHsr = """
            复制的日志：
            https://public-operation-hkrpg.mihoyo.com/common/gacha_record/api/getGachaLog?authkey_ver=1&sign_type=2&authkey=abc%2B123%3D%3D&game_biz=hkrpg_cn&region=prod_gf_cn&lang=zh-cn#/log
        """.trimIndent()

        val parsed = HoyoUrlParser.parse(pastedHsr).getOrThrow()
        assertEquals(GameId.HSR, parsed.gameConfig.gameId)
        assertEquals("abc+123==", parsed.authKey)
        assertEquals("hkrpg_cn", parsed.gameBiz)
        assertEquals("prod_gf_cn", parsed.region)
        assertEquals("https://public-operation-hkrpg.mihoyo.com/common/gacha_record/api", parsed.apiBaseUrl)

        val parsedGenshin = HoyoUrlParser.parse(
            "https://public-operation-hk4e.mihoyo.com/gacha_info/api/getGachaLog?authkey=xyz&game_biz=hk4e_cn"
        ).getOrThrow()
        assertEquals(GameId.GENSHIN, parsedGenshin.gameConfig.gameId)

        val parsedZzz = HoyoUrlParser.parse(
            "https://public-operation-nap.mihoyo.com/common/gacha_record/api/getGachaLog?authkey=napkey&game_biz=nap_cn"
        ).getOrThrow()
        assertEquals(GameId.ZZZ, parsedZzz.gameConfig.gameId)

        assertTrue(HoyoUrlParser.parse("https://example.com/no_authkey").isFailure)
    }

    @Test
    fun hoyoGachaClient_paginatesRegularAndCollabEndpointsAndStopsIncrementally() = runTest {
        val requestedEndpoints = mutableListOf<String>()

        val mockClient = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val url = chain.request().url
                val path = url.encodedPath.substringAfterLast("/")
                val gachaType = url.queryParameter("gacha_type").orEmpty()
                val page = url.queryParameter("page")?.toIntOrNull() ?: 1
                requestedEndpoints.add("$path:$gachaType:p$page")

                val jsonBody = when {
                    path == "getGachaLog" && gachaType == "11" && page == 1 -> {
                        // 返回满 20 条（包含 1 条新记录 + 19 条已存在记录）
                        val items = (1..20).joinToString(",") { idx ->
                            val id = if (idx == 1) "900020" else "9000${20 - idx}"
                            """{"uid":"10086","gacha_id":"2045","gacha_type":"11","item_id":"1310","count":"1","time":"2026-06-01 12:00:00","name":"流萤","lang":"zh-cn","item_type":"角色","rank_type":"5","id":"$id"}"""
                        }
                        """{"retcode":0,"message":"OK","data":{"region_time_zone":8,"list":[$items]}}"""
                    }
                    path == "getGachaLog" && gachaType == "11" && page == 2 -> {
                        // 第 2 页全部已存在 -> 应触发增量早停，不会再请求第 3 页
                        val items = (1..20).joinToString(",") { idx ->
                            """{"uid":"10086","gacha_id":"2045","gacha_type":"11","item_id":"1001","count":"1","time":"2026-05-01 12:00:00","name":"三月七","lang":"zh-cn","item_type":"角色","rank_type":"4","id":"8000$idx"}"""
                        }
                        """{"retcode":0,"message":"OK","data":{"region_time_zone":8,"list":[$items]}}"""
                    }
                    path == "getLdGachaLog" && gachaType == "21" && page == 1 -> {
                        """{"retcode":0,"message":"OK","data":{"region_time_zone":8,"list":[{"uid":"10086","gacha_id":"2101","gacha_type":"21","item_id":"1999","count":"1","time":"2026-06-02 10:00:00","name":"联动角色","lang":"zh-cn","item_type":"角色","rank_type":"5","id":"990001"}]}}"""
                    }
                    else -> """{"retcode":0,"message":"OK","data":{"region_time_zone":8,"list":[]}}"""
                }

                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(jsonBody.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val gachaClient = HoyoGachaClient(
            okHttpClient = mockClient,
            minDelayMs = 0L,
            maxDelayMs = 0L
        )

        val result = gachaClient.fetchAllPools(
            config = HoyoGameRegistry.hsrConfig,
            authKey = "mock_key",
            incremental = true,
            existsLocally = { _, recId -> recId != "900020" && recId != "990001" }
        ).getOrThrow()

        assertEquals("10086", result.discoveredUid)
        // 验证星铁联动池 21/22 正确走了 getLdGachaLog
        assertTrue(requestedEndpoints.contains("getLdGachaLog:21:p1"))
        assertTrue(requestedEndpoints.contains("getLdGachaLog:22:p1"))
        // 验证角色池 11 在第 2 页全部已存在后早停，未请求 p3
        assertTrue(requestedEndpoints.contains("getGachaLog:11:p2"))
        assertFalse(requestedEndpoints.contains("getGachaLog:11:p3"))
        // 联动角色被正确归入 HSR_COLLAB_CHAR
        assertTrue(result.records.any { it.recordId == "990001" && it.poolCategory == PoolRulesRegistry.HSR_COLLAB_CHAR })
    }
}
