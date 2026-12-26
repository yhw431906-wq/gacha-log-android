package com.gachalog.app.game.hypergryph

import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.game.hoyo.GeetestChallenge

/**
 * 鹰角通行证登录会话（官服《明日方舟》与《明日方舟：终末地》共用同一主 token）
 */
data class HypergryphPassportSession(
    val hgToken: String,
    val accountLabel: String,
    val accountId: String = ""
)

/**
 * 鹰角绑定角色信息（同时兼容明日方舟与终末地绑定列表）
 */
data class HypergryphBoundRole(
    val gameId: GameId,
    val uid: String,
    val nickname: String,
    val serverChannel: ServerChannel,
    val channelMasterId: String,
    val serverId: String = "1",
    val isOfficial: Boolean = true
)

/**
 * 明日方舟用户中心会话（用于请求新版 cate / history 接口；官服与 B服统一复用此结构）
 */
data class ArknightsWebSession(
    val uid: String,
    val nickname: String = "",
    val serverChannel: ServerChannel = ServerChannel.CN_OFFICIAL,
    val akUserCenterCookie: String,
    val roleToken: String = "",
    val u8Token: String = ""
)

sealed interface HgSendCodeResult {
    data object Sent : HgSendCodeResult
    data class CaptchaRequired(val challenge: GeetestChallenge) : HgSendCodeResult
    data class Error(val message: String) : HgSendCodeResult
}

sealed interface HgLoginResult {
    data class Success(val session: HypergryphPassportSession) : HgLoginResult
    data class CaptchaRequired(val challenge: GeetestChallenge) : HgLoginResult
    data class Error(val message: String) : HgLoginResult
}

data class HypergryphSyncProgress(
    val gameId: GameId,
    val poolName: String,
    val page: Int,
    val fetchedInPool: Int,
    val totalFetched: Int
)

data class HypergryphSyncSummary(
    val syncedGames: List<GameId>,
    val syncedRolesCount: Int,
    val fetchedCount: Int,
    val insertedCount: Int,
    val skippedCount: Int,
    val primaryGameId: GameId,
    val primaryUid: String
)
