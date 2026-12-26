package com.gachalog.app.game.hypergryph

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.game.hoyo.GeetestChallenge
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * 鹰角网络统一通行证客户端：
 * 1. 账号/手机号 + 密码登录（绝不本地明文保存密码）
 * 2. 手机号 + 短信验证码登录（触发人机滑块时返回 GeetestChallenge 由用户手动在官方 WebView 完成）
 * 3. OAuth2 授权（oauth2/v2/grant）→ 查询绑定角色列表（同时支持方舟与终末地）→ 换取游戏专属 u8_token
 * 4. 换取《明日方舟》新版用户中心会话（ak-user-center Cookie + x-role-token）
 */
class HypergryphPassportClient(
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val asBaseUrl: String = DEFAULT_AS_BASE_URL,
    private val bindingBaseUrl: String = DEFAULT_BINDING_BASE_URL,
    private val akUserCenterBaseUrl: String = DEFAULT_AK_BASE_URL
) {

    /**
     * 发送鹰角登录短信验证码
     */
    suspend fun sendPhoneCode(
        phone: String,
        captchaJson: String? = null
    ): HgSendCodeResult = withContext(Dispatchers.IO) {
        val bodyObj = buildJsonObject {
            put("phone", phone.trim())
            put("type", 2)
            parseCaptchaElement(captchaJson)?.let { put("captcha", it) }
        }
        val root = postJson("$asBaseUrl/general/v1/send_phone_code", bodyObj)
            .getOrElse { return@withContext HgSendCodeResult.Error("发送验证码失败：${it.message}") }

        val status = root.int("status") ?: -1
        if (status == 0) {
            return@withContext HgSendCodeResult.Sent
        }

        extractGeetestChallenge(root)?.let { challenge ->
            return@withContext HgSendCodeResult.CaptchaRequired(challenge)
        }

        val msg = root.string("msg").orEmpty().ifBlank { "发送短信验证码失败（$status）" }
        HgSendCodeResult.Error(msg)
    }

    /**
     * 手机号/账号 + 密码登录获取鹰角通行证主 token
     */
    suspend fun loginByPassword(
        phoneOrAccount: String,
        password: String,
        captchaJson: String? = null
    ): HgLoginResult = withContext(Dispatchers.IO) {
        val trimmedAccount = phoneOrAccount.trim()
        val bodyObj = buildJsonObject {
            put("phone", trimmedAccount)
            put("password", password)
            parseCaptchaElement(captchaJson)?.let { put("captcha", it) }
        }
        val root = postJson("$asBaseUrl/user/auth/v1/token_by_phone_password", bodyObj)
            .getOrElse { return@withContext HgLoginResult.Error("登录请求失败：${it.message}") }

        parseAuthLoginResponse(root, trimmedAccount)
    }

    /**
     * 手机号 + 短信验证码登录获取鹰角通行证主 token
     */
    suspend fun loginByPhoneCode(
        phone: String,
        code: String,
        captchaJson: String? = null
    ): HgLoginResult = withContext(Dispatchers.IO) {
        val trimmedPhone = phone.trim()
        val bodyObj = buildJsonObject {
            put("phone", trimmedPhone)
            put("code", code.trim())
            parseCaptchaElement(captchaJson)?.let { put("captcha", it) }
        }
        val root = postJson("$asBaseUrl/user/auth/v2/token_by_phone_code", bodyObj)
            .getOrElse { return@withContext HgLoginResult.Error("短信登录请求失败：${it.message}") }

        parseAuthLoginResponse(root, trimmedPhone)
    }

    /**
     * 通过通行证主 token 换取 OAuth2 游戏授权 token（type = 1）
     */
    suspend fun grantOAuthToken(
        hgToken: String,
        appCode: String = OAUTH_APP_CODE_CN
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyObj = buildJsonObject {
                put("token", hgToken)
                put("appCode", appCode)
                put("type", 1)
            }
            val root = postJson("$asBaseUrl/user/oauth2/v2/grant", bodyObj).getOrThrow()
            val status = root.int("status") ?: -1
            if (status != 0) {
                error("鹰角 OAuth 授权失败 ($status): ${root.string("msg").orEmpty().ifBlank { "登录态可能已失效" }}")
            }
            val data = root["data"] as? JsonObject
            val token = data?.string("token").orEmpty()
            if (token.isBlank()) error("OAuth 响应未包含有效 token")
            token
        }
    }

    /**
     * 获取该通行证下绑定的指定游戏角色列表（支持 GameId.ARKNIGHTS 与 GameId.ENDFIELD）
     */
    suspend fun getBoundRoles(
        oauthToken: String,
        targetGame: GameId
    ): Result<List<HypergryphBoundRole>> = withContext(Dispatchers.IO) {
        runCatching {
            val bindingAppCode = when (targetGame) {
                GameId.ARKNIGHTS -> "arknights"
                GameId.ENDFIELD -> "endfield"
                else -> error("非鹰角系游戏：$targetGame")
            }
            val url = "$bindingBaseUrl/account/binding/v1/binding_list".toHttpUrl().newBuilder()
                .addQueryParameter("token", oauthToken)
                .addQueryParameter("appCode", bindingAppCode)
                .build()

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", WEB_USER_AGENT)
                .get()
                .build()

            val bodyStr = okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) error("获取绑定角色失败（HTTP ${resp.code}）")
                resp.body?.string().orEmpty()
            }

            val root = json.parseToJsonElement(bodyStr).jsonObject
            val status = root.int("status") ?: -1
            if (status != 0) {
                error("查询绑定角色失败 ($status): ${root.string("msg").orEmpty()}")
            }

            val data = root["data"] as? JsonObject
            val appList = data?.get("list") as? JsonArray ?: JsonArray(emptyList())
            val results = mutableListOf<HypergryphBoundRole>()

            for (appElem in appList) {
                val appObj = appElem as? JsonObject ?: continue
                val appCode = appObj.string("appCode").orEmpty().lowercase()
                val resolvedGame = when {
                    appCode == "arknights" -> GameId.ARKNIGHTS
                    appCode == "endfield" -> GameId.ENDFIELD
                    else -> targetGame
                }
                if (resolvedGame != targetGame) continue

                val bindingList = appObj["bindingList"] as? JsonArray ?: continue
                for (bindElem in bindingList) {
                    val bindObj = bindElem as? JsonObject ?: continue
                    val channelMasterId = bindObj.string("channelMasterId") ?: "1"
                    val isOfficial = bindObj.bool("isOfficial") ?: (channelMasterId == "1")
                    val channel = when {
                        channelMasterId == "2" || bindObj.string("channelName").orEmpty().contains("bilibili", ignoreCase = true) ->
                            ServerChannel.CN_BILIBILI
                        else -> ServerChannel.CN_OFFICIAL
                    }

                    // 终末地 bindingList 项内部常包含 roles 数组（含 roleId / nickname / serverId），方舟则直接在顶层含 uid / nickName
                    val nestedRoles = bindObj["roles"] as? JsonArray
                    if (nestedRoles != null && nestedRoles.isNotEmpty()) {
                        for (roleElem in nestedRoles) {
                            val roleObj = roleElem as? JsonObject ?: continue
                            val roleUid = roleObj.string("roleId")
                                ?: roleObj.string("uid")
                                ?: bindObj.string("uid")
                                ?: continue
                            if (roleUid.isBlank()) continue
                            val roleNick = roleObj.string("nickname")
                                ?: roleObj.string("nickName")
                                ?: bindObj.string("nickName")
                                ?: ""
                            val serverId = roleObj.string("serverId") ?: "1"
                            results.add(
                                HypergryphBoundRole(
                                    gameId = resolvedGame,
                                    uid = roleUid,
                                    nickname = roleNick,
                                    serverChannel = channel,
                                    channelMasterId = channelMasterId,
                                    serverId = serverId,
                                    isOfficial = isOfficial
                                )
                            )
                        }
                    } else {
                        val uid = bindObj.string("uid").orEmpty()
                        if (uid.isBlank()) continue
                        val nick = bindObj.string("nickName") ?: bindObj.string("nickname") ?: ""
                        results.add(
                            HypergryphBoundRole(
                                gameId = resolvedGame,
                                uid = uid,
                                nickname = nick,
                                serverChannel = channel,
                                channelMasterId = channelMasterId,
                                serverId = if (channel == ServerChannel.CN_BILIBILI) "2" else "1",
                                isOfficial = isOfficial
                            )
                        )
                    }
                }
            }
            results.distinctBy { "${it.gameId}_${it.serverChannel}_${it.uid}" }
        }
    }

    /**
     * 通过 OAuth token + 游戏 UID 换取游戏专属 u8_token（方舟登录与终末地拉取通用）
     */
    suspend fun getU8TokenByUid(
        oauthToken: String,
        uid: String
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyObj = buildJsonObject {
                put("token", oauthToken)
                put("uid", uid)
            }
            val root = postJson("$bindingBaseUrl/account/binding/v1/u8_token_by_uid", bodyObj).getOrThrow()
            val status = root.int("status") ?: -1
            if (status != 0) {
                error("获取 u8_token 失败 ($status): ${root.string("msg").orEmpty()}")
            }
            val data = root["data"] as? JsonObject
            val token = data?.string("token").orEmpty()
            if (token.isBlank()) error("响应中缺少 u8_token")
            token
        }
    }

    /**
     * 使用 u8_token 登录《明日方舟》新版用户中心，获取 ak-user-center Cookie 与 x-role-token
     */
    suspend fun loginArknightsRole(
        u8Token: String,
        uid: String,
        nickname: String = "",
        serverChannel: ServerChannel = ServerChannel.CN_OFFICIAL
    ): Result<ArknightsWebSession> = withContext(Dispatchers.IO) {
        runCatching {
            val bodyObj = buildJsonObject {
                put("token", u8Token)
                put("source_from", "")
                put("share_type", "")
                put("share_by", "")
            }
            val reqBody = bodyObj.toString().toRequestBody(JSON_MEDIA_TYPE)
            val request = Request.Builder()
                .url("$akUserCenterBaseUrl/user/api/role/login")
                .header("User-Agent", WEB_USER_AGENT)
                .header("Origin", akUserCenterBaseUrl)
                .header("Referer", "$akUserCenterBaseUrl/user/home")
                .post(reqBody)
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("明日方舟角色登录失败（HTTP ${resp.code}）")
                }
                val bodyStr = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(bodyStr).jsonObject
                val code = root.int("code") ?: root.int("status") ?: -1
                if (code != 0) {
                    error("明日方舟角色登录失败 ($code): ${root.string("msg").orEmpty()}")
                }

                val setCookies = resp.headers("Set-Cookie")
                val akCookie = extractCookieValue(setCookies, "ak-user-center")
                val data = root["data"] as? JsonObject
                val roleToken = resp.header("x-role-token")
                    ?: data?.string("token")
                    ?: data?.string("roleToken")
                    ?: u8Token
                val resolvedUid = data?.string("uid")?.takeIf { it.isNotBlank() } ?: uid

                if (akCookie.isBlank() && roleToken.isBlank()) {
                    error("明日方舟角色登录未返回有效会话凭证")
                }

                ArknightsWebSession(
                    uid = resolvedUid,
                    nickname = nickname,
                    serverChannel = serverChannel,
                    akUserCenterCookie = akCookie,
                    roleToken = roleToken,
                    u8Token = u8Token
                )
            }
        }
    }

    private fun parseAuthLoginResponse(root: JsonObject, rawAccount: String): HgLoginResult {
        val status = root.int("status") ?: -1
        if (status == 0) {
            val data = root["data"] as? JsonObject
            val token = data?.string("token").orEmpty()
            if (token.isBlank()) {
                return HgLoginResult.Error("登录成功但未返回有效通行证 token")
            }
            val masked = maskPhoneOrAccount(rawAccount)
            val accountId = data?.string("uid") ?: data?.string("hgId") ?: rawAccount
            return HgLoginResult.Success(
                HypergryphPassportSession(
                    hgToken = token,
                    accountLabel = masked,
                    accountId = accountId
                )
            )
        }

        extractGeetestChallenge(root)?.let { challenge ->
            return HgLoginResult.CaptchaRequired(challenge)
        }

        val msg = root.string("msg").orEmpty().ifBlank { "鹰角通行证登录失败（错误码 $status）" }
        return HgLoginResult.Error(msg)
    }

    private suspend fun postJson(url: String, body: JsonObject): Result<JsonObject> = runCatching {
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", WEB_USER_AGENT)
            .header("Accept", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        okHttpClient.newCall(request).execute().use { resp ->
            val bodyStr = resp.body?.string().orEmpty()
            if (!resp.isSuccessful && bodyStr.isBlank()) {
                error("HTTP ${resp.code}")
            }
            json.parseToJsonElement(bodyStr).jsonObject
        }
    }

    private fun parseCaptchaElement(captchaJson: String?): JsonElement? {
        if (captchaJson.isNullOrBlank()) return null
        return runCatching { json.parseToJsonElement(captchaJson) }.getOrNull()
    }

    /**
     * 解析鹰角接口返回的人机验证挑战（支持极验 v4 captchaId 与 v3 gt/challenge）
     */
    internal fun extractGeetestChallenge(root: JsonObject): GeetestChallenge? {
        val data = root["data"] as? JsonObject
        val captchaObj = (data?.get("captcha") as? JsonObject)
            ?: (root["captcha"] as? JsonObject)
            ?: data
        if (captchaObj == null) return null

        val geetestId = captchaObj.string("geetestId")
            ?: captchaObj.string("captcha_id")
            ?: captchaObj.string("captchaId")
            ?: captchaObj.string("gt")
            ?: ""
        if (geetestId.isBlank()) return null

        val challenge = captchaObj.string("challenge").orEmpty()
        val riskType = captchaObj.string("riskType") ?: captchaObj.string("risk_type") ?: "slide"
        val useV4 = challenge.isBlank() || captchaObj.containsKey("geetestId") || captchaObj.containsKey("captcha_id")

        return GeetestChallenge(
            sessionId = captchaObj.string("sessionId").orEmpty(),
            gt = geetestId,
            challenge = challenge,
            newCaptcha = 1,
            useV4 = useV4,
            riskType = riskType
        )
    }

    private fun extractCookieValue(setCookies: List<String>, name: String): String {
        val prefix = "$name="
        for (header in setCookies) {
            val firstSegment = header.substringBefore(';').trim()
            if (firstSegment.startsWith(prefix)) {
                return firstSegment.removePrefix(prefix)
            }
        }
        return ""
    }

    private fun maskPhoneOrAccount(raw: String): String {
        val clean = raw.trim()
        return if (clean.length == 11 && clean.all { it.isDigit() }) {
            "${clean.take(3)}****${clean.takeLast(4)}"
        } else if (clean.contains("@")) {
            val parts = clean.split("@", limit = 2)
            val prefix = parts[0]
            val maskedPrefix = if (prefix.length > 2) "${prefix.take(2)}***" else "$prefix***"
            "$maskedPrefix@${parts[1]}"
        } else {
            clean
        }
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val DEFAULT_AS_BASE_URL = "https://as.hypergryph.com"
        const val DEFAULT_BINDING_BASE_URL = "https://binding-api-account-prod.hypergryph.com"
        const val DEFAULT_AK_BASE_URL = "https://ak.hypergryph.com"
        const val OAUTH_APP_CODE_CN = "be36d44aa36bfb5b"

        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    }
}
