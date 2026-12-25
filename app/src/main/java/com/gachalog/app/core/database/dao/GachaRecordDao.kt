package com.gachalog.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import kotlinx.coroutines.flow.Flow

@Dao
interface GachaRecordDao {

    /**
     * 增量插入并自动去重：冲突时（同 game_id + server_channel + uid + record_id）直接忽略，
     * 返回列表中 != -1L 的元素个数即为本次实际新增条数。
     */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAllIgnore(records: List<GachaRecordEntity>): List<Long>

    @Query(
        """
        SELECT * FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        ORDER BY pulled_at ASC, sort_order ASC, record_id ASC
        """
    )
    fun observeRecordsAscending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): Flow<List<GachaRecordEntity>>

    @Query(
        """
        SELECT * FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        ORDER BY pulled_at ASC, sort_order ASC, record_id ASC
        """
    )
    suspend fun getRecordsAscending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): List<GachaRecordEntity>

    @Query(
        """
        SELECT * FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
          AND pool_category = :poolCategory
        ORDER BY pulled_at ASC, sort_order ASC, record_id ASC
        """
    )
    suspend fun getPoolRecordsAscending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        poolCategory: String
    ): List<GachaRecordEntity>

    @Query(
        """
        SELECT * FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        ORDER BY pulled_at DESC, sort_order DESC, record_id DESC
        """
    )
    fun observeRecordsDescending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): Flow<List<GachaRecordEntity>>

    @Query(
        """
        SELECT COUNT(*) FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        """
    )
    suspend fun countByAccount(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): Int

    @Query(
        """
        SELECT EXISTS(
            SELECT 1 FROM gacha_records
            WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
              AND record_id = :recordId
        )
        """
    )
    suspend fun existsRecord(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        recordId: String
    ): Boolean

    @Query(
        """
        SELECT record_id FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
          AND pool_category = :poolCategory
        ORDER BY pulled_at DESC, sort_order DESC, record_id DESC
        LIMIT 1
        """
    )
    suspend fun getLatestRecordId(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        poolCategory: String
    ): String?

    @Query(
        """
        DELETE FROM gacha_records
        WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid
        """
    )
    suspend fun deleteByAccount(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    )
}
