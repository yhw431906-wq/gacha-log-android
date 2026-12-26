package com.gachalog.app.core.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.gachalog.app.BuildConfig
import com.gachalog.app.core.database.DatabaseBackupManager
import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.storage.CacheCleanupManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream

sealed interface UpdateCheckResult {
    data class Available(val info: ReleaseUpdateInfo) : UpdateCheckResult
    data class UpToDate(val currentVersion: String, val latestVersion: String?) : UpdateCheckResult
    data class Failed(val message: String) : UpdateCheckResult
}

/**
 * GitHub Releases 应用内一键更新管理器：
 * 1. 查询仓库最新正式 Release 并用语义化版本比较；
 * 2. 下载前自动调用 CacheCleanupManager 清除历史残留 APK 与临时文件（绝不触碰数据库与加密凭证）；
 * 3. 流式下载 APK 到 cache/updates/，支持实时进度回调与协程取消清理；
 * 4. 校验安装未知来源权限并通过 FileProvider 拉起系统安装器覆盖升级；
 * 5. 下次启动由 GachaLogApplication 自动删除刚用完的安装包。
 */
class UpdateManager(
    private val context: Context,
    private val okHttpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true },
    private val githubApiBaseUrl: String = DEFAULT_GITHUB_API_BASE_URL,
    private val owner: String = BuildConfig.GITHUB_OWNER,
    private val repo: String = BuildConfig.GITHUB_REPO
) {
    private val appContext = context.applicationContext
    private val prefs by lazy {
        appContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
    }

    /**
     * 检查 GitHub Releases 是否有新版本
     */
    suspend fun checkForUpdate(
        currentVersionName: String = BuildConfig.VERSION_NAME,
        respectIgnoredVersion: Boolean = false
    ): UpdateCheckResult = withContext(Dispatchers.IO) {
        try {
            val url = "$githubApiBaseUrl/repos/$owner/$repo/releases/latest"
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "GachaLog-Android/$currentVersionName")
                .get()
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                if (resp.code == 404) {
                    return@withContext UpdateCheckResult.UpToDate(currentVersionName, null)
                }
                if (resp.code == 403) {
                    return@withContext UpdateCheckResult.Failed("GitHub API 请求频率受限（HTTP 403），请稍后再试")
                }
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckResult.Failed("检查更新失败（HTTP ${resp.code}）")
                }

                val body = resp.body?.string().orEmpty()
                val release = parseReleaseJson(body)
                    ?: return@withContext UpdateCheckResult.Failed("无法解析 GitHub Release 响应数据")

                if (!SemVerComparator.isNewer(release.versionName, currentVersionName)) {
                    return@withContext UpdateCheckResult.UpToDate(currentVersionName, release.versionName)
                }

                if (respectIgnoredVersion && getIgnoredVersion() == release.versionName) {
                    return@withContext UpdateCheckResult.UpToDate(currentVersionName, release.versionName)
                }

                UpdateCheckResult.Available(release)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (e: Exception) {
            UpdateCheckResult.Failed("网络异常，检查更新失败：${e.message ?: "请检查网络连接"}")
        }
    }

    /**
     * 启动自动静默检查（默认每 12 小时最多自动检查一次，避免频繁请求）
     */
    fun shouldAutoCheckNow(nowMillis: Long = System.currentTimeMillis()): Boolean {
        val last = prefs.getLong(KEY_LAST_AUTO_CHECK_AT, 0L)
        return nowMillis - last >= AUTO_CHECK_INTERVAL_MS
    }

    fun markAutoChecked(nowMillis: Long = System.currentTimeMillis()) {
        prefs.edit().putLong(KEY_LAST_AUTO_CHECK_AT, nowMillis).apply()
    }

    fun ignoreVersion(versionName: String) {
        prefs.edit().putString(KEY_IGNORED_VERSION, versionName).apply()
    }

    fun getIgnoredVersion(): String? = prefs.getString(KEY_IGNORED_VERSION, null)

    /**
     * 清理旧安装包并流式下载新版 APK 至 cache/updates/ 目录
     */
    suspend fun downloadApk(
        info: ReleaseUpdateInfo,
        onProgress: (downloadedBytes: Long, totalBytes: Long) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        var tempFile: File? = null
        try {
            if (info.apkDownloadUrl.isBlank()) {
                error("该 Release 未附带可安装的 .apk 文件，请前往 GitHub 页面查看")
            }

            // 1. 下载前先彻底清理历史旧安装包与临时文件，同时严密保护数据库与凭证
            CacheCleanupManager.clearUpdateInstallers(appContext)
            // 2. 额外触发一次本地数据库快照保护（若数据库已存在）
            runCatching {
                val dbFile = appContext.getDatabasePath(GachaLogDatabase.DATABASE_NAME)
                DatabaseBackupManager.createBackupSnapshot(
                    dbFile = dbFile,
                    backupDir = DatabaseBackupManager.getBackupDir(appContext),
                    tag = "pre_update_${info.versionName}"
                )
            }

            val updatesDir = CacheCleanupManager.getUpdatesDir(appContext)
            val safeFileName = sanitizeApkFileName(info.apkAssetName.ifBlank { "GachaLog-${info.versionName}.apk" })
            val finalApk = File(updatesDir, safeFileName)
            tempFile = File(updatesDir, "$safeFileName.tmp")

            val request = Request.Builder()
                .url(info.apkDownloadUrl)
                .header("User-Agent", "GachaLog-Android/${BuildConfig.VERSION_NAME}")
                .get()
                .build()

            okHttpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("下载安装包失败（HTTP ${resp.code}）")
                }
                val body = resp.body ?: error("安装包响应体为空")
                val totalBytes = body.contentLength().takeIf { it > 0L } ?: info.apkSizeBytes
                var downloaded = 0L
                var lastReportAt = 0L

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            ensureActive()
                            val read = input.read(buffer)
                            if (read == -1) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            val now = System.currentTimeMillis()
                            if (now - lastReportAt >= 80L || (totalBytes > 0L && downloaded >= totalBytes)) {
                                lastReportAt = now
                                onProgress(downloaded, totalBytes)
                            }
                        }
                        output.flush()
                    }
                }

                if (downloaded <= 0L) {
                    error("下载得到的 APK 文件大小为 0")
                }
            }

            if (finalApk.exists()) finalApk.delete()
            val renamed = tempFile.renameTo(finalApk)
            if (!renamed) {
                tempFile.copyTo(finalApk, overwrite = true)
                tempFile.delete()
            }

            Result.success(finalApk)
        } catch (ce: CancellationException) {
            tempFile?.delete()
            throw ce
        } catch (e: Exception) {
            tempFile?.delete()
            Result.failure(e)
        }
    }

    /**
     * 检查是否具备“安装未知应用”权限（Android 8.0+）
     */
    fun canRequestPackageInstalls(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            appContext.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    /**
     * 构造跳转到系统“允许安装未知应用”开关页的 Intent
     */
    fun createInstallPermissionSettingsIntent(): Intent {
        return Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.parse("package:${appContext.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    /**
     * 通过 FileProvider 构造安全拉起系统安装器的 Intent（覆盖安装保留全部数据）
     */
    fun createInstallApkIntent(apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    internal fun parseReleaseJson(rawJson: String): ReleaseUpdateInfo? {
        val root = runCatching { json.parseToJsonElement(rawJson).jsonObject }.getOrNull() ?: return null
        if (root.bool("draft") == true) return null

        val tagName = root.string("tag_name").orEmpty().trim()
        if (tagName.isBlank()) return null
        val versionName = tagName.removePrefix("v").removePrefix("V")
        val releaseName = root.string("name").orEmpty().ifBlank { tagName }
        val changelog = root.string("body").orEmpty().ifBlank { "常规问题修复与体验优化。" }
        val publishedAt = root.string("published_at").orEmpty()
        val htmlUrl = root.string("html_url").orEmpty()

        val assets = root["assets"] as? JsonArray ?: JsonArray(emptyList())
        val apkAssets = assets.mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val name = obj.string("name").orEmpty()
            val url = obj.string("browser_download_url").orEmpty()
            val size = obj.long("size") ?: 0L
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                Triple(name, url, size)
            } else {
                null
            }
        }

        // 优先选择正式 release 包，避开 debug 测试包
        val preferredApk = apkAssets.firstOrNull { (name, _, _) ->
            name.contains("release", ignoreCase = true) && !name.contains("debug", ignoreCase = true)
        } ?: apkAssets.firstOrNull { (name, _, _) ->
            !name.contains("debug", ignoreCase = true)
        } ?: apkAssets.firstOrNull()

        return ReleaseUpdateInfo(
            tagName = tagName,
            versionName = versionName,
            releaseName = releaseName,
            changelog = changelog,
            publishedAt = publishedAt,
            htmlUrl = htmlUrl,
            apkAssetName = preferredApk?.first.orEmpty(),
            apkDownloadUrl = preferredApk?.second.orEmpty(),
            apkSizeBytes = preferredApk?.third ?: 0L
        )
    }

    private fun sanitizeApkFileName(raw: String): String {
        val clean = raw.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return if (clean.endsWith(".apk", ignoreCase = true)) clean else "$clean.apk"
    }

    private fun JsonObject.string(key: String): String? =
        (this[key] as? JsonPrimitive)?.contentOrNull

    private fun JsonObject.long(key: String): Long? =
        (this[key] as? JsonPrimitive)?.longOrNull

    private fun JsonObject.bool(key: String): Boolean? =
        (this[key] as? JsonPrimitive)?.booleanOrNull

    companion object {
        const val DEFAULT_GITHUB_API_BASE_URL = "https://api.github.com"
        private const val PREF_NAME = "app_update_prefs"
        private const val KEY_LAST_AUTO_CHECK_AT = "last_auto_check_at"
        private const val KEY_IGNORED_VERSION = "ignored_version"
        private const val AUTO_CHECK_INTERVAL_MS = 12L * 60 * 60 * 1000
    }
}
