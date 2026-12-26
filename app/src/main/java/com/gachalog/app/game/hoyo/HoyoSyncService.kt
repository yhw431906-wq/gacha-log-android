package com.gachalog.app.game.hoyo

import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.VendorType
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.VendorCredentialPayload

data class HoyoSyncSummary(
    val syncedRolesCount: Int,
    val fetchedCount: Int,
    val insertedCount: Int,
    val skippedCount: Int,
    val primaryUid: String,
    val gameId: GameId
)

/**
 * 米哈游体系业务编排服务：
 * 负责将 MiyoushePassportClient、HoyoGachaClient、HoyoUrlParser 与 Room/加密存储串成完整闭环。
 */
class HoyoSyncService(
    val passportClient: MiyoushePassportClient,
    private val gachaClient: HoyoGachaClient,
    private val repository: GachaRepository
) {

    /**
     * 保存米游社登录态 → 查询绑定官服角色（星铁，未来自动扩展原神/绝区零）→ 换取 authkey → 增量拉取入库
     */
    suspend fun bindSessionAndSync(
        session: MiyousheSession,
        authMethod: AuthMethod,
        targetGame: GameId = GameId.HSR,
        incremental: Boolean = true,
        onProgress: (HoyoSyncProgress) -> Unit = {}
    ): Result<HoyoSyncSummary> = runCatching {
        val gameConfig = HoyoGameRegistry.configFor(targetGame)
            ?: error("暂不支持的游戏：$targetGame")

        // 1. 加密保存 stoken / mid / aid（绝不落明文库）
        val vendorAccount = repository.upsertVendorAccount(
            vendorType = VendorType.MIHOYO,
            externalAccountId = session.aid,
            displayLabel = session.maskedMobile.ifBlank { "米游社 ${session.aid}" },
            authMethod = authMethod,
            credentialPayload = VendorCredentialPayload(
                primaryToken = session.stoken,
                secondaryToken = session.mid,
                deviceId = session.deviceId,
                extra = mapOf("aid" to session.aid)
            )
        )

        // 2. 获取该通行证下绑定的目标游戏角色（默认仅官服）
        val allRoles = passportClient.getBoundGameRoles(session, gameBizFilter = gameConfig.gameBiz)
            .getOrThrow()
        val officialRoles = allRoles.filter { isOfficialRegion(it.region) }
        val rolesToSync = officialRoles.ifEmpty { allRoles }
        if (rolesToSync.isEmpty()) {
            error("该米游社账号未绑定《${targetGame.displayName}》角色")
        }

        var totalFetched = 0
        var totalInserted = 0
        var totalSkipped = 0

        for (role in rolesToSync) {
            val channel = inferServerChannel(role.region, role.gameUid)
            repository.upsertGameAccount(
                gameId = targetGame,
                serverChannel = channel,
                uid = role.gameUid,
                nickname = role.nickname,
                vendorAccountId = vendorAccount.id,
                authSource = AccountAuthSource.VENDOR_LINKED,
                timezoneOffset = 8,
                activateIfFirst = true
            )

            val authKey = passportClient.generateAuthKey(
                session = session,
                gameBiz = role.gameBiz.ifBlank { gameConfig.gameBiz },
                gameUid = role.gameUid,
                region = role.region.ifBlank { gameConfig.defaultRegion }
            ).getOrThrow()

            val batch = gachaClient.fetchAllPools(
                config = gameConfig,
                authKey = authKey.authKey,
                authKeyVer = authKey.authKeyVer,
                signType = authKey.signType,
                gameBiz = role.gameBiz.ifBlank { gameConfig.gameBiz },
                region = role.region.ifBlank { gameConfig.defaultRegion },
                serverChannel = channel,
                knownUid = role.gameUid,
                incremental = incremental,
                existsLocally = { uid, recId ->
                    repository.recordExists(targetGame, channel, uid, recId)
                },
                onProgress = onProgress
            ).getOrThrow()

            val insertRes = repository.insertRecordsIncremental(
                gameId = targetGame,
                channel = channel,
                uid = role.gameUid,
                records = batch.records,
                source = SyncSource.OFFICIAL_SYNC,
                message = "米游社直连增量同步"
            )
            totalFetched += insertRes.fetchedCount
            totalInserted += insertRes.insertedCount
            totalSkipped += insertRes.skippedCount
        }

        HoyoSyncSummary(
            syncedRolesCount = rolesToSync.size,
            fetchedCount = totalFetched,
            insertedCount = totalInserted,
            skippedCount = totalSkipped,
            primaryUid = rolesToSync.first().gameUid,
            gameId = targetGame
        )
    }

    /**
     * 对已绑定米游社通行证的角色执行一键增量同步
     */
    suspend fun syncLinkedAccount(
        account: GameAccountEntity,
        incremental: Boolean = true,
        onProgress: (HoyoSyncProgress) -> Unit = {}
    ): Result<HoyoSyncSummary> = runCatching {
        val vendorId = account.vendorAccountId
            ?: error("该账号未绑定米游社通行证，请先通过扫码/短信登录或粘贴抽卡链接同步")
        val cred = repository.getVendorCredential(vendorId)
            ?: error("本地登录凭证已清除或失效，请重新登录米游社")
        val gameConfig = HoyoGameRegistry.configFor(account.gameId)
            ?: error("暂不支持的游戏：${account.gameId.displayName}")

        val aid = cred.extra["aid"].orEmpty()
        val session = MiyousheSession(
            aid = aid,
            mid = cred.secondaryToken,
            stoken = cred.primaryToken,
            maskedMobile = "",
            deviceId = cred.deviceId.ifBlank { MiyoushePassportClient.newDeviceId() }
        )

        val region = resolveRegionForAccount(account, gameConfig)
        val authKey = passportClient.generateAuthKey(
            session = session,
            gameBiz = gameConfig.gameBiz,
            gameUid = account.uid,
            region = region
        ).getOrElse { err ->
            repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
            throw err
        }

        val batch = gachaClient.fetchAllPools(
            config = gameConfig,
            authKey = authKey.authKey,
            authKeyVer = authKey.authKeyVer,
            signType = authKey.signType,
            gameBiz = gameConfig.gameBiz,
            region = region,
            serverChannel = account.serverChannel,
            knownUid = account.uid,
            incremental = incremental,
            existsLocally = { uid, recId ->
                repository.recordExists(account.gameId, account.serverChannel, uid, recId)
            },
            onProgress = onProgress
        ).getOrElse { err ->
            repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
            throw err
        }

        val insertRes = repository.insertRecordsIncremental(
            gameId = account.gameId,
            channel = account.serverChannel,
            uid = account.uid,
            records = batch.records,
            source = SyncSource.OFFICIAL_SYNC,
            message = if (incremental) "一键增量同步" else "全量补漏同步"
        )

        HoyoSyncSummary(
            syncedRolesCount = 1,
            fetchedCount = insertRes.fetchedCount,
            insertedCount = insertRes.insertedCount,
            skippedCount = insertRes.skippedCount,
            primaryUid = account.uid,
            gameId = account.gameId
        )
    }

    /**
     * 兜底入口：直接通过粘贴抽卡记录链接（URL）拉取并增量入库
     */
    suspend fun syncFromPastedUrl(
        rawUrl: String,
        fallbackGame: GameId = GameId.HSR,
        incremental: Boolean = true,
        onProgress: (HoyoSyncProgress) -> Unit = {}
    ): Result<HoyoSyncSummary> = runCatching {
        val parsed = HoyoUrlParser.parse(rawUrl, fallbackGame).getOrThrow()
        val gameId = parsed.gameConfig.gameId
        val preliminaryChannel = inferServerChannel(parsed.region, "")

        val batch = gachaClient.fetchAllPools(
            config = parsed.gameConfig,
            apiBaseUrl = parsed.apiBaseUrl,
            authKey = parsed.authKey,
            authKeyVer = parsed.authKeyVer,
            signType = parsed.signType,
            gameBiz = parsed.gameBiz,
            region = parsed.region,
            lang = parsed.lang,
            serverChannel = preliminaryChannel,
            incremental = incremental,
            existsLocally = { uid, recId ->
                repository.recordExists(gameId, inferServerChannel(parsed.region, uid), uid, recId)
            },
            onProgress = onProgress
        ).getOrThrow()

        val uid = batch.discoveredUid.ifBlank { error("该链接下未拉取到任何抽卡记录，可能已过期或近 6 个月无抽卡记录") }
        val channel = inferServerChannel(parsed.region, uid)
        val normalizedRecords = batch.records.map { it.copy(serverChannel = channel, uid = uid) }

        repository.upsertGameAccount(
            gameId = gameId,
            serverChannel = channel,
            uid = uid,
            authSource = AccountAuthSource.URL_ONLY,
            timezoneOffset = batch.timezoneOffset,
            activateIfFirst = true
        )

        val insertRes = repository.insertRecordsIncremental(
            gameId = gameId,
            channel = channel,
            uid = uid,
            records = normalizedRecords,
            source = SyncSource.URL_SYNC,
            message = "通过抽卡链接拉取"
        )

        HoyoSyncSummary(
            syncedRolesCount = 1,
            fetchedCount = insertRes.fetchedCount,
            insertedCount = insertRes.insertedCount,
            skippedCount = insertRes.skippedCount,
            primaryUid = uid,
            gameId = gameId
        )
    }

    private fun isOfficialRegion(region: String): Boolean {
        val lower = region.lowercase()
        return lower.contains("gf") || (!lower.contains("qd") && !lower.contains("bili"))
    }

    private fun inferServerChannel(region: String, uid: String): ServerChannel {
        val lower = region.lowercase()
        return when {
            lower.contains("qd") || uid.startsWith("5") -> ServerChannel.CN_BILIBILI
            lower.contains("usa") || lower.contains("euro") || lower.contains("asia") || lower.contains("cht") ->
                ServerChannel.GLOBAL_OFFICIAL
            else -> ServerChannel.CN_OFFICIAL
        }
    }

    private fun resolveRegionForAccount(account: GameAccountEntity, config: HoyoGameConfig): String {
        return when (account.gameId) {
            GameId.HSR -> when (account.serverChannel) {
                ServerChannel.CN_BILIBILI -> "prod_qd_cn"
                else -> "prod_gf_cn"
            }
            GameId.GENSHIN -> when (account.serverChannel) {
                ServerChannel.CN_BILIBILI -> "cn_qd01"
                else -> "cn_gf01"
            }
            else -> config.defaultRegion
        }
    }
}
