package com.gachalog.app.core.update

import java.io.File

/**
 * GitHub Releases 最新版本信息
 */
data class ReleaseUpdateInfo(
    val tagName: String,
    val versionName: String,
    val releaseName: String,
    val changelog: String,
    val publishedAt: String,
    val htmlUrl: String,
    val apkAssetName: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long
)

/**
 * 应用内更新交互状态机
 */
sealed interface AppUpdateUiState {
    data object Idle : AppUpdateUiState
    data object Checking : AppUpdateUiState
    data class UpdateAvailable(val info: ReleaseUpdateInfo) : AppUpdateUiState
    data class Downloading(
        val info: ReleaseUpdateInfo,
        val downloadedBytes: Long,
        val totalBytes: Long
    ) : AppUpdateUiState {
        val progress: Float
            get() = if (totalBytes > 0L) {
                (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            } else {
                0f
            }
    }

    data class ReadyToInstall(
        val info: ReleaseUpdateInfo,
        val apkFile: File
    ) : AppUpdateUiState

    data class Error(
        val message: String,
        val retryInfo: ReleaseUpdateInfo? = null
    ) : AppUpdateUiState
}

/**
 * 语义化版本号比较器：
 * 支持 v0.1.0 / 0.1.0-debug / 0.10.2 / 1.2.0-beta.1，
 * 避免按字典序误判 "0.10.0" < "0.2.0"。
 */
object SemVerComparator {

    data class ParsedVersion(
        val major: Int,
        val minor: Int,
        val patch: Int,
        val preRelease: String
    )

    fun parse(raw: String): ParsedVersion {
        val cleaned = raw.trim()
            .removePrefix("v")
            .removePrefix("V")
            .removeSuffix("-debug")
            .trim()
        val mainPart = cleaned.substringBefore("-")
        val preRelease = if (cleaned.contains("-")) cleaned.substringAfter("-") else ""
        val segments = mainPart.split(".")
        return ParsedVersion(
            major = segments.getOrNull(0)?.toIntOrNull() ?: 0,
            minor = segments.getOrNull(1)?.toIntOrNull() ?: 0,
            patch = segments.getOrNull(2)?.toIntOrNull() ?: 0,
            preRelease = preRelease
        )
    }

    /**
     * 返回 > 0 表示 remoteVersion 比 currentVersion 更新；
     * 返回 0 表示同版本；返回 < 0 表示远端更旧。
     */
    fun compare(remoteVersion: String, currentVersion: String): Int {
        val r = parse(remoteVersion)
        val c = parse(currentVersion)
        if (r.major != c.major) return r.major.compareTo(c.major)
        if (r.minor != c.minor) return r.minor.compareTo(c.minor)
        if (r.patch != c.patch) return r.patch.compareTo(c.patch)

        // 同数字版本：正式版（无 preRelease）> 预发布版
        return when {
            r.preRelease.isEmpty() && c.preRelease.isEmpty() -> 0
            r.preRelease.isEmpty() && c.preRelease.isNotEmpty() -> 1
            r.preRelease.isNotEmpty() && c.preRelease.isEmpty() -> -1
            else -> r.preRelease.compareTo(c.preRelease)
        }
    }

    fun isNewer(remoteVersion: String, currentVersion: String): Boolean =
        compare(remoteVersion, currentVersion) > 0
}
