package com.gachalog.app.core.vision

import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * AI 视觉接口配置安全仓库：
 * 复用 Android Keystore + EncryptedSharedPreferences（CredentialStore）加密存放用户自带的 API Key，
 * 绝不写入普通明文 SharedPreferences、SQLite 或日志。
 */
class VisionApiConfigStore(
    private val credentialStore: CredentialStore
) {
    private val _config = MutableStateFlow(loadInternal())
    val config: StateFlow<VisionApiConfig> = _config.asStateFlow()

    fun getCurrentConfig(): VisionApiConfig = _config.value

    fun saveConfig(newConfig: VisionApiConfig) {
        val cleaned = newConfig.copy(
            baseUrl = newConfig.baseUrl.trim().trimEnd('/'),
            modelName = newConfig.modelName.trim(),
            apiKey = newConfig.apiKey.trim()
        )
        credentialStore.saveCredential(
            CREDENTIAL_KEY,
            VendorCredentialPayload(
                primaryToken = cleaned.apiKey,
                extra = mapOf(
                    "presetId" to cleaned.presetId,
                    "baseUrl" to cleaned.baseUrl,
                    "modelName" to cleaned.modelName
                )
            )
        )
        _config.value = cleaned
    }

    fun clearApiKey() {
        val current = _config.value
        saveConfig(current.copy(apiKey = ""))
    }

    private fun loadInternal(): VisionApiConfig {
        val payload = credentialStore.getCredential(CREDENTIAL_KEY) ?: return VisionApiConfig()
        val presetId = payload.extra["presetId"].orEmpty().ifBlank { VisionProviderPresets.DEEPSEEK.id }
        val preset = VisionProviderPresets.byId(presetId)
        return VisionApiConfig(
            presetId = presetId,
            baseUrl = payload.extra["baseUrl"].orEmpty().ifBlank { preset.baseUrl },
            modelName = payload.extra["modelName"].orEmpty().ifBlank { preset.defaultModel },
            apiKey = payload.primaryToken
        )
    }

    companion object {
        private const val CREDENTIAL_KEY = "vision_byok_api_config"
    }
}
