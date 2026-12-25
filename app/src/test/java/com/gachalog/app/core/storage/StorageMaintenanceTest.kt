package com.gachalog.app.core.storage

import android.app.Application
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.robolectric.annotation.Config
import com.gachalog.app.core.database.DatabaseBackupManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class)
class StorageMaintenanceTest {

    @Test
    fun databaseBackupManager_createsBackupBeforeMigrationAndTrimsOldOnes() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "test_migration_backup.db"
        val dbFile = context.getDatabasePath(dbName)
        dbFile.parentFile?.mkdirs()
        if (dbFile.exists()) dbFile.delete()

        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { db ->
            db.execSQL("CREATE TABLE sample(id INTEGER PRIMARY KEY, name TEXT)")
            db.execSQL("INSERT INTO sample VALUES(1, 'keep_me')")
            db.version = 1
        }

        // 版本一致时无需备份
        assertNull(DatabaseBackupManager.backupIfMigrationNeeded(context, dbName, targetVersion = 1))

        // 目标版本更高时自动创建备份快照
        val backup = DatabaseBackupManager.backupIfMigrationNeeded(context, dbName, targetVersion = 2)
        assertNotNull(backup)
        assertTrue(backup!!.exists())
        assertTrue(backup.name.contains("v1_to_v2"))

        // 验证轮转清理只保留最多 maxBackupsToKeep 份
        val tempBackupDir = File(context.cacheDir, "trim_test_backups").apply { mkdirs() }
        repeat(7) { idx ->
            val file = File(tempBackupDir, "gacha_log_test_$idx.db")
            file.writeText("snapshot_$idx")
            file.setLastModified(1_000_000L + idx * 1000L)
        }
        DatabaseBackupManager.trimOldBackups(tempBackupDir, maxToKeep = 3)
        val remaining = tempBackupDir.listFiles()?.map { it.name }?.sorted()
        assertEquals(listOf("gacha_log_test_4.db", "gacha_log_test_5.db", "gacha_log_test_6.db"), remaining)
    }

    @Test
    fun cacheCleanupManager_removesOldApkAndStaleTempFilesButKeepsUserData() {
        val context = ApplicationProvider.getApplicationContext<Context>()

        // 模拟存在用户数据库（绝不可被删除）
        val userDb = context.getDatabasePath("gacha_log.db")
        userDb.parentFile?.mkdirs()
        userDb.writeText("precious_user_records")

        // 模拟下载后的 APK 安装包与旧缓存
        val updatesDir = CacheCleanupManager.getUpdatesDir(context)
        val apkFile = File(updatesDir, "gacha-log-v0.2.0.apk").apply { writeBytes(ByteArray(1024)) }
        val tmpFile = File(updatesDir, "download.tmp").apply { writeBytes(ByteArray(512)) }

        val exportsDir = CacheCleanupManager.getExportsCacheDir(context)
        val staleExport = File(exportsDir, "old_export.json").apply {
            writeText("{}")
            setLastModified(System.currentTimeMillis() - 48L * 60 * 60 * 1000)
        }

        // 首次记录版本号 1
        CacheCleanupManager.performStartupCleanup(context, currentVersionCode = 1)
        assertFalse(apkFile.exists())
        assertFalse(tmpFile.exists())
        assertFalse(staleExport.exists())
        assertTrue("用户数据库必须完整保留", userDb.exists())
        assertEquals("precious_user_records", userDb.readText())

        // 模拟覆盖升级到版本 2：刚放进的 APK 和导出缓存都会被立刻清理
        val apkV2 = File(updatesDir, "gacha-log-v0.3.0.apk").apply { writeBytes(ByteArray(2048)) }
        val freshExport = File(exportsDir, "temp.csv").apply { writeText("a,b") }

        val summary = CacheCleanupManager.performStartupCleanup(context, currentVersionCode = 2)
        assertTrue(summary.wasPostUpgrade)
        assertTrue(summary.freedBytes >= 2048L)
        assertFalse(apkV2.exists())
        assertFalse(freshExport.exists())
        assertTrue("覆盖升级后用户数据库仍须完整保留", userDb.exists())
    }
}
