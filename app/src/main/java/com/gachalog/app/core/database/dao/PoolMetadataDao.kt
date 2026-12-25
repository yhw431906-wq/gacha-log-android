package com.gachalog.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.model.GameId
import kotlinx.coroutines.flow.Flow

@Dao
interface PoolMetadataDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(items: List<PoolMetadataEntity>)

    @Query("SELECT * FROM pool_metadata WHERE game_id = :gameId")
    fun observeByGame(gameId: GameId): Flow<List<PoolMetadataEntity>>

    @Query("SELECT * FROM pool_metadata WHERE game_id = :gameId")
    suspend fun getByGame(gameId: GameId): List<PoolMetadataEntity>

    @Query("SELECT * FROM pool_metadata WHERE game_id = :gameId AND pool_id = :poolId LIMIT 1")
    suspend fun getById(gameId: GameId, poolId: String): PoolMetadataEntity?
}
