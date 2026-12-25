package com.gachalog.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel

/**
 * 抽卡记录主表（第四层：抽卡记录）
 * 核心去重唯一约束：(game_id, server_channel, uid, record_id)
 * 配合 DAO OnConflictStrategy.IGNORE，天然支持增量合并与多次导入幂等去重。
 */
@Entity(
    tableName = "gacha_records",
    indices = [
        Index(
            value = ["game_id", "server_channel", "uid", "record_id"],
            unique = true,
            name = "idx_gacha_records_unique_key"
        ),
        Index(
            value = ["game_id", "server_channel", "uid", "pool_category", "pulled_at", "sort_order", "record_id"],
            name = "idx_gacha_records_pool_timeline"
        ),
        Index(
            value = ["game_id", "server_channel", "uid", "rarity"],
            name = "idx_gacha_records_rarity"
        )
    ]
)
data class GachaRecordEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "local_id")
    val localId: Long = 0,
    @ColumnInfo(name = "game_id")
    val gameId: GameId,
    @ColumnInfo(name = "server_channel")
    val serverChannel: ServerChannel,
    @ColumnInfo(name = "uid")
    val uid: String,
    @ColumnInfo(name = "record_id")
    val recordId: String,
    @ColumnInfo(name = "pool_category")
    val poolCategory: String,
    @ColumnInfo(name = "raw_pool_type")
    val rawPoolType: String,
    @ColumnInfo(name = "pool_id")
    val poolId: String = "",
    @ColumnInfo(name = "pool_name")
    val poolName: String = "",
    @ColumnInfo(name = "item_id")
    val itemId: String = "",
    @ColumnInfo(name = "item_name")
    val itemName: String,
    @ColumnInfo(name = "item_type")
    val itemType: String = "",
    @ColumnInfo(name = "rarity")
    val rarity: Int,
    @ColumnInfo(name = "is_new")
    val isNew: Boolean? = null,
    @ColumnInfo(name = "is_free")
    val isFree: Boolean = false,
    @ColumnInfo(name = "pulled_at")
    val pulledAt: Long,
    @ColumnInfo(name = "raw_time_text")
    val rawTimeText: String = "",
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "extra_json")
    val extraJson: String? = null
)
