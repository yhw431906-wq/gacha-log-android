package com.gachalog.app.core.database.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel

/**
 * 游戏角色 UID 表（第二/三层：游戏模块 → 角色 UID）
 * 唯一约束：(game_id, server_channel, uid)
 */
@Entity(
    tableName = "game_accounts",
    foreignKeys = [
        ForeignKey(
            entity = VendorAccountEntity::class,
            parentColumns = ["id"],
            childColumns = ["vendor_account_id"],
            onDelete = ForeignKey.SET_NULL
        )
    ],
    indices = [
        Index(value = ["game_id", "server_channel", "uid"], unique = true),
        Index(value = ["vendor_account_id"])
    ]
)
data class GameAccountEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    @ColumnInfo(name = "vendor_account_id")
    val vendorAccountId: Long? = null,
    @ColumnInfo(name = "game_id")
    val gameId: GameId,
    @ColumnInfo(name = "server_channel")
    val serverChannel: ServerChannel,
    @ColumnInfo(name = "uid")
    val uid: String,
    @ColumnInfo(name = "nickname")
    val nickname: String = "",
    @ColumnInfo(name = "timezone_offset")
    val timezoneOffset: Int = 8,
    @ColumnInfo(name = "auth_source")
    val authSource: AccountAuthSource = AccountAuthSource.VENDOR_LINKED,
    @ColumnInfo(name = "is_active")
    val isActive: Boolean = false,
    @ColumnInfo(name = "last_sync_at")
    val lastSyncAt: Long? = null,
    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis()
)
