package com.gachalog.app.ui.accounts

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.QrCode2
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.core.util.QrCodeHelper
import com.gachalog.app.game.hoyo.GeetestChallenge
import com.gachalog.app.game.hoyo.HoyoCryptoAndDs
import com.gachalog.app.game.hoyo.HoyoSyncProgress
import com.gachalog.app.game.hoyo.HoyoSyncService
import com.gachalog.app.game.hoyo.MiyoushePassportClient
import com.gachalog.app.game.hoyo.QrCodeSession
import com.gachalog.app.game.hoyo.QrPollStatus
import com.gachalog.app.game.hoyo.SmsLoginResult
import com.gachalog.app.game.hoyo.SmsSendResult
import com.gachalog.app.ui.components.OfficialCaptchaWebViewDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

private enum class HoyoLoginTab(val label: String) {
    QR("米游社扫码"),
    SMS("短信验证码"),
    URL("粘贴链接")
}

private enum class CaptchaActionTarget {
    SEND_SMS,
    SUBMIT_LOGIN
}

/**
 * 米哈游（《崩坏：星穹铁道》官服，预留米家其他游戏）一站式登录与拉取弹窗：
 * 1. 米游社扫码登录（支持一键保存二维码到相册 + 快捷跳转米游社 App）
 * 2. 手机号 + 短信验证码登录（触发风控时弹窗加载官方极验 WebView）
 * 3. 粘贴抽卡记录链接（URL）兜底直拉
 */
@Composable
fun HoyoLoginDialog(
    syncService: HoyoSyncService,
    targetGame: GameId = GameId.HSR,
    onDismiss: () -> Unit,
    onSyncSuccess: (message: String, gameId: GameId) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf(HoyoLoginTab.QR) }
    var isSyncing by remember { mutableStateOf(false) }
    var syncProgressText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // ===== 扫码状态 =====
    var qrSession by remember { mutableStateOf<QrCodeSession?>(null) }
    var qrBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var qrStatusText by remember { mutableStateOf("正在生成登录二维码…") }
    var qrRefreshTrigger by remember { mutableIntStateOf(0) }

    // ===== 短信登录状态 =====
    var mobile by remember { mutableStateOf("") }
    var smsCode by remember { mutableStateOf("") }
    var smsDeviceId by remember { mutableStateOf(MiyoushePassportClient.newDeviceId()) }
    var smsCountdown by remember { mutableIntStateOf(0) }
    var pendingCaptcha by remember { mutableStateOf<Pair<CaptchaActionTarget, GeetestChallenge>?>(null) }

    // ===== URL 兜底状态 =====
    var pastedUrl by remember { mutableStateOf("") }

    fun handleSyncProgress(p: HoyoSyncProgress) {
        syncProgressText = "正在拉取 ${p.poolName} 第 ${p.page} 页（累计 ${p.totalFetched} 条）"
    }

    // 短信倒计时
    LaunchedEffect(smsCountdown) {
        if (smsCountdown > 0) {
            delay(1000L)
            smsCountdown--
        }
    }

    // 切换到扫码 Tab 或点击刷新时生成二维码并自动轮询
    LaunchedEffect(activeTab, qrRefreshTrigger) {
        if (activeTab != HoyoLoginTab.QR) return@LaunchedEffect
        qrSession = null
        qrBitmap = null
        errorText = null
        qrStatusText = "正在获取米游社登录二维码…"

        val fetchRes = syncService.passportClient.fetchQrCode()
        fetchRes.onFailure { err ->
            qrStatusText = "二维码获取失败：${err.message}"
            return@LaunchedEffect
        }
        val session = fetchRes.getOrNull() ?: return@LaunchedEffect
        qrSession = session
        qrBitmap = QrCodeHelper.generateQrBitmap(session.url, 560)
        qrStatusText = "请用米游社 App 扫描二维码（可保存相册后一键跳转）"

        while (isActive && activeTab == HoyoLoginTab.QR && !isSyncing) {
            delay(2500L)
            when (val status = syncService.passportClient.queryQrCodeStatus(session)) {
                QrPollStatus.WaitingScan -> Unit
                QrPollStatus.ScannedWaitingConfirm -> {
                    qrStatusText = "已扫描！请在米游社 App 内点击「确认登录」"
                }
                QrPollStatus.Expired -> {
                    qrStatusText = "二维码已过期，请点击下方「刷新二维码」"
                    break
                }
                is QrPollStatus.Error -> {
                    qrStatusText = status.message
                }
                is QrPollStatus.Confirmed -> {
                    isSyncing = true
                    errorText = null
                    qrStatusText = "登录成功，正在换取凭证并同步《${targetGame.displayName}》记录…"
                    val exchangeRes = syncService.passportClient.exchangeGameTokenForStoken(
                        accountId = status.uid,
                        gameToken = status.gameToken,
                        deviceId = session.deviceId
                    )
                    exchangeRes.onSuccess { miyousheSession ->
                        val syncRes = syncService.bindSessionAndSync(
                            session = miyousheSession,
                            authMethod = AuthMethod.HOYO_QR,
                            targetGame = targetGame,
                            onProgress = ::handleSyncProgress
                        )
                        syncRes.onSuccess { summary ->
                            onSyncSuccess(
                                "米游社扫码同步完成：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                                summary.gameId
                            )
                        }.onFailure { err ->
                            isSyncing = false
                            syncProgressText = null
                            errorText = err.message ?: "同步失败"
                        }
                    }.onFailure { err ->
                        isSyncing = false
                        syncProgressText = null
                        errorText = err.message ?: "换取 stoken 失败"
                    }
                    break
                }
            }
        }
    }

    fun triggerSendSms(aigisHeader: String? = null) {
        val cleanMobile = mobile.trim()
        if (cleanMobile.length < 11) {
            errorText = "请输入正确的 11 位中国大陆手机号"
            return
        }
        scope.launch {
            errorText = null
            when (val res = syncService.passportClient.sendMobileCaptcha(cleanMobile, smsDeviceId, aigisHeader = aigisHeader)) {
                SmsSendResult.Sent -> {
                    smsCountdown = 60
                    onShowMessage("短信验证码已发送，请注意查收")
                }
                is SmsSendResult.CaptchaRequired -> {
                    pendingCaptcha = CaptchaActionTarget.SEND_SMS to res.challenge
                }
                is SmsSendResult.Error -> {
                    errorText = res.message
                }
            }
        }
    }

    fun triggerSmsLogin(aigisHeader: String? = null) {
        val cleanMobile = mobile.trim()
        val cleanCode = smsCode.trim()
        if (cleanMobile.length < 11 || cleanCode.length < 4) {
            errorText = "请输入完整手机号与短信验证码"
            return
        }
        scope.launch {
            isSyncing = true
            errorText = null
            syncProgressText = "正在验证登录米哈游通行证…"
            when (
                val res = syncService.passportClient.loginByMobileCaptcha(
                    mobile = cleanMobile,
                    captcha = cleanCode,
                    deviceId = smsDeviceId,
                    aigisHeader = aigisHeader
                )
            ) {
                is SmsLoginResult.CaptchaRequired -> {
                    isSyncing = false
                    syncProgressText = null
                    pendingCaptcha = CaptchaActionTarget.SUBMIT_LOGIN to res.challenge
                }
                is SmsLoginResult.Error -> {
                    isSyncing = false
                    syncProgressText = null
                    errorText = res.message
                }
                is SmsLoginResult.Success -> {
                    val syncRes = syncService.bindSessionAndSync(
                        session = res.session,
                        authMethod = AuthMethod.HOYO_SMS,
                        targetGame = targetGame,
                        onProgress = ::handleSyncProgress
                    )
                    syncRes.onSuccess { summary ->
                        onSyncSuccess(
                            "登录并同步完成：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                            summary.gameId
                        )
                    }.onFailure { err ->
                        isSyncing = false
                        syncProgressText = null
                        errorText = err.message ?: "同步失败"
                    }
                }
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!isSyncing) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text(
                            text = "${targetGame.displayName}（官服）登录",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "凭证仅加密保存在本机，绝不上传第三方服务器",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss, enabled = !isSyncing) {
                        Text("关闭")
                    }
                }

                // 登录方式切换 Tab
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    HoyoLoginTab.entries.forEach { tab ->
                        FilterChip(
                            selected = activeTab == tab,
                            onClick = {
                                if (!isSyncing) {
                                    activeTab = tab
                                    errorText = null
                                }
                            },
                            label = { Text(tab.label, fontSize = 12.sp) }
                        )
                    }
                }

                if (isSyncing) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = syncProgressText ?: "正在同步抽卡记录…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error
                    )
                }

                when (activeTab) {
                    HoyoLoginTab.QR -> {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(210.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(Color.White),
                                contentAlignment = Alignment.Center
                            ) {
                                val bmp = qrBitmap
                                if (bmp != null) {
                                    Image(
                                        bitmap = bmp.asImageBitmap(),
                                        contentDescription = "米游社登录二维码",
                                        modifier = Modifier.size(198.dp)
                                    )
                                } else {
                                    CircularProgressIndicator(modifier = Modifier.size(32.dp))
                                }
                            }

                            Text(
                                text = qrStatusText,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = {
                                        val bmp = qrBitmap
                                        if (bmp == null) {
                                            onShowMessage("二维码尚未生成")
                                        } else {
                                            val ok = QrCodeHelper.saveBitmapToGallery(context, bmp)
                                            onShowMessage(if (ok) "已保存二维码到系统相册（Pictures/GachaLog）" else "保存相册失败")
                                        }
                                    },
                                    enabled = qrBitmap != null && !isSyncing,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Rounded.SaveAlt, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("保存相册", fontSize = 12.sp)
                                }
                                Button(
                                    onClick = {
                                        val ok = QrCodeHelper.launchMiyousheApp(context)
                                        if (!ok) onShowMessage("未检测到米游社 App，请手动打开扫码")
                                    },
                                    enabled = !isSyncing,
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.AutoMirrored.Rounded.OpenInNew, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(4.dp))
                                    Text("打开米游社", fontSize = 12.sp)
                                }
                            }

                            TextButton(
                                onClick = { qrRefreshTrigger++ },
                                enabled = !isSyncing
                            ) {
                                Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("刷新二维码")
                            }
                        }
                    }

                    HoyoLoginTab.SMS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = mobile,
                                onValueChange = { mobile = it.filter { ch -> ch.isDigit() }.take(11) },
                                label = { Text("手机号（+86）") },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedTextField(
                                    value = smsCode,
                                    onValueChange = { smsCode = it.filter { ch -> ch.isDigit() }.take(6) },
                                    label = { Text("短信验证码") },
                                    singleLine = true,
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    enabled = !isSyncing,
                                    modifier = Modifier.weight(1f)
                                )
                                OutlinedButton(
                                    onClick = { triggerSendSms() },
                                    enabled = smsCountdown == 0 && !isSyncing
                                ) {
                                    Text(if (smsCountdown > 0) "${smsCountdown}s" else "获取验证码")
                                }
                            }

                            Text(
                                text = "如触发官方安全滑块，将自动弹出官方验证页面由您手动完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )

                            Button(
                                onClick = { triggerSmsLogin() },
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("登录并增量同步抽卡记录")
                            }
                        }
                    }

                    HoyoLoginTab.URL -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = pastedUrl,
                                onValueChange = { pastedUrl = it },
                                label = { Text("粘贴包含 authkey 的抽卡记录链接") },
                                placeholder = { Text("https://public-operation-hkrpg.mihoyo.com/...&authkey=...") },
                                minLines = 3,
                                maxLines = 5,
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "兜底入口：无需登录米游社账号，直接从链接解析 authkey 分页拉取并增量去重入库。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = {
                                    if (pastedUrl.isBlank()) {
                                        errorText = "请先粘贴抽卡记录链接"
                                        return@Button
                                    }
                                    scope.launch {
                                        isSyncing = true
                                        errorText = null
                                        syncProgressText = "正在解析链接并拉取记录…"
                                        val res = syncService.syncFromPastedUrl(
                                            rawUrl = pastedUrl,
                                            fallbackGame = targetGame,
                                            onProgress = ::handleSyncProgress
                                        )
                                        res.onSuccess { summary ->
                                            onSyncSuccess(
                                                "链接拉取完成（UID ${summary.primaryUid}）：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                                                summary.gameId
                                            )
                                        }.onFailure { err ->
                                            isSyncing = false
                                            syncProgressText = null
                                            errorText = err.message ?: "链接拉取失败"
                                        }
                                    }
                                },
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.QrCode2, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("解析链接并增量同步")
                            }
                        }
                    }
                }
            }
        }
    }

    // 触发官方人机滑块时弹出 Geetest WebView，完成后自动带着 x-rpc-aigis 重试
    pendingCaptcha?.let { (target, challenge) ->
        OfficialCaptchaWebViewDialog(
            challenge = challenge,
            title = "米哈游官方安全验证",
            onVerified = { resultJson ->
                pendingCaptcha = null
                val aigisHeader = HoyoCryptoAndDs.formatAigisHeader(challenge.sessionId, resultJson)
                when (target) {
                    CaptchaActionTarget.SEND_SMS -> triggerSendSms(aigisHeader)
                    CaptchaActionTarget.SUBMIT_LOGIN -> triggerSmsLogin(aigisHeader)
                }
            },
            onDismiss = { pendingCaptcha = null }
        )
    }
}
