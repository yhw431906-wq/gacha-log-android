package com.gachalog.app.core.security

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * 加密存储的厂商登录凭证载荷（仅存 Token / Cookie，严禁包含任何明文密码）
 */
@Serializable
data class VendorCredentialPayload(
    val primaryToken: String = "",
    val secondaryToken: String = "",
    val cookieHeader: String = "",
    val deviceId: String = "",
    val extra: Map<String, String> = emptyMap(),
    val updatedAt: Long = System.currentTimeMillis()
)

interface CredentialStore {
    fun saveCredential(credentialKey: String, payload: VendorCredentialPayload)
    fun getCredential(credentialKey: String): VendorCredentialPayload?
    fun removeCredential(credentialKey: String)
    fun hasCredential(credentialKey: String): Boolean
    fun clearAll()
}

/**
 * 基于 Android Keystore + EncryptedSharedPreferences 的本地加密凭证仓库。
 * 绝不向任何第三方服务器上传，绝不写入普通 SQLite 或日志。
 */
class EncryptedCredentialStore(
    private val prefs: SharedPreferences,
    private val json: Json = defaultJson
) : CredentialStore {

    override fun saveCredential(credentialKey: String, payload: VendorCredentialPayload) {
        val serialized = json.encodeToString(payload.copy(updatedAt = System.currentTimeMillis()))
        prefs.edit().putString(credentialKey, serialized).apply()
    }

    override fun getCredential(credentialKey: String): VendorCredentialPayload? {
        val raw = prefs.getString(credentialKey, null) ?: return null
        return runCatching { json.decodeFromString<VendorCredentialPayload>(raw) }.getOrNull()
    }

    override fun removeCredential(credentialKey: String) {
        prefs.edit().remove(credentialKey).apply()
    }

    override fun hasCredential(credentialKey: String): Boolean {
        return prefs.contains(credentialKey)
    }

    override fun clearAll() {
        prefs.edit().clear().apply()
    }

    companion object {
        private const val PREF_FILE_NAME = "gacha_log_secure_credentials"

        private val defaultJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
        }

        @Suppress("DEPRECATION")
        fun create(context: Context): EncryptedCredentialStore {
            val appContext = context.applicationContext
            val masterKey = MasterKey.Builder(appContext)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()

            val encryptedPrefs = EncryptedSharedPreferences.create(
                appContext,
                PREF_FILE_NAME,
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
            return EncryptedCredentialStore(encryptedPrefs)
        }
    }
}
