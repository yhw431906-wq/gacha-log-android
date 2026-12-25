package com.gachalog.app.core.database

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 数据库迁移前自动备份工具：
 * 在 Room 打开数据库并执行 Schema 迁移前检查当前本地库版本，
 * 若存在旧版本数据库则先自动备份至应用私有目录 files/db_backups/，并轮转保留最近 N 份。
 */
object DatabaseBackupManager {

    private const val BACKUP_DIR_NAME = "db_backups"
    private const val MAX_BACKUPS_TO_KEEP = 5

    fun getBackupDir(context: Context): File {
        return File(context.filesDir, BACKUP_DIR_NAME).apply {
            if (!exists()) mkdirs()
        }
    }

    /**
     * 检查数据库是否即将发生升级迁移；如果是，则先将原数据库文件快照备份。
     * @return 备份成功时返回备份文件，无需备份或失败时返回 null（不阻塞启动）。
     */
    fun backupIfMigrationNeeded(
        context: Context,
        dbName: String,
        targetVersion: Int
    ): File? {
        val dbFile = context.getDatabasePath(dbName)
        if (!dbFile.exists() || dbFile.length() == 0L) {
            return null
        }

        val currentVersion = readDatabaseUserVersion(dbFile) ?: return null
        if (currentVersion <= 0 || currentVersion >= targetVersion) {
            return null
        }

        return createBackupSnapshot(
            dbFile = dbFile,
            backupDir = getBackupDir(context),
            tag = "v${currentVersion}_to_v${targetVersion}"
        )
    }

    /**
     * 也可供设置页手动触发或单元测试直接调用。
     */
    fun createBackupSnapshot(
        dbFile: File,
        backupDir: File,
        tag: String = "manual",
        maxBackupsToKeep: Int = MAX_BACKUPS_TO_KEEP
    ): File? {
        if (!dbFile.exists() || dbFile.length() == 0L) return null
        if (!backupDir.exists()) backupDir.mkdirs()

        // 若处于 WAL 模式，尽量先尝试 checkpoint，确保主库文件包含最新数据
        runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READWRITE
            ).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        }

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val backupFile = File(backupDir, "gacha_log_${tag}_${timestamp}.db")

        return runCatching {
            dbFile.copyTo(backupFile, overwrite = true)
            trimOldBackups(backupDir, maxBackupsToKeep)
            backupFile
        }.getOrNull()
    }

    fun listBackups(context: Context): List<File> {
        val dir = getBackupDir(context)
        return dir.listFiles { file -> file.isFile && file.name.endsWith(".db") }
            ?.sortedByDescending { it.lastModified() }
            ?: emptyList()
    }

    internal fun trimOldBackups(backupDir: File, maxToKeep: Int) {
        val backups = backupDir.listFiles { file -> file.isFile && file.name.endsWith(".db") }
            ?.sortedByDescending { it.lastModified() }
            ?: return
        if (backups.size > maxToKeep) {
            backups.drop(maxToKeep).forEach { runCatching { it.delete() } }
        }
    }

    private fun readDatabaseUserVersion(dbFile: File): Int? {
        return runCatching {
            SQLiteDatabase.openDatabase(
                dbFile.path,
                null,
                SQLiteDatabase.OPEN_READONLY
            ).use { db ->
                db.version
            }
        }.getOrNull()
    }
}
