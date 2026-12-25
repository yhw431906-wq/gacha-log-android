package com.gachalog.app.core.storage

import android.content.Context
import java.io.File

/**
 * 缓存与安装包清理器：
 * 严格遵循“覆盖更新后自动清理旧 APK 安装包和无用临时文件，但 100% 保留数据库、加密凭证与备份”原则。
 */
object CacheCleanupManager {

    const val UPDATES_CACHE_DIR = "updates"
    const val EXPORTS_CACHE_DIR = "exports"
    private const val PREF_NAME = "app_maintenance_meta"
    private const val KEY_LAST_VERSION_CODE = "last_version_code"

    fun getUpdatesDir(context: Context): File =
        File(context.cacheDir, UPDATES_CACHE_DIR).apply { if (!exists()) mkdirs() }

    fun getExportsCacheDir(context: Context): File =
        File(context.cacheDir, EXPORTS_CACHE_DIR).apply { if (!exists()) mkdirs() }

    /**
     * App 启动时调用：
     * 1. 清理所有残留的更新包（.apk / .tmp），无论是刚完成覆盖升级还是上次下载中断遗留；
     * 2. 清理超过 24 小时的临时导出缓存文件；
     * 3. 检测是否刚完成版本升级并记录最新版本号（绝不触碰 databases/、加密凭证与 db_backups/）。
     */
    fun performStartupCleanup(context: Context, currentVersionCode: Int): CleanupSummary {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val lastVersionCode = prefs.getInt(KEY_LAST_VERSION_CODE, -1)
        val isPostUpgrade = lastVersionCode != -1 && currentVersionCode > lastVersionCode

        val deletedApkBytes = clearUpdateInstallers(context)
        val deletedTempBytes = clearStaleTempFiles(
            dir = getExportsCacheDir(context),
            maxAgeMillis = if (isPostUpgrade) 0L else 24L * 60 * 60 * 1000
        )

        if (lastVersionCode != currentVersionCode) {
            prefs.edit().putInt(KEY_LAST_VERSION_CODE, currentVersionCode).apply()
        }

        return CleanupSummary(
            wasPostUpgrade = isPostUpgrade,
            freedBytes = deletedApkBytes + deletedTempBytes
        )
    }

    /**
     * 清理 updates/ 目录中全部旧安装包与临时分片文件（在开始新下载前或启动后调用）。
     */
    fun clearUpdateInstallers(context: Context): Long {
        val dir = File(context.cacheDir, UPDATES_CACHE_DIR)
        if (!dir.exists()) return 0L
        return deleteDirectoryContents(dir)
    }

    internal fun clearStaleTempFiles(dir: File, maxAgeMillis: Long, nowMillis: Long = System.currentTimeMillis()): Long {
        if (!dir.exists()) return 0L
        var freed = 0L
        dir.listFiles()?.forEach { file ->
            val age = nowMillis - file.lastModified()
            if (maxAgeMillis <= 0L || age >= maxAgeMillis) {
                freed += deleteRecursivelyAndMeasure(file)
            }
        }
        return freed
    }

    private fun deleteDirectoryContents(dir: File): Long {
        var freed = 0L
        dir.listFiles()?.forEach { child ->
            freed += deleteRecursivelyAndMeasure(child)
        }
        return freed
    }

    private fun deleteRecursivelyAndMeasure(target: File): Long {
        if (!target.exists()) return 0L
        var freed = 0L
        if (target.isDirectory) {
            target.listFiles()?.forEach { child ->
                freed += deleteRecursivelyAndMeasure(child)
            }
        } else {
            freed += target.length()
        }
        runCatching { target.delete() }
        return freed
    }

    data class CleanupSummary(
        val wasPostUpgrade: Boolean,
        val freedBytes: Long
    )
}
