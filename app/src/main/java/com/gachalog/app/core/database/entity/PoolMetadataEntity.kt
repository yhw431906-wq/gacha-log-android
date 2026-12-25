package com.gachalog.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import com.gachalog.app.core.model.GameId

/**
 * 卡池元数据与当期 UP 规则缓存表（用于准确判定是否歪池）
 */
@Entity(
    tableName = "pool_metadata",
    primaryKeys = ["game_id", "pool_id"]
)
data class PoolMetadataEntity(
    @ColumnInfo(name = "game_id")
    val gameId: GameId,
    @ColumnInfo(name = "pool_id")
    val poolId: String,
    @ColumnInfo(name = "pool_category")
    val poolCategory: String,
    @ColumnInfo(name = "pool_name")
    val poolName: String,
    @ColumnInfo(name = "up_high_rarity_json")
    val upHighRarityJson: String = "[]",
    @ColumnInfo(name = "start_at")
    val startAt: Long? = null,
    @ColumnInfo(name = "end_at")
    val endAt: Long? = null,
    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)
