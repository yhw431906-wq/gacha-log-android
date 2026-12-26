package com.gachalog.app.core.vision

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel

/**
 * 内置视觉大模型 API 预设（全部遵循 OpenAI Chat Completions 多模态协议，BYOK 纯本地直连）
 */
data class VisionProviderPreset(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
    val note: String
)

object VisionProviderPresets {
    val DEEPSEEK = VisionProviderPreset(
        id = "deepseek",
        displayName = "DeepSeek（推荐）",
        baseUrl = "https://api.deepseek.com/v1",
        defaultModel = "deepseek-flash",
        suggestedModels = listOf("deepseek-flash"),
        note = "官方接口原生支持图片识别，国内直连稳定且成本极低"
    )

    val QWEN = VisionProviderPreset(
        id = "qwen",
        displayName = "通义千问 Qwen-VL",
        baseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        defaultModel = "qwen-vl-max",
        suggestedModels = listOf("qwen-vl-max", "qwen-vl-plus"),
        note = "阿里云百炼 OpenAI 兼容接口，中文游戏截图识别准确度高"
    )

    val ZHIPU = VisionProviderPreset(
        id = "zhipu",
        displayName = "智谱 GLM-4V",
        baseUrl = "https://open.bigmodel.cn/api/paas/v4",
        defaultModel = "glm-4v-flash",
        suggestedModels = listOf("glm-4v-flash", "glm-4v-plus"),
        note = "智谱开放平台视觉模型，glm-4v-flash 轻量快速"
    )

    val OPENAI = VisionProviderPreset(
        id = "openai",
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        defaultModel = "gpt-4o-mini",
        suggestedModels = listOf("gpt-4o-mini", "gpt-4o"),
        note = "OpenAI 官方多模态接口"
    )

    val CUSTOM = VisionProviderPreset(
        id = "custom",
        displayName = "自定义兼容接口",
        baseUrl = "",
        defaultModel = "",
        suggestedModels = emptyList(),
        note = "支持 SiliconFlow、OpenRouter、自建 OneAPI / Ollama 等任意 OpenAI 视觉接口"
    )

    val all: List<VisionProviderPreset> = listOf(DEEPSEEK, QWEN, ZHIPU, OPENAI, CUSTOM)

    fun byId(id: String): VisionProviderPreset =
        all.firstOrNull { it.id == id } ?: DEEPSEEK
}

/**
 * 用户本机加密保存的视觉模型接口配置（API Key 仅存于 Android Keystore）
 */
data class VisionApiConfig(
    val presetId: String = VisionProviderPresets.DEEPSEEK.id,
    val baseUrl: String = VisionProviderPresets.DEEPSEEK.baseUrl,
    val modelName: String = VisionProviderPresets.DEEPSEEK.defaultModel,
    val apiKey: String = ""
) {
    val isReady: Boolean
        get() = baseUrl.isNotBlank() && modelName.isNotBlank() && apiKey.isNotBlank()
}

/**
 * 单条由 AI 从截图中识别出、等待用户人工校对确认的抽卡草稿记录
 */
data class VisionRecognizedRow(
    val localTempId: String,
    val selected: Boolean = true,
    val itemName: String,
    val itemType: String = "",
    val rarity: Int,
    val poolCategory: String,
    val poolName: String = "",
    val pulledTimeText: String = "",
    val isFree: Boolean = false,
    val isDuplicateWarning: Boolean = false,
    val duplicateReason: String = ""
)

/**
 * 一次截图批量识别与防重检测的完整预览报告（必须经用户确认才写入 Room）
 */
data class VisionRecognitionReport(
    val targetGame: GameId,
    val targetChannel: ServerChannel,
    val targetUid: String,
    val screenshotCount: Int,
    val processedSliceCount: Int,
    val rows: List<VisionRecognizedRow>,
    val overlapWarningMessage: String? = null,
    val modelNotice: String = ""
)
