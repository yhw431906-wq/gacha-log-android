package com.gachalog.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import kotlinx.coroutines.flow.Flow

@Dao
interface GameAccountDao {

    @Query("SELECT * FROM game_accounts ORDER BY game_id ASC, is_active DESC, created_at ASC")
    fun observeAll(): Flow<List<GameAccountEntity>>

    @Query("SELECT * FROM game_accounts WHERE game_id = :gameId ORDER BY is_active DESC, created_at ASC")
    fun observeByGame(gameId: GameId): Flow<List<GameAccountEntity>>

    @Query("SELECT * FROM game_accounts WHERE game_id = :gameId AND is_active = 1 LIMIT 1")
    fun observeActiveAccount(gameId: GameId): Flow<GameAccountEntity?>

    @Query("SELECT * FROM game_accounts WHERE game_id = :gameId AND server_channel = :channel AND uid = :uid LIMIT 1")
    suspend fun findAccount(gameId: GameId, channel: ServerChannel, uid: String): GameAccountEntity?

    @Query("SELECT * FROM game_accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): GameAccountEntity?

    @Query("SELECT * FROM game_accounts WHERE vendor_account_id = :vendorAccountId")
    suspend fun getByVendorAccount(vendorAccountId: Long): List<GameAccountEntity>

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: GameAccountEntity): Long

    @Update
    suspend fun update(entity: GameAccountEntity)

    @Query("UPDATE game_accounts SET is_active = 0 WHERE game_id = :gameId")
    suspend fun clearActiveForGame(gameId: GameId)

    @Query("UPDATE game_accounts SET is_active = 1 WHERE id = :accountId")
    suspend fun markActive(accountId: Long)

    @Transaction
    suspend fun setActiveAccount(gameId: GameId, accountId: Long) {
        clearActiveForGame(gameId)
        markActive(accountId)
    }

    @Query("UPDATE game_accounts SET last_sync_at = :syncAt WHERE id = :accountId")
    suspend fun updateLastSyncAt(accountId: Long, syncAt: Long)

    @Query("DELETE FROM game_accounts WHERE id = :accountId")
    suspend fun deleteById(accountId: Long)
}
