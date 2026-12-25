package com.gachalog.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gachalog.app.core.database.entity.SyncLogEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncLogDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(log: SyncLogEntity): Long

    @Query("SELECT * FROM sync_logs ORDER BY created_at DESC LIMIT :limit")
    fun observeRecent(limit: Int = 50): Flow<List<SyncLogEntity>>

    @Query(
        """
        SELECT * FROM sync_logs
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        ORDER BY created_at DESC
        LIMIT :limit
        """
    )
    fun observeByAccount(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        limit: Int = 20
    ): Flow<List<SyncLogEntity>>

    @Query("DELETE FROM sync_logs WHERE id NOT IN (SELECT id FROM sync_logs ORDER BY created_at DESC LIMIT :keepCount)")
    suspend fun trimOldLogs(keepCount: Int = 200)
}
