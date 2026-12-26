package com.gachalog.app.game.hypergryph

import com.gachalog.app.core.database.entity.GameAccountEntity
import com.gachalog.app.core.model.AccountAuthSource
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.core.model.SyncSource
import com.gachalog.app.core.model.VendorType
import com.gachalog.app.core.repository.GachaRepository
import com.gachalog.app.core.security.VendorCredentialPayload

/**
 * 鹰角体系业务编排服务：
 * 1. 《明日方舟》（官服）与《明日方舟：终末地》（官服）共用同一个鹰角通行证 VendorAccountEntity；
 * 2. 《明日方舟》（B服）通过内嵌 B 站官方网页授权独立保存加密会话凭证（VendorType.BILIBILI_HG）；
 * 3. 统一为首页「一键增量同步」与账号页登录弹窗提供全链路同步能力。
 */
class HypergryphSyncService(
    val passportClient: HypergryphPassportClient,
    private val arknightsClient: ArknightsGachaClient,
    private val endfieldClient: EndfieldGachaClient,
    private val repository: GachaRepository
) {

    /**
     * 绑定鹰角通行证登录态，并一次性同步勾选的游戏（默认同时同步明日方舟官服 + 终末地官服）
     */
    suspend fun bindHypergryphSessionAndSync(
        session: HypergryphPassportSession,
        authMethod: AuthMethod,
        syncArknights: Boolean = true,
        syncEndfield: Boolean = true,
        incremental: Boolean = true,
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<HypergryphSyncSummary> = runCatching {
        if (!syncArknights && !syncEndfield) {
            error("请至少选择一款要同步的鹰角游戏")
        }

        // 1. 先换取 OAuth token 验证通行证有效性
        val oauthToken = passportClient.grantOAuthToken(session.hgToken).getOrThrow()

        // 2. 加密保存主 token（绝不存密码）
        val externalId = session.accountId.ifBlank { session.accountLabel }
        val vendorAccount = repository.upsertVendorAccount(
            vendorType = VendorType.HYPERGRYPH,
            externalAccountId = externalId,
            displayLabel = session.accountLabel.ifBlank { "鹰角通行证" },
            authMethod = authMethod,
            credentialPayload = VendorCredentialPayload(
                primaryToken = session.hgToken,
                secondaryToken = oauthToken,
                extra = mapOf("accountLabel" to session.accountLabel)
            )
        )

        val syncedGames = mutableListOf<GameId>()
        var rolesCount = 0
        var totalFetched = 0
        var totalInserted = 0
        var totalSkipped = 0
        var primaryGame: GameId? = null
        var primaryUid = ""
        val partialErrors = mutableListOf<String>()

        // 3. 同步《明日方舟》（官服）
        if (syncArknights) {
            runCatching {
                val akRoles = passportClient.getBoundRoles(oauthToken, GameId.ARKNIGHTS).getOrThrow()
                    .filter { it.serverChannel == ServerChannel.CN_OFFICIAL }
                for (role in akRoles) {
                    repository.upsertGameAccount(
                        gameId = GameId.ARKNIGHTS,
                        serverChannel = role.serverChannel,
                        uid = role.uid,
                        nickname = role.nickname,
                        vendorAccountId = vendorAccount.id,
                        authSource = AccountAuthSource.VENDOR_LINKED,
                        timezoneOffset = 8,
                        activateIfFirst = true
                    )
                    val u8Token = passportClient.getU8TokenByUid(oauthToken, role.uid).getOrThrow()
                    val akSession = passportClient.loginArknightsRole(
                        u8Token = u8Token,
                        uid = role.uid,
                        nickname = role.nickname,
                        serverChannel = role.serverChannel
                    ).getOrThrow()
                    val records = arknightsClient.fetchAllRecords(
                        session = akSession,
                        incremental = incremental,
                        existsLocally = { recId ->
                            repository.recordExists(GameId.ARKNIGHTS, role.serverChannel, role.uid, recId)
                        },
                        onProgress = onProgress
                    ).getOrThrow()

                    val ins = repository.insertRecordsIncremental(
                        gameId = GameId.ARKNIGHTS,
                        channel = role.serverChannel,
                        uid = role.uid,
                        records = records,
                        source = SyncSource.OFFICIAL_SYNC,
                        message = "鹰角通行证官服增量同步"
                    )
                    rolesCount++
                    totalFetched += ins.fetchedCount
                    totalInserted += ins.insertedCount
                    totalSkipped += ins.skippedCount
                    if (primaryGame == null) {
                        primaryGame = GameId.ARKNIGHTS
                        primaryUid = role.uid
                    }
                    if (GameId.ARKNIGHTS !in syncedGames) syncedGames.add(GameId.ARKNIGHTS)
                }
            }.onFailure { err ->
                partialErrors.add("明日方舟：${err.message}")
            }
        }

        // 4. 同步《明日方舟：终末地》（官服，复用同一份 oauthToken！）
        if (syncEndfield) {
            runCatching {
                val efRoles = passportClient.getBoundRoles(oauthToken, GameId.ENDFIELD).getOrThrow()
                    .filter { it.serverChannel == ServerChannel.CN_OFFICIAL }
                for (role in efRoles) {
                    repository.upsertGameAccount(
                        gameId = GameId.ENDFIELD,
                        serverChannel = role.serverChannel,
                        uid = role.uid,
                        nickname = role.nickname,
                        vendorAccountId = vendorAccount.id,
                        authSource = AccountAuthSource.VENDOR_LINKED,
                        timezoneOffset = 8,
                        activateIfFirst = true
                    )
                    val u8Token = passportClient.getU8TokenByUid(oauthToken, role.uid).getOrThrow()
                    val records = endfieldClient.fetchAllRecords(
                        uid = role.uid,
                        u8Token = u8Token,
                        serverId = role.serverId.ifBlank { "1" },
                        serverChannel = role.serverChannel,
                        incremental = incremental,
                        existsLocally = { recId ->
                            repository.recordExists(GameId.ENDFIELD, role.serverChannel, role.uid, recId)
                        },
                        onProgress = onProgress
                    ).getOrThrow()

                    val ins = repository.insertRecordsIncremental(
                        gameId = GameId.ENDFIELD,
                        channel = role.serverChannel,
                        uid = role.uid,
                        records = records,
                        source = SyncSource.OFFICIAL_SYNC,
                        message = "鹰角通行证官服增量同步"
                    )
                    rolesCount++
                    totalFetched += ins.fetchedCount
                    totalInserted += ins.insertedCount
                    totalSkipped += ins.skippedCount
                    if (primaryGame == null) {
                        primaryGame = GameId.ENDFIELD
                        primaryUid = role.uid
                    }
                    if (GameId.ENDFIELD !in syncedGames) syncedGames.add(GameId.ENDFIELD)
                }
            }.onFailure { err ->
                partialErrors.add("终末地：${err.message}")
            }
        }

        if (rolesCount == 0) {
            val detail = partialErrors.joinToString("；").ifBlank { "该鹰角通行证下未找到已绑定的官服角色" }
            error(detail)
        }

        HypergryphSyncSummary(
            syncedGames = syncedGames,
            syncedRolesCount = rolesCount,
            fetchedCount = totalFetched,
            insertedCount = totalInserted,
            skippedCount = totalSkipped,
            primaryGameId = primaryGame ?: GameId.ARKNIGHTS,
            primaryUid = primaryUid
        )
    }

    /**
     * 绑定《明日方舟》B服（哔哩哔哩渠道服）WebView 授权会话并增量拉取
     */
    suspend fun bindBilibiliArknightsAndSync(
        webSession: ArknightsWebSession,
        incremental: Boolean = true,
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<HypergryphSyncSummary> = runCatching {
        val biliSession = webSession.copy(serverChannel = ServerChannel.CN_BILIBILI)
        if (biliSession.uid.isBlank()) {
            error("未提取到 B服角色 UID，请在网页内确认已进入《明日方舟》个人中心")
        }
        if (biliSession.akUserCenterCookie.isBlank() && biliSession.roleToken.isBlank()) {
            error("未提取到有效的 B服用户中心授权凭证")
        }

        val vendorAccount = repository.upsertVendorAccount(
            vendorType = VendorType.BILIBILI_HG,
            externalAccountId = "bili_ak_${biliSession.uid}",
            displayLabel = biliSession.nickname.ifBlank { "B服 UID ${biliSession.uid}" },
            authMethod = AuthMethod.BILI_WEBVIEW,
            credentialPayload = VendorCredentialPayload(
                primaryToken = biliSession.roleToken,
                secondaryToken = biliSession.u8Token,
                cookieHeader = biliSession.akUserCenterCookie,
                extra = mapOf("uid" to biliSession.uid)
            )
        )

        repository.upsertGameAccount(
            gameId = GameId.ARKNIGHTS,
            serverChannel = ServerChannel.CN_BILIBILI,
            uid = biliSession.uid,
            nickname = biliSession.nickname,
            vendorAccountId = vendorAccount.id,
            authSource = AccountAuthSource.VENDOR_LINKED,
            timezoneOffset = 8,
            activateIfFirst = true
        )

        val records = arknightsClient.fetchAllRecords(
            session = biliSession,
            incremental = incremental,
            existsLocally = { recId ->
                repository.recordExists(GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, biliSession.uid, recId)
            },
            onProgress = onProgress
        ).getOrThrow()

        val ins = repository.insertRecordsIncremental(
            gameId = GameId.ARKNIGHTS,
            channel = ServerChannel.CN_BILIBILI,
            uid = biliSession.uid,
            records = records,
            source = SyncSource.OFFICIAL_SYNC,
            message = "B服网页授权增量同步"
        )

        HypergryphSyncSummary(
            syncedGames = listOf(GameId.ARKNIGHTS),
            syncedRolesCount = 1,
            fetchedCount = ins.fetchedCount,
            insertedCount = ins.insertedCount,
            skippedCount = ins.skippedCount,
            primaryGameId = GameId.ARKNIGHTS,
            primaryUid = biliSession.uid
        )
    }

    /**
     * 对已绑定的《明日方舟》（官服/B服）或《明日方舟：终末地》（官服）角色执行一键增量同步
     */
    suspend fun syncLinkedAccount(
        account: GameAccountEntity,
        incremental: Boolean = true,
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<HypergryphSyncSummary> = runCatching {
        val vendorId = account.vendorAccountId
            ?: error("该角色未绑定鹰角/B服通行证，请先前往账号页登录")
        val cred = repository.getVendorCredential(vendorId)
            ?: error("本地登录凭证已清除或失效，请重新登录")

        val records = when {
            account.gameId == GameId.ARKNIGHTS && account.serverChannel == ServerChannel.CN_BILIBILI -> {
                val biliSession = ArknightsWebSession(
                    uid = account.uid,
                    nickname = account.nickname,
                    serverChannel = ServerChannel.CN_BILIBILI,
                    akUserCenterCookie = cred.cookieHeader,
                    roleToken = cred.primaryToken,
                    u8Token = cred.secondaryToken
                )
                arknightsClient.fetchAllRecords(
                    session = biliSession,
                    incremental = incremental,
                    existsLocally = { recId ->
                        repository.recordExists(GameId.ARKNIGHTS, ServerChannel.CN_BILIBILI, account.uid, recId)
                    },
                    onProgress = onProgress
                ).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
            }

            account.gameId == GameId.ARKNIGHTS -> {
                val oauthToken = passportClient.grantOAuthToken(cred.primaryToken).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
                val u8Token = passportClient.getU8TokenByUid(oauthToken, account.uid).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
                val akSession = passportClient.loginArknightsRole(
                    u8Token = u8Token,
                    uid = account.uid,
                    nickname = account.nickname,
                    serverChannel = account.serverChannel
                ).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
                arknightsClient.fetchAllRecords(
                    session = akSession,
                    incremental = incremental,
                    existsLocally = { recId ->
                        repository.recordExists(GameId.ARKNIGHTS, account.serverChannel, account.uid, recId)
                    },
                    onProgress = onProgress
                ).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
            }

            account.gameId == GameId.ENDFIELD -> {
                val oauthToken = passportClient.grantOAuthToken(cred.primaryToken).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
                val u8Token = passportClient.getU8TokenByUid(oauthToken, account.uid).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
                endfieldClient.fetchAllRecords(
                    uid = account.uid,
                    u8Token = u8Token,
                    serverId = "1",
                    serverChannel = account.serverChannel,
                    incremental = incremental,
                    existsLocally = { recId ->
                        repository.recordExists(GameId.ENDFIELD, account.serverChannel, account.uid, recId)
                    },
                    onProgress = onProgress
                ).getOrElse { err ->
                    repository.logSyncFailure(account.gameId, account.serverChannel, account.uid, SyncSource.OFFICIAL_SYNC, err.message.orEmpty())
                    throw err
                }
            }

            else -> error("非鹰角系游戏：${account.gameId.displayName}")
        }

        val ins = repository.insertRecordsIncremental(
            gameId = account.gameId,
            channel = account.serverChannel,
            uid = account.uid,
            records = records,
            source = SyncSource.OFFICIAL_SYNC,
            message = if (incremental) "一键增量同步" else "全量补漏同步"
        )

        HypergryphSyncSummary(
            syncedGames = listOf(account.gameId),
            syncedRolesCount = 1,
            fetchedCount = ins.fetchedCount,
            insertedCount = ins.insertedCount,
            skippedCount = ins.skippedCount,
            primaryGameId = account.gameId,
            primaryUid = account.uid
        )
    }

    /**
     * 终末地链接兜底入口：粘贴 ef-webview.hypergryph.com 链接直接增量拉取
     */
    suspend fun syncEndfieldFromPastedUrl(
        rawUrl: String,
        uidHint: String = "",
        incremental: Boolean = true,
        onProgress: (HypergryphSyncProgress) -> Unit = {}
    ): Result<HypergryphSyncSummary> = runCatching {
        val parsed = EndfieldUrlParser.parse(rawUrl).getOrThrow()
        val channel = if (parsed.apiBaseUrl.contains("gryphline")) {
            ServerChannel.GLOBAL_OFFICIAL
        } else {
            ServerChannel.CN_OFFICIAL
        }
        val uid = uidHint.trim().ifBlank { "ef_url_${parsed.u8Token.hashCode().toUInt()}" }

        val records = endfieldClient.fetchAllRecords(
            uid = uid,
            u8Token = parsed.u8Token,
            serverId = parsed.serverId,
            serverChannel = channel,
            apiBaseUrl = parsed.apiBaseUrl,
            lang = parsed.lang,
            incremental = incremental,
            existsLocally = { recId ->
                repository.recordExists(GameId.ENDFIELD, channel, uid, recId)
            },
            onProgress = onProgress
        ).getOrThrow()

        repository.upsertGameAccount(
            gameId = GameId.ENDFIELD,
            serverChannel = channel,
            uid = uid,
            authSource = AccountAuthSource.URL_ONLY,
            timezoneOffset = 8,
            activateIfFirst = true
        )

        val ins = repository.insertRecordsIncremental(
            gameId = GameId.ENDFIELD,
            channel = channel,
            uid = uid,
            records = records,
            source = SyncSource.URL_SYNC,
            message = "通过终末地链接拉取"
        )

        HypergryphSyncSummary(
            syncedGames = listOf(GameId.ENDFIELD),
            syncedRolesCount = 1,
            fetchedCount = ins.fetchedCount,
            insertedCount = ins.insertedCount,
            skippedCount = ins.skippedCount,
            primaryGameId = GameId.ENDFIELD,
            primaryUid = uid
        )
    }
}
