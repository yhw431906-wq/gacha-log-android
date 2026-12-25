package com.gachalog.app.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import com.gachalog.app.core.database.dao.GachaRecordDao
import com.gachalog.app.core.database.dao.GameAccountDao
import com.gachalog.app.core.database.dao.PoolMetadataDao
import com.gachalog.app.core.database.dao.SyncLogDao
import com.gachalog.app.core.database.dao.VendorAccountDao
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.database.entity.SyncLogEntity
import com.gachalog.app.core.database.entity.VendorAccountEntity

@Database(
    entities = [
        VendorAccountEntity::class,
        GameAccountEntity::class,
        GachaRecordEntity::class,
        PoolMetadataEntity::class,
        SyncLogEntity::class
    ],
    version = GachaLogDatabase.CURRENT_VERSION,
    exportSchema = true
)
@TypeConverters(GachaTypeConverters::class)
abstract class GachaLogDatabase : RoomDatabase() {

    abstract fun vendorAccountDao(): VendorAccountDao
    abstract fun gameAccountDao(): GameAccountDao
    abstract fun gachaRecordDao(): GachaRecordDao
    abstract fun poolMetadataDao(): PoolMetadataDao
    abstract fun syncLogDao(): SyncLogDao

    companion object {
        const val DATABASE_NAME = "gacha_log.db"
        const val CURRENT_VERSION = 1

        /**
         * 预留大版本 Schema 迁移列表：每次升级 CURRENT_VERSION 时在此追加 Migration，
         * 严禁使用 fallbackToDestructiveMigration() 以防覆盖升级清空用户抽卡历史。
         */
        val ALL_MIGRATIONS: Array<Migration> = emptyArray()

        fun build(context: Context): GachaLogDatabase {
            val appContext = context.applicationContext
            // 若检测到旧版数据库即将发生 Schema 迁移，先自动创建快照备份
            DatabaseBackupManager.backupIfMigrationNeeded(
                context = appContext,
                dbName = DATABASE_NAME,
                targetVersion = CURRENT_VERSION
            )

            return Room.databaseBuilder(
                appContext,
                GachaLogDatabase::class.java,
                DATABASE_NAME
            )
                .addMigrations(*ALL_MIGRATIONS)
                .build()
        }
    }
}
