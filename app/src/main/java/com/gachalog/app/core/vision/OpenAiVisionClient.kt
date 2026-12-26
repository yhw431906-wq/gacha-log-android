package com.gachalog.app.core.vision

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.stats.PoolRulesRegistry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.UUID
import java.util.concurrent.TimeUnit

data class RawVisionParsedRecord(
    val itemName: String,
    val itemType: String,
    val rarity: Int,
    val poolCategory: String,
    val poolName: String,
    val pulledTimeText: String,
    val isFree: Boolean
)

/**
 * 通用 OpenAI 兼容多模态视觉接口客户端（BYOK 纯本地直连）：
 * 原生适配 DeepSeek（deepseek-flash）、通义千问 Qwen-VL、智谱 GLM-4V、OpenAI GPT-4o-mini 及任意兼容网关。
 */
class OpenAiVisionClient(
    baseOkHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true; isLenient = true }
) {
    // 视觉推理通常耗时较长，单独配置较宽松的读取超时（90s）
    private val visionHttpClient: OkHttpClient = baseOkHttpClient.newBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    /**
     * 连通性测试（发送极小文本探针验证 Base URL、API Key 与模型名是否可用）
     */
    suspend fun testConnection(config: VisionApiConfig): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            validateConfig(config)
            val endpoint = resolveChatCompletionsEndpoint(config.baseUrl)
            val body = buildJsonObject {
                put("model", config.modelName)
                put("max_tokens", 16)
                put("temperature", 0)
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put("content", "Reply with OK only.")
                            }
                        )
                    }
                )
            }
            val content = executeChatCompletion(endpoint, config.apiKey, body)
            "连接成功（模型 ${config.modelName} 响应：${content.trim().take(24).ifBlank { "OK" }}）"
        }
    }

    /**
     * 向用户选择的视觉大模型发送一张（或一组切片）抽卡记录截图 Base64，提取结构化抽卡明细
     */
    suspend fun recognizeScreenshotSlice(
        config: VisionApiConfig,
        gameId: GameId,
        base64Jpeg: String
    ): Result<List<RawVisionParsedRecord>> = withContext(Dispatchers.IO) {
        runCatching {
            validateConfig(config)
            val endpoint = resolveChatCompletionsEndpoint(config.baseUrl)
            val systemPrompt = buildSystemPrompt(gameId)
            val userText = "请准确识别这张《${gameId.displayName}》抽卡记录截图中的每一条可见抽卡记录，严格按 JSON 返回，不要遗漏也不要编造截图中没有的记录。"

            val body = buildJsonObject {
                put("model", config.modelName)
                put("temperature", 0.1)
                put(
                    "messages",
                    buildJsonArray {
                        add(
                            buildJsonObject {
                                put("role", "system")
                                put("content", systemPrompt)
                            }
                        )
                        add(
                            buildJsonObject {
                                put("role", "user")
                                put(
                                    "content",
                                    buildJsonArray {
                                        add(
                                            buildJsonObject {
                                                put("type", "text")
                                                put("text", userText)
                                            }
                                        )
                                        add(
                                            buildJsonObject {
                                                put("type", "image_url")
                                                put(
                                                    "image_url",
                                                    buildJsonObject {
                                                        put("url", "data:image/jpeg;base64,$base64Jpeg")
                                                    }
                                                )
                                            }
                                        )
                                    }
                                )
                            }
                        )
                    }
                )
            }

            val assistantText = executeChatCompletion(endpoint, config.apiKey, body)
            parseModelOutput(assistantText, gameId)
        }
    }

    internal fun parseModelOutput(rawAssistantText: String, gameId: GameId): List<RawVisionParsedRecord> {
        val cleaned = extractJsonBlock(rawAssistantText)
        if (cleaned.isBlank()) return emptyList()

        val rootElement = runCatching { json.parseToJsonElement(cleaned) }.getOrNull()
            ?: error("模型返回内容不是有效 JSON，请更换支持视觉识别的模型重试")

        val array = when (rootElement) {
            is JsonArray -> rootElement
            is JsonObject -> {
                (rootElement["records"] ?: rootElement["list"] ?: rootElement["items"] ?: rootElement["data"]) as? JsonArray
                    ?: JsonArray(emptyList())
            }
            else -> JsonArray(emptyList())
        }

        val maxRarity = gameId.maxRarity
        val minRarity = 3
        return array.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = (obj.string("item_name")
                ?: obj.string("name")
                ?: obj.string("char_name")
                ?: obj.string("itemName")).orEmpty().trim()
            if (name.isBlank()) return@mapNotNull null

            val rawRarity = obj.int("rarity")
                ?: obj.int("star")
                ?: obj.int("rank")
                ?: maxRarity
            val rarity = rawRarity.coerceIn(minRarity, maxRarity)

            val poolName = (obj.string("pool_name") ?: obj.string("poolName") ?: obj.string("pool")).orEmpty().trim()
            val rawPoolCategory = (obj.string("pool_category") ?: obj.string("poolType") ?: obj.string("pool_type")).orEmpty().trim()
            val normalizedCategory = PoolRulesRegistry.normalizePoolCategory(
                gameId = gameId,
                rawPoolType = rawPoolCategory.ifBlank { poolName },
                poolName = poolName
            )
            val timeText = (obj.string("time") ?: obj.string("pulled_at") ?: obj.string("date")).orEmpty().trim()
            val itemType = (obj.string("item_type") ?: obj.string("type")).orEmpty().trim().ifBlank {
                defaultItemTypeFor(gameId, normalizedCategory)
            }
            val isFree = obj.bool("is_free") ?: obj.bool("isFree") ?: false

            RawVisionParsedRecord(
                itemName = name,
                itemType = itemType,
                rarity = rarity,
                poolCategory = normalizedCategory,
                poolName = poolName.ifBlank { PoolRulesRegistry.ruleFor(gameId, normalizedCategory).displayName },
                pulledTimeText = timeText,
                isFree = isFree
            )
        }
    }

    internal fun buildSystemPrompt(gameId: GameId): String {
        val rules = PoolRulesRegistry.rulesFor(gameId)
        val poolHints = rules.joinToString(", ") { "${it.category}(${it.displayName})" }
        return """
            你是精准的二次元手游抽卡历史截图 OCR 与结构化提取助手。
            当前目标游戏：${gameId.displayName}（最高稀有度 ${gameId.maxRarity} 星）。
            可选 pool_category：$poolHints。
            请严格仅输出一个 JSON 对象，不要包含额外解释文本，格式如下：
            {
              "records": [
                {
                  "item_name": "角色或武器名称",
                  "rarity": ${gameId.maxRarity},
                  "pool_category": "${rules.firstOrNull()?.category.orEmpty()}",
                  "pool_name": "具体卡池名称（若截图有显示）",
                  "item_type": "角色/光锥/干员/武器",
                  "time": "YYYY-MM-DD HH:mm:ss（若截图仅有日期则补 00:00:00，完全无时间则留空字符串）",
                  "is_free": false
                }
              ]
            }
            规则：
            1. 严格按照截图从上到下（或从新到旧）的顺序提取真实可见的记录，绝不编造；
            2. 若某张截图没有任何抽卡记录，返回 {"records":[]}；
            3. 识别中文简体名称，星级用整数 3~${gameId.maxRarity} 表示。
        """.trimIndent()
    }

    private fun executeChatCompletion(endpoint: String, apiKey: String, body: JsonObject): String {
        val request = Request.Builder()
            .url(endpoint)
            .header("Authorization", "Bearer $apiKey")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        return visionHttpClient.newCall(request).execute().use { resp ->
            val respText = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val errMsg = extractApiErrorMessage(respText) ?: "HTTP ${resp.code}"
                error("模型接口请求失败：$errMsg")
            }
            val root = json.parseToJsonElement(respText).jsonObject
            val choices = root["choices"] as? JsonArray
            val firstChoice = choices?.firstOrNull() as? JsonObject
            val message = firstChoice?.get("message") as? JsonObject
            val contentElem = message?.get("content")
            when (contentElem) {
                is JsonPrimitive -> contentElem.contentOrNull.orEmpty()
                is JsonArray -> contentElem.mapNotNull { (it as? JsonObject)?.string("text") }.joinToString("\n")
                else -> ""
            }
        }
    }

    private fun extractApiErrorMessage(respText: String): String? {
        return runCatching {
            val root = json.parseToJsonElement(respText).jsonObject
            val errObj = root["error"] as? JsonObject
            errObj?.string("message") ?: root.string("message")
        }.getOrNull()
    }

    internal fun resolveChatCompletionsEndpoint(baseUrl: String): String {
        val clean = baseUrl.trim().trimEnd('/')
        return if (clean.endsWith("/chat/completions", ignoreCase = true)) {
            clean
        } else {
            "$clean/chat/completions"
        }
    }

    internal fun extractJsonBlock(raw: String): String {
        val trimmed = raw.trim()
        // 去除 ```json ... ``` 或 ``` ... ``` 代码块包装
        val fenceRegex = Regex("```(?:json)?\\s*([\\s\\S]*?)```", RegexOption.IGNORE_CASE)
        val fenced = fenceRegex.find(trimmed)?.groupValues?.getOrNull(1)?.trim()
        if (!fenced.isNullOrBlank()) return fenced

        val firstBrace = trimmed.indexOf('{')
        val lastBrace = trimmed.lastIndexOf('}')
        if (firstBrace >= 0 && lastBrace > firstBrace) {
            return trimmed.substring(firstBrace, lastBrace + 1)
        }
        val firstBracket = trimmed.indexOf('[')
        val lastBracket = trimmed.lastIndexOf(']')
        if (firstBracket >= 0 && lastBracket > firstBracket) {
            return trimmed.substring(firstBracket, lastBracket + 1)
        }
        return trimmed
    }

    private fun validateConfig(config: VisionApiConfig) {
        if (config.baseUrl.isBlank()) error("请先填写 API Base URL")
        if (config.modelName.isBlank()) error("请先填写支持视觉识别的模型名称（如 deepseek-flash）")
        if (config.apiKey.isBlank()) error("请先填写您自己的 API Key")
    }

    private fun defaultItemTypeFor(gameId: GameId, poolCategory: String): String = when (gameId) {
        GameId.HSR -> if (poolCategory.contains("LC")) "光锥" else "角色"
        GameId.ARKNIGHTS -> "干员"
        GameId.ENDFIELD -> if (poolCategory == PoolRulesRegistry.EF_WEAPON) "武器" else "干员"
        GameId.GENSHIN -> if (poolCategory == PoolRulesRegistry.GS_WEAPON_EVENT) "武器" else "角色"
        GameId.ZZZ -> if (poolCategory == PoolRulesRegistry.ZZZ_WEAPON_EVENT) "音擎" else "代理人"
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.int(key: String): Int? =
        (this[key] as? JsonPrimitive)?.intOrNull
            ?: (this[key] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        fun newRowId(): String = UUID.randomUUID().toString()
    }
}
