package com.gachalog.app.core.database.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.gachalog.app.core.database.entity.VendorAccountEntity
import com.gachalog.app.core.model.CredentialStatus
import com.gachalog.app.core.model.VendorType
import kotlinx.coroutines.flow.Flow

@Dao
interface VendorAccountDao {

    @Query("SELECT * FROM vendor_accounts ORDER BY updated_at DESC")
    fun observeAll(): Flow<List<VendorAccountEntity>>

    @Query("SELECT * FROM vendor_accounts WHERE vendor_type = :vendorType ORDER BY updated_at DESC")
    fun observeByVendor(vendorType: VendorType): Flow<List<VendorAccountEntity>>

    @Query("SELECT * FROM vendor_accounts WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): VendorAccountEntity?

    @Query("SELECT * FROM vendor_accounts WHERE vendor_type = :vendorType AND external_account_id = :externalId LIMIT 1")
    suspend fun findByExternalId(vendorType: VendorType, externalId: String): VendorAccountEntity?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(entity: VendorAccountEntity): Long

    @Update
    suspend fun update(entity: VendorAccountEntity)

    @Query("UPDATE vendor_accounts SET status = :status, updated_at = :updatedAt WHERE id = :id")
    suspend fun updateStatus(id: Long, status: CredentialStatus, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM vendor_accounts WHERE id = :id")
    suspend fun deleteById(id: Long)
}
