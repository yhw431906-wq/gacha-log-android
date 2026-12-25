package com.gachalog.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.SyncStatus

/**
 * 同步与导入日志表
 */
@Entity(
    tableName = "sync_logs",
    indices = [
        Index(value = ["game_id", "server_channel", "uid", "created_at"])
    ]
)
data class SyncLogEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "game_id")
    val gameId: GameId,
    @ColumnInfo(name = "server_channel")
    val serverChannel: ServerChannel,
    @ColumnInfo(name = "uid")
    val uid: String,
    @ColumnInfo(name = "source")
    val source: SyncSource,
    @ColumnInfo(name = "fetched_count")
    val fetchedCount: Int = 0,
    @ColumnInfo(name = "inserted_count")
    val insertedCount: Int = 0,
    @ColumnInfo(name = "status")
    val status: SyncStatus,
    @ColumnInfo(name = "message")
    val message: String = "",
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)
