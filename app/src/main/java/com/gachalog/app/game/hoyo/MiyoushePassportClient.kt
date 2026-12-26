package com.gachalog.app.game.hoyo

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.UUID

/**
 * 极验人机验证挑战参数（由官方风控头 x-rpc-aigis 返回，弹窗加载官方验证页供用户手动完成）
 */
data class GeetestChallenge(
    val sessionId: String,
    val useV4: Boolean,
    val gt: String,
    val challenge: String = "",
    val riskType: String = "slide",
    val newCaptcha: Int = 1
)

sealed class SmsSendResult {
    data object Sent : SmsSendResult()
    data class CaptchaRequired(val challenge: GeetestChallenge) : SmsSendResult()
    data class Error(val code: Int, val message: String) : SmsSendResult()
}

data class MiyousheSession(
    val aid: String,
    val mid: String,
    val stoken: String,
    val maskedMobile: String,
    val deviceId: String
)

sealed class SmsLoginResult {
    data class Success(val session: MiyousheSession) : SmsLoginResult()
    data class CaptchaRequired(val challenge: GeetestChallenge) : SmsLoginResult()
    data class Error(val code: Int, val message: String) : SmsLoginResult()
}

data class QrCodeSession(
    val url: String,
    val ticket: String,
    val deviceId: String,
    val appId: String
)

sealed class QrPollStatus {
    data object WaitingScan : QrPollStatus()
    data object ScannedWaitingConfirm : QrPollStatus()
    data object Expired : QrPollStatus()
    data class Confirmed(val uid: String, val gameToken: String) : QrPollStatus()
    data class Error(val message: String) : QrPollStatus()
}

data class HoyoGameRole(
    val gameBiz: String,
    val region: String,
    val gameUid: String,
    val nickname: String,
    val level: Int,
    val regionName: String
)

data class AuthKeyResult(
    val authKey: String,
    val authKeyVer: Int,
    val signType: Int
)

/**
 * 米哈游通行证 / 米游社官方接口客户端：
 * 1. 手机号 + 短信验证码登录（触发风控返回 GeetestChallenge 供官方 WebView 完成）→ 获取 stoken
 * 2. 米游社 App 扫码登录（fetch → query → game_token 换取 stoken）
 * 3. stoken → 查询绑定游戏角色 UID → genAuthKey 获取临时 authkey
 */
class MiyoushePassportClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val jsonMediaType = "application/json; charset=utf-8".toMediaType()

    /**
     * 发送短信验证码
     */
    suspend fun sendMobileCaptcha(
        mobile: String,
        deviceId: String = newDeviceId(),
        areaCode: String = "+86",
        aigisHeader: String? = null
    ): SmsSendResult = withContext(Dispatchers.IO) {
        val bodyObj = buildJsonObject {
            put("area_code", HoyoCryptoAndDs.encryptCnPassportField(areaCode))
            put("mobile", HoyoCryptoAndDs.encryptCnPassportField(mobile.trim()))
        }
        val bodyStr = bodyObj.toString()

        val reqBuilder = Request.Builder()
            .url("https://passport-api.miyoushe.com/account/ma-cn-verifier/verifier/createLoginCaptcha")
            .post(bodyStr.toRequestBody(jsonMediaType))
            .applyCnPassportHeaders(deviceId = deviceId, ds = HoyoCryptoAndDs.generateDs1(HoyoCryptoAndDs.SALT_CN_SIGNIN))
        if (!aigisHeader.isNullOrBlank()) {
            reqBuilder.header("x-rpc-aigis", aigisHeader)
        }

        runCatching {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(rawBody).jsonObject
                val retcode = root.int("retcode") ?: -1
                val message = root.string("message").orEmpty()

                if (retcode == 0) {
                    SmsSendResult.Sent
                } else if (retcode == -3101) {
                    val aigisRaw = resp.header("x-rpc-aigis").orEmpty()
                    val challenge = parseAigisChallenge(aigisRaw)
                    if (challenge != null) {
                        SmsSendResult.CaptchaRequired(challenge)
                    } else {
                        SmsSendResult.Error(retcode, "触发人机验证但解析挑战参数失败")
                    }
                } else {
                    SmsSendResult.Error(retcode, message.ifBlank { "发送短信失败 ($retcode)" })
                }
            }
        }.getOrElse { err ->
            SmsSendResult.Error(-1, "网络异常：${err.message}")
        }
    }

    /**
     * 使用手机号 + 短信验证码登录并获取 stoken
     */
    suspend fun loginByMobileCaptcha(
        mobile: String,
        captcha: String,
        deviceId: String,
        areaCode: String = "+86",
        aigisHeader: String? = null
    ): SmsLoginResult = withContext(Dispatchers.IO) {
        val bodyObj = buildJsonObject {
            put("area_code", HoyoCryptoAndDs.encryptCnPassportField(areaCode))
            put("mobile", HoyoCryptoAndDs.encryptCnPassportField(mobile.trim()))
            put("captcha", captcha.trim())
        }
        val bodyStr = bodyObj.toString()

        val reqBuilder = Request.Builder()
            .url("https://passport-api.miyoushe.com/account/ma-cn-passport/app/loginByMobileCaptcha")
            .post(bodyStr.toRequestBody(jsonMediaType))
            .applyCnAppPassportHeaders(deviceId = deviceId, body = bodyStr)
        if (!aigisHeader.isNullOrBlank()) {
            reqBuilder.header("x-rpc-aigis", aigisHeader)
        }

        runCatching {
            okHttpClient.newCall(reqBuilder.build()).execute().use { resp ->
                val rawBody = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(rawBody).jsonObject
                val retcode = root.int("retcode") ?: -1
                val message = root.string("message").orEmpty()

                if (retcode == -3101) {
                    val challenge = parseAigisChallenge(resp.header("x-rpc-aigis").orEmpty())
                    return@use if (challenge != null) {
                        SmsLoginResult.CaptchaRequired(challenge)
                    } else {
                        SmsLoginResult.Error(retcode, "需要人机验证但参数解析失败")
                    }
                }

                if (retcode != 0) {
                    return@use SmsLoginResult.Error(retcode, message.ifBlank { "登录失败 ($retcode)" })
                }

                val data = root["data"] as? JsonObject
                    ?: return@use SmsLoginResult.Error(-1, "返回数据缺少 data")
                val tokenObj = data["token"] as? JsonObject
                val userInfo = data["user_info"] as? JsonObject
                val stoken = tokenObj?.string("token").orEmpty()
                val aid = userInfo?.string("aid").orEmpty()
                val mid = userInfo?.string("mid").orEmpty()
                val maskedMobile = userInfo?.string("mobile").orEmpty()

                if (stoken.isBlank() || aid.isBlank()) {
                    SmsLoginResult.Error(-1, "登录响应缺少 stoken 或账号 ID")
                } else {
                    SmsLoginResult.Success(
                        MiyousheSession(
                            aid = aid,
                            mid = mid,
                            stoken = stoken,
                            maskedMobile = maskedMobile.ifBlank { maskPhone(mobile) },
                            deviceId = deviceId
                        )
                    )
                }
            }
        }.getOrElse { err ->
            SmsLoginResult.Error(-1, "网络异常：${err.message}")
        }
    }

    /**
     * 生成米游社 App 扫码登录二维码（使用 hk4e-sdk 通用国服二维码通道）
     */
    suspend fun fetchQrCode(
        appId: String = HoyoGameRegistry.hsrConfig.qrAppId,
        deviceId: String = newDeviceId()
    ): Result<QrCodeSession> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("app_id", appId)
                put("device", deviceId)
            }.toString()

            val request = Request.Builder()
                .url("https://hk4e-sdk.mihoyo.com/hk4e_cn/combo/panda/qrcode/fetch")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val retcode = root.int("retcode") ?: -1
                if (retcode != 0) {
                    error(root.string("message") ?: "获取二维码失败 ($retcode)")
                }
                val url = (root["data"] as? JsonObject)?.string("url").orEmpty()
                val ticket = extractQueryParam(url, "ticket")
                if (url.isBlank() || ticket.isBlank()) {
                    error("二维码链接解析失败")
                }
                QrCodeSession(url = url, ticket = ticket, deviceId = deviceId, appId = appId)
            }
        }
    }

    /**
     * 轮询二维码扫描状态
     */
    suspend fun queryQrCodeStatus(session: QrCodeSession): QrPollStatus = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("app_id", session.appId)
                put("device", session.deviceId)
                put("ticket", session.ticket)
            }.toString()

            val request = Request.Builder()
                .url("https://hk4e-sdk.mihoyo.com/hk4e_cn/combo/panda/qrcode/query")
                .post(payload.toRequestBody(jsonMediaType))
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val retcode = root.int("retcode") ?: -1
                if (retcode == -106) return@use QrPollStatus.Expired
                if (retcode != 0) {
                    return@use QrPollStatus.Error(root.string("message") ?: "轮询失败 ($retcode)")
                }
                val data = root["data"] as? JsonObject ?: return@use QrPollStatus.WaitingScan
                when (data.string("stat")) {
                    "Init" -> QrPollStatus.WaitingScan
                    "Scanned" -> QrPollStatus.ScannedWaitingConfirm
                    "Confirmed" -> {
                        val rawStr = (data["payload"] as? JsonObject)?.string("raw").orEmpty()
                        val rawObj = json.parseToJsonElement(rawStr).jsonObject
                        val uid = rawObj.string("uid").orEmpty()
                        val gameToken = rawObj.string("token").orEmpty()
                        if (uid.isBlank() || gameToken.isBlank()) {
                            QrPollStatus.Error("扫码确认但未返回 game_token")
                        } else {
                            QrPollStatus.Confirmed(uid = uid, gameToken = gameToken)
                        }
                    }
                    else -> QrPollStatus.WaitingScan
                }
            }
        }.getOrElse { err ->
            QrPollStatus.Error("网络错误：${err.message}")
        }
    }

    /**
     * 通过扫码获得的 game_token 换取 stoken（v2）与 mid
     */
    suspend fun exchangeGameTokenForStoken(
        accountId: String,
        gameToken: String,
        deviceId: String = newDeviceId()
    ): Result<MiyousheSession> = withContext(Dispatchers.IO) {
        runCatching {
            val aidLong = accountId.toLongOrNull() ?: error("无效的米游社账号 ID: $accountId")
            val payload = buildJsonObject {
                put("account_id", aidLong)
                put("game_token", gameToken)
            }.toString()

            val request = Request.Builder()
                .url("https://api-takumi.mihoyo.com/account/ma-cn-session/app/getTokenByGameToken")
                .post(payload.toRequestBody(jsonMediaType))
                .header("x-rpc-app_id", HoyoCryptoAndDs.MIYOUSHE_APP_ID)
                .header("x-rpc-client_type", "2")
                .header("x-rpc-device_id", deviceId)
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val retcode = root.int("retcode") ?: -1
                if (retcode != 0) {
                    error(root.string("message") ?: "game_token 换取 stoken 失败 ($retcode)")
                }
                val data = root["data"] as? JsonObject ?: error("响应缺少 data")
                val stoken = (data["token"] as? JsonObject)?.string("token").orEmpty()
                val userInfo = data["user_info"] as? JsonObject
                val aid = userInfo?.string("aid").orEmpty().ifBlank { accountId }
                val mid = userInfo?.string("mid").orEmpty()
                val mobile = userInfo?.string("mobile").orEmpty()
                if (stoken.isBlank()) error("未获取到 stoken")

                MiyousheSession(
                    aid = aid,
                    mid = mid,
                    stoken = stoken,
                    maskedMobile = mobile.ifBlank { "米游社 $aid" },
                    deviceId = deviceId
                )
            }
        }
    }

    /**
     * 使用 stoken 查询该米游社账号绑定的全部游戏角色 UID（可按 gameBiz 过滤，如 hkrpg_cn）
     */
    suspend fun getBoundGameRoles(
        session: MiyousheSession,
        gameBizFilter: String? = null
    ): Result<List<HoyoGameRole>> = withContext(Dispatchers.IO) {
        runCatching {
            val url = if (gameBizFilter.isNullOrBlank()) {
                "https://api-takumi.miyoushe.com/binding/api/getUserGameRolesByStoken"
            } else {
                "https://api-takumi.miyoushe.com/binding/api/getUserGameRolesByStoken?game_biz=$gameBizFilter"
            }

            val request = Request.Builder()
                .url(url)
                .get()
                .header("Cookie", buildStokenCookie(session))
                .header("x-rpc-app_version", HoyoCryptoAndDs.MIYOUSHE_APP_VERSION)
                .header("x-rpc-client_type", "2")
                .header("x-rpc-device_id", session.deviceId)
                .header("X-Requested-With", "com.mihoyo.hyperion")
                .header("Referer", "https://app.mihoyo.com")
                .header("User-Agent", miyousheUserAgent())
                .header("DS", HoyoCryptoAndDs.generateDs1(HoyoCryptoAndDs.SALT_CN_PASSPORT))
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val retcode = root.int("retcode") ?: -1
                if (retcode != 0) {
                    error(root.string("message") ?: "获取绑定角色失败 ($retcode)")
                }
                val list = (root["data"] as? JsonObject)?.get("list") as? JsonArray ?: JsonArray(emptyList())
                list.mapNotNull { elem ->
                    val obj = elem as? JsonObject ?: return@mapNotNull null
                    HoyoGameRole(
                        gameBiz = obj.string("game_biz").orEmpty(),
                        region = obj.string("region").orEmpty(),
                        gameUid = obj.string("game_uid").orEmpty(),
                        nickname = obj.string("nickname").orEmpty(),
                        level = obj.int("level") ?: 0,
                        regionName = obj.string("region_name").orEmpty()
                    )
                }.filter { it.gameUid.isNotBlank() }
            }
        }
    }

    /**
     * 使用 stoken 调用 genAuthKey 换取临时抽卡记录 authkey（AuthKey B）
     */
    suspend fun generateAuthKey(
        session: MiyousheSession,
        gameBiz: String,
        gameUid: String,
        region: String
    ): Result<AuthKeyResult> = withContext(Dispatchers.IO) {
        runCatching {
            val payload = buildJsonObject {
                put("auth_appid", "webview_gacha")
                put("game_biz", gameBiz)
                put("game_uid", gameUid.toLongOrNull() ?: 0L)
                put("region", region)
            }.toString()

            val request = Request.Builder()
                .url("https://api-takumi.miyoushe.com/binding/api/genAuthKey")
                .post(payload.toRequestBody(jsonMediaType))
                .header("Cookie", buildStokenCookie(session))
                .header("x-rpc-app_version", HoyoCryptoAndDs.MIYOUSHE_APP_VERSION)
                .header("x-rpc-client_type", "5")
                .header("x-rpc-device_id", session.deviceId)
                .header("X-Requested-With", "com.mihoyo.hyperion")
                .header("Origin", "https://webstatic.mihoyo.com")
                .header("Referer", "https://webstatic.mihoyo.com")
                .header("User-Agent", miyousheUserAgent())
                .header("DS", HoyoCryptoAndDs.generateDs1(HoyoCryptoAndDs.SALT_CN_PASSPORT))
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val retcode = root.int("retcode") ?: -1
                if (retcode != 0) {
                    error(root.string("message") ?: "换取抽卡 authkey 失败 ($retcode)")
                }
                val data = root["data"] as? JsonObject ?: error("genAuthKey 响应缺少 data")
                val authKey = data.string("authkey").orEmpty()
                if (authKey.isBlank()) error("返回的 authkey 为空")
                AuthKeyResult(
                    authKey = authKey,
                    authKeyVer = data.int("authkey_ver") ?: 1,
                    signType = data.int("sign_type") ?: 2
                )
            }
        }
    }

    internal fun parseAigisChallenge(rawHeader: String): GeetestChallenge? {
        if (rawHeader.isBlank()) return null
        return runCatching {
            val outer = json.parseToJsonElement(rawHeader).jsonObject
            val sessionId = outer.string("session_id").orEmpty()
            val dataElem = outer["data"]
            val dataObj = when (dataElem) {
                is JsonObject -> dataElem
                is JsonPrimitive -> json.parseToJsonElement(dataElem.content).jsonObject
                else -> return null
            }
            val gt = dataObj.string("gt").orEmpty()
            if (sessionId.isBlank() || gt.isBlank()) return null
            val useV4 = (dataObj["use_v4"] as? JsonPrimitive)?.contentOrNull?.equals("true", ignoreCase = true) == true ||
                dataObj.string("challenge").isNullOrBlank()
            GeetestChallenge(
                sessionId = sessionId,
                useV4 = useV4,
                gt = gt,
                challenge = dataObj.string("challenge").orEmpty(),
                riskType = dataObj.string("risk_type").orEmpty().ifBlank { "slide" },
                newCaptcha = dataObj.int("new_captcha") ?: 1
            )
        }.getOrNull()
    }

    private fun Request.Builder.applyCnPassportHeaders(deviceId: String, ds: String): Request.Builder {
        return header("x-rpc-app_id", HoyoCryptoAndDs.MIYOUSHE_APP_ID)
            .header("x-rpc-client_type", "4")
            .header("x-rpc-source", "v2.webLogin")
            .header("x-rpc-game_biz", "bbs_cn")
            .header("x-rpc-device_id", deviceId)
            .header("x-rpc-sdk_version", HoyoCryptoAndDs.MIYOUSHE_SDK_VERSION)
            .header("x-rpc-aigis_v4", "true")
            .header("DS", ds)
    }

    private fun Request.Builder.applyCnAppPassportHeaders(deviceId: String, body: String): Request.Builder {
        return header("x-rpc-app_id", HoyoCryptoAndDs.MIYOUSHE_APP_ID)
            .header("x-rpc-client_type", "2")
            .header("x-rpc-app_version", HoyoCryptoAndDs.MIYOUSHE_APP_VERSION)
            .header("x-rpc-sdk_version", HoyoCryptoAndDs.MIYOUSHE_SDK_VERSION)
            .header("x-rpc-device_id", deviceId)
            .header("x-rpc-aigis_v4", "true")
            .header("DS", HoyoCryptoAndDs.generatePassportDs(body, HoyoCryptoAndDs.SALT_APP_LOGIN))
    }

    private fun buildStokenCookie(session: MiyousheSession): String {
        val parts = mutableListOf("stoken=${session.stoken}", "stuid=${session.aid}")
        if (session.mid.isNotBlank()) {
            parts.add("mid=${session.mid}")
        }
        return parts.joinToString("; ")
    }

    private fun miyousheUserAgent(): String =
        "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/124.0.0.0 Mobile Safari/537.36 miHoYoBBS/${HoyoCryptoAndDs.MIYOUSHE_APP_VERSION}"

    private fun extractQueryParam(url: String, key: String): String {
        val query = runCatching { URI(url).rawQuery }.getOrNull().orEmpty()
        return query.split("&")
            .mapNotNull { part ->
                val idx = part.indexOf('=')
                if (idx <= 0) null else part.substring(0, idx) to part.substring(idx + 1)
            }
            .firstOrNull { it.first == key }
            ?.second
            .orEmpty()
    }

    private fun maskPhone(mobile: String): String {
        val clean = mobile.trim()
        return if (clean.length >= 7) "${clean.take(3)}****${clean.takeLast(4)}" else clean
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    companion object {
        fun newDeviceId(): String = UUID.randomUUID().toString().lowercase()
    }
}
