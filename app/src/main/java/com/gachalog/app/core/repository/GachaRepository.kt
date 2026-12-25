package com.gachalog.app.core.repository

import com.gachalog.app.core.database.GachaLogDatabase
import com.gachalog.app.core.database.entity.GachaRecordEntity
import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.database.entity.PoolMetadataEntity
import com.gachalog.app.core.database.entity.SyncLogEntity
import com.gachalog.app.core.database.entity.VendorAccountEntity
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.CredentialStatus
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.SyncStatus
import com.gachalog.app.core.model.VendorType
import com.gachalog.app.core.security.CredentialStore
import com.gachalog.app.core.security.VendorCredentialPayload
import kotlinx.coroutines.flow.Flow

data class IncrementalInsertResult(
    val fetchedCount: Int,
    val insertedCount: Int,
    val skippedCount: Int
)

class GachaRepository(
    private val database: GachaLogDatabase,
    private val credentialStore: CredentialStore
) {
    private val vendorDao = database.vendorAccountDao()
    private val accountDao = database.gameAccountDao()
    private val recordDao = database.gachaRecordDao()
    private val poolMetaDao = database.poolMetadataDao()
    private val syncLogDao = database.syncLogDao()

    fun observeVendorAccounts(): Flow<List<VendorAccountEntity>> = vendorDao.observeAll()

    fun observeAllGameAccounts(): Flow<List<GameAccountEntity>> = accountDao.observeAll()

    fun observeGameAccounts(gameId: GameId): Flow<List<GameAccountEntity>> =
        accountDao.observeByGame(gameId)

    fun observeActiveAccount(gameId: GameId): Flow<GameAccountEntity?> =
        accountDao.observeActiveAccount(gameId)

    fun observeRecordsAscending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): Flow<List<GachaRecordEntity>> = recordDao.observeRecordsAscending(gameId, channel, uid)

    fun observeRecordsDescending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): Flow<List<GachaRecordEntity>> = recordDao.observeRecordsDescending(gameId, channel, uid)

    fun observePoolMetadata(gameId: GameId): Flow<List<PoolMetadataEntity>> =
        poolMetaDao.observeByGame(gameId)

    fun observeRecentSyncLogs(limit: Int = 50): Flow<List<SyncLogEntity>> =
        syncLogDao.observeRecent(limit)

    suspend fun getRecordsAscending(
        gameId: GameId,
        channel: ServerChannel,
        uid: String
    ): List<GachaRecordEntity> = recordDao.getRecordsAscending(gameId, channel, uid)

    suspend fun getPoolMetadata(gameId: GameId): List<PoolMetadataEntity> =
        poolMetaDao.getByGame(gameId)

    suspend fun upsertPoolMetadata(items: List<PoolMetadataEntity>) {
        if (items.isNotEmpty()) {
            poolMetaDao.upsertAll(items)
        }
    }

    suspend fun upsertVendorAccount(
        vendorType: VendorType,
        externalAccountId: String,
        displayLabel: String,
        authMethod: AuthMethod,
        credentialPayload: VendorCredentialPayload
    ): VendorAccountEntity {
        val now = System.currentTimeMillis()
        val existing = vendorDao.findByExternalId(vendorType, externalAccountId)
        val credentialKey = existing?.credentialKey
            ?: "cred_${vendorType.name.lowercase()}_${externalAccountId.hashCode().toUInt()}"

        credentialStore.saveCredential(credentialKey, credentialPayload)

        return if (existing != null) {
            val updated = existing.copy(
                displayLabel = displayLabel.ifBlank { existing.displayLabel },
                authMethod = authMethod,
                status = CredentialStatus.VALID,
                updatedAt = now
            )
            vendorDao.update(updated)
            updated
        } else {
            val entity = VendorAccountEntity(
                vendorType = vendorType,
                externalAccountId = externalAccountId,
                displayLabel = displayLabel,
                authMethod = authMethod,
                credentialKey = credentialKey,
                status = CredentialStatus.VALID,
                createdAt = now,
                updatedAt = now
            )
            val id = vendorDao.insertIgnore(entity)
            if (id != -1L) {
                entity.copy(id = id)
            } else {
                vendorDao.findByExternalId(vendorType, externalAccountId)
                    ?: error("Failed to upsert vendor account")
            }
        }
    }

    suspend fun getVendorCredential(vendorAccountId: Long): VendorCredentialPayload? {
        val vendor = vendorDao.getById(vendorAccountId) ?: return null
        return credentialStore.getCredential(vendor.credentialKey)
    }

    /**
     * 清除厂商登录态（退出登录），但完整保留关联角色与本地已存抽卡记录。
     */
    suspend fun clearVendorCredential(vendorAccountId: Long) {
        val vendor = vendorDao.getById(vendorAccountId) ?: return
        credentialStore.removeCredential(vendor.credentialKey)
        vendorDao.updateStatus(vendorAccountId, CredentialStatus.REVOKED)
    }

    suspend fun upsertGameAccount(
        gameId: GameId,
        serverChannel: ServerChannel,
        uid: String,
        nickname: String = "",
        vendorAccountId: Long? = null,
        authSource: AccountAuthSource = AccountAuthSource.VENDOR_LINKED,
        timezoneOffset: Int = 8,
        activateIfFirst: Boolean = true
    ): GameAccountEntity {
        val existing = accountDao.findAccount(gameId, serverChannel, uid)
        if (existing != null) {
            val updated = existing.copy(
                vendorAccountId = vendorAccountId ?: existing.vendorAccountId,
                nickname = nickname.ifBlank { existing.nickname },
                authSource = if (vendorAccountId != null) AccountAuthSource.VENDOR_LINKED else existing.authSource,
                timezoneOffset = timezoneOffset
            )
            accountDao.update(updated)
            return updated
        }

        val entity = GameAccountEntity(
            vendorAccountId = vendorAccountId,
            gameId = gameId,
            serverChannel = serverChannel,
            uid = uid,
            nickname = nickname,
            timezoneOffset = timezoneOffset,
            authSource = authSource,
            isActive = false
        )
        val newId = accountDao.insertIgnore(entity)
        val saved = if (newId != -1L) {
            entity.copy(id = newId)
        } else {
            accountDao.findAccount(gameId, serverChannel, uid)
                ?: error("Failed to upsert game account")
        }

        if (activateIfFirst) {
            val currentAccounts = accountDao.getById(saved.id)
            if (currentAccounts != null && !currentAccounts.isActive) {
                // 如果该游戏下目前没有激活账号，自动激活新账号
                setActiveAccountIfNone(gameId, saved.id)
            }
        }
        return accountDao.getById(saved.id) ?: saved
    }

    private suspend fun setActiveAccountIfNone(gameId: GameId, candidateId: Long) {
        // 简单直接：当候选为该游戏首个账号或尚无激活账号时设为激活
        val candidate = accountDao.getById(candidateId) ?: return
        if (!candidate.isActive) {
            accountDao.setActiveAccount(gameId, candidateId)
        }
    }

    suspend fun switchActiveAccount(gameId: GameId, accountId: Long) {
        accountDao.setActiveAccount(gameId, accountId)
    }

    suspend fun recordExists(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        recordId: String
    ): Boolean = recordDao.existsRecord(gameId, channel, uid, recordId)

    /**
     * 增量去重保存抽卡记录，同时写入同步/导入日志并更新账号最近同步时间。
     */
    suspend fun insertRecordsIncremental(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        records: List<GachaRecordEntity>,
        source: SyncSource,
        message: String = ""
    ): IncrementalInsertResult {
        val rowIds = if (records.isEmpty()) emptyList() else recordDao.insertAllIgnore(records)
        val insertedCount = rowIds.count { it != -1L }
        val fetchedCount = records.size
        val skippedCount = fetchedCount - insertedCount

        val now = System.currentTimeMillis()
        accountDao.findAccount(gameId, channel, uid)?.let { account ->
            accountDao.updateLastSyncAt(account.id, now)
        }

        syncLogDao.insert(
            SyncLogEntity(
                gameId = gameId,
                serverChannel = channel,
                uid = uid,
                source = source,
                fetchedCount = fetchedCount,
                insertedCount = insertedCount,
                status = SyncStatus.SUCCESS,
                message = message,
                createdAt = now
            )
        )
        syncLogDao.trimOldLogs()

        return IncrementalInsertResult(
            fetchedCount = fetchedCount,
            insertedCount = insertedCount,
            skippedCount = skippedCount
        )
    }

    suspend fun logSyncFailure(
        gameId: GameId,
        channel: ServerChannel,
        uid: String,
        source: SyncSource,
        errorMessage: String
    ) {
        syncLogDao.insert(
            SyncLogEntity(
                gameId = gameId,
                serverChannel = channel,
                uid = uid,
                source = source,
                fetchedCount = 0,
                insertedCount = 0,
                status = SyncStatus.FAILED,
                message = errorMessage
            )
        )
        syncLogDao.trimOldLogs()
    }

    /**
     * 删除角色及其所有本地抽卡记录（需 UI 二次确认调用）。
     */
    suspend fun deleteGameAccountAndRecords(accountId: Long) {
        val account = accountDao.getById(accountId) ?: return
        recordDao.deleteByAccount(account.gameId, account.serverChannel, account.uid)
        accountDao.deleteById(accountId)
    }
}
