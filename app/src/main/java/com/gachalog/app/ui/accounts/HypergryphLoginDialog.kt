package com.gachalog.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gachalog.app.core.model.AuthMethod
import com.gachalog.app.core.model.GameId
import com.gachalog.app.game.hoyo.GeetestChallenge
import com.gachalog.app.game.hypergryph.HgLoginResult
import com.gachalog.app.game.hypergryph.HgSendCodeResult
import com.gachalog.app.game.hypergryph.HypergryphSyncProgress
import com.gachalog.app.game.hypergryph.HypergryphSyncService
import com.gachalog.app.ui.components.OfficialCaptchaWebViewDialog
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private enum class HgLoginTab(val label: String) {
    PASSWORD("官服密码"),
    SMS("官服短信"),
    BILIBILI("方舟B服"),
    ENDFIELD_URL("终末地链接")
}

private enum class HgCaptchaTarget {
    PASSWORD_LOGIN,
    SEND_SMS,
    SMS_LOGIN
}

/**
 * 鹰角系一站式登录与同步弹窗：
 * 1. 鹰角通行证（账号/手机号 + 密码）：《明日方舟》官服与《终末地》官服共用同一登录态，勾选即可一次同步两边；
 * 2. 鹰角通行证（手机号 + 短信验证码）：触发人机滑块时弹出官方极验 WebView；
 * 3. 《明日方舟》B服（哔哩哔哩渠道服）：内嵌官方网页走 B 站密码或短信验证码授权；
 * 4. 《终末地》抽卡记录链接兜底拉取。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HypergryphLoginDialog(
    syncService: HypergryphSyncService,
    onDismiss: () -> Unit,
    onSyncSuccess: (message: String, gameId: GameId) -> Unit,
    onShowMessage: (String) -> Unit
) {
    val scope = rememberCoroutineScope()

    var activeTab by remember { mutableStateOf(HgLoginTab.PASSWORD) }
    var syncArknights by remember { mutableStateOf(true) }
    var syncEndfield by remember { mutableStateOf(true) }

    var isSyncing by remember { mutableStateOf(false) }
    var syncProgressText by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    // 密码登录输入
    var accountInput by remember { mutableStateOf("") }
    var passwordInput by remember { mutableStateOf("") }
    var passwordVisible by remember { mutableStateOf(false) }

    // 短信登录输入
    var phoneInput by remember { mutableStateOf("") }
    var smsCodeInput by remember { mutableStateOf("") }
    var smsCountdown by remember { mutableIntStateOf(0) }

    // 终末地链接兜底输入
    var endfieldUrlInput by remember { mutableStateOf("") }
    var endfieldUidHint by remember { mutableStateOf("") }

    // 弹窗子状态
    var pendingCaptcha by remember { mutableStateOf<Pair<HgCaptchaTarget, GeetestChallenge>?>(null) }
    var showBiliWebView by remember { mutableStateOf(false) }

    LaunchedEffect(smsCountdown) {
        if (smsCountdown > 0) {
            delay(1000L)
            smsCountdown--
        }
    }

    fun handleProgress(p: HypergryphSyncProgress) {
        syncProgressText = "正在同步 ${p.gameId.shortName} · ${p.poolName} 第 ${p.page} 页（累计 ${p.totalFetched} 条）"
    }

    fun runPassportSyncAfterLogin(
        result: HgLoginResult,
        authMethod: AuthMethod,
        captchaTarget: HgCaptchaTarget
    ) {
        when (result) {
            is HgLoginResult.CaptchaRequired -> {
                isSyncing = false
                syncProgressText = null
                pendingCaptcha = captchaTarget to result.challenge
            }
            is HgLoginResult.Error -> {
                isSyncing = false
                syncProgressText = null
                errorText = result.message
            }
            is HgLoginResult.Success -> {
                scope.launch {
                    syncProgressText = "登录成功，正在换取角色授权并增量同步…"
                    val syncRes = syncService.bindHypergryphSessionAndSync(
                        session = result.session,
                        authMethod = authMethod,
                        syncArknights = syncArknights,
                        syncEndfield = syncEndfield,
                        onProgress = ::handleProgress
                    )
                    syncRes.onSuccess { summary ->
                        val gameNames = summary.syncedGames.joinToString(" & ") { it.shortName }
                        onSyncSuccess(
                            "鹰角同步完成（$gameNames）：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                            summary.primaryGameId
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

    fun triggerPasswordLogin(captchaJson: String? = null) {
        if (accountInput.isBlank() || passwordInput.isBlank()) {
            errorText = "请输入鹰角通行证手机号/账号与密码"
            return
        }
        if (!syncArknights && !syncEndfield) {
            errorText = "请至少勾选一款要同步的游戏"
            return
        }
        scope.launch {
            isSyncing = true
            errorText = null
            syncProgressText = "正在登录鹰角通行证…"
            val res = syncService.passportClient.loginByPassword(
                phoneOrAccount = accountInput,
                password = passwordInput,
                captchaJson = captchaJson
            )
            // 无论成功与否，立刻清空内存中的明文密码输入框以降低泄露面
            if (res is HgLoginResult.Success) {
                passwordInput = ""
            }
            runPassportSyncAfterLogin(res, AuthMethod.HG_PASSWORD, HgCaptchaTarget.PASSWORD_LOGIN)
        }
    }

    fun triggerSendSms(captchaJson: String? = null) {
        val cleanPhone = phoneInput.trim()
        if (cleanPhone.length < 11) {
            errorText = "请输入正确的 11 位中国大陆手机号"
            return
        }
        scope.launch {
            errorText = null
            when (val res = syncService.passportClient.sendPhoneCode(cleanPhone, captchaJson)) {
                HgSendCodeResult.Sent -> {
                    smsCountdown = 60
                    onShowMessage("鹰角短信验证码已发送，请注意查收")
                }
                is HgSendCodeResult.CaptchaRequired -> {
                    pendingCaptcha = HgCaptchaTarget.SEND_SMS to res.challenge
                }
                is HgSendCodeResult.Error -> {
                    errorText = res.message
                }
            }
        }
    }

    fun triggerSmsLogin(captchaJson: String? = null) {
        val cleanPhone = phoneInput.trim()
        val cleanCode = smsCodeInput.trim()
        if (cleanPhone.length < 11 || cleanCode.length < 4) {
            errorText = "请输入完整手机号与短信验证码"
            return
        }
        if (!syncArknights && !syncEndfield) {
            errorText = "请至少勾选一款要同步的游戏"
            return
        }
        scope.launch {
            isSyncing = true
            errorText = null
            syncProgressText = "正在验证登录鹰角通行证…"
            val res = syncService.passportClient.loginByPhoneCode(
                phone = cleanPhone,
                code = cleanCode,
                captchaJson = captchaJson
            )
            runPassportSyncAfterLogin(res, AuthMethod.HG_SMS, HgCaptchaTarget.SMS_LOGIN)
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
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "鹰角通行证 / 方舟B服登录",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "官服一次登录即可共用同步《明日方舟》与《终末地》",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss, enabled = !isSyncing) {
                        Text("关闭")
                    }
                }

                // 登录方式切换
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    HgLoginTab.entries.forEach { tab ->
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

                // 官服游戏同步范围勾选（方舟官服 & 终末地官服共用鹰角通行证）
                if (activeTab == HgLoginTab.PASSWORD || activeTab == HgLoginTab.SMS) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = syncArknights,
                                onCheckedChange = { syncArknights = it },
                                enabled = !isSyncing
                            )
                            Text("明日方舟（官服）", style = MaterialTheme.typography.bodySmall)
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(
                                checked = syncEndfield,
                                onCheckedChange = { syncEndfield = it },
                                enabled = !isSyncing
                            )
                            Text("终末地（官服）", style = MaterialTheme.typography.bodySmall)
                        }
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
                    HgLoginTab.PASSWORD -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = accountInput,
                                onValueChange = { accountInput = it },
                                label = { Text("鹰角通行证手机号 / 邮箱") },
                                singleLine = true,
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = passwordInput,
                                onValueChange = { passwordInput = it },
                                label = { Text("通行证密码（绝不本地保存）") },
                                singleLine = true,
                                enabled = !isSyncing,
                                visualTransformation = if (passwordVisible) {
                                    VisualTransformation.None
                                } else {
                                    PasswordVisualTransformation()
                                },
                                trailingIcon = {
                                    IconButton(onClick = { passwordVisible = !passwordVisible }) {
                                        Icon(
                                            imageVector = if (passwordVisible) {
                                                Icons.Rounded.VisibilityOff
                                            } else {
                                                Icons.Rounded.Visibility
                                            },
                                            contentDescription = "切换密码可见性"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                text = "仅用密码向鹰角官方换取登录 Token 并加密保存在 Android Keystore，密码本身绝不落盘。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { triggerPasswordLogin() },
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("登录并增量同步抽卡记录")
                            }
                        }
                    }

                    HgLoginTab.SMS -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = phoneInput,
                                onValueChange = { phoneInput = it.filter { ch -> ch.isDigit() }.take(11) },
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
                                    value = smsCodeInput,
                                    onValueChange = { smsCodeInput = it.filter { ch -> ch.isDigit() }.take(6) },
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
                                text = "如触发官方安全滑块，将自动弹出鹰角官方极验窗口由您手动完成。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { triggerSmsLogin() },
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("验证登录并同步")
                            }
                        }
                    }

                    HgLoginTab.BILIBILI -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                text = "《明日方舟》B服（哔哩哔哩渠道服）通过内嵌浏览器直接打开鹰角官方个人中心，走 B 站官方授权页面，天然支持 B 站密码登录与短信验证码登录。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "登录完成后点击页面底部「提取凭证并同步」，应用将自动区分 B服渠道参数并增量拉取寻访记录。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(
                                onClick = { showBiliWebView = true },
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Rounded.Public, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("打开 B服官方授权登录页")
                            }
                        }
                    }

                    HgLoginTab.ENDFIELD_URL -> {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            OutlinedTextField(
                                value = endfieldUrlInput,
                                onValueChange = { endfieldUrlInput = it },
                                label = { Text("粘贴终末地抽卡记录链接") },
                                placeholder = { Text("https://ef-webview.hypergryph.com/...?token=...") },
                                minLines = 3,
                                maxLines = 5,
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = endfieldUidHint,
                                onValueChange = { endfieldUidHint = it.filter { ch -> ch.isDigit() } },
                                label = { Text("可选：指定终末地 UID（留空自动生成）") },
                                singleLine = true,
                                enabled = !isSyncing,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    if (endfieldUrlInput.isBlank()) {
                                        errorText = "请先粘贴终末地抽卡记录链接"
                                        return@Button
                                    }
                                    scope.launch {
                                        isSyncing = true
                                        errorText = null
                                        syncProgressText = "正在解析终末地链接并拉取角色与武器记录…"
                                        val res = syncService.syncEndfieldFromPastedUrl(
                                            rawUrl = endfieldUrlInput,
                                            uidHint = endfieldUidHint,
                                            onProgress = ::handleProgress
                                        )
                                        res.onSuccess { summary ->
                                            onSyncSuccess(
                                                "终末地链接拉取完成：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                                                GameId.ENDFIELD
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
                                Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("解析链接并增量同步")
                            }
                        }
                    }
                }
            }
        }
    }

    // 鹰角官方极验滑块弹窗
    pendingCaptcha?.let { (target, challenge) ->
        OfficialCaptchaWebViewDialog(
            challenge = challenge,
            title = "鹰角通行证官方安全验证",
            baseUrl = "https://as.hypergryph.com/",
            onVerified = { resultJson ->
                pendingCaptcha = null
                when (target) {
                    HgCaptchaTarget.PASSWORD_LOGIN -> triggerPasswordLogin(resultJson)
                    HgCaptchaTarget.SEND_SMS -> triggerSendSms(resultJson)
                    HgCaptchaTarget.SMS_LOGIN -> triggerSmsLogin(resultJson)
                }
            },
            onDismiss = { pendingCaptcha = null }
        )
    }

    // B服内嵌官方授权 WebView 弹窗
    if (showBiliWebView) {
        BilibiliAuthWebViewDialog(
            onSessionCaptured = { biliSession ->
                showBiliWebView = false
                scope.launch {
                    isSyncing = true
                    errorText = null
                    syncProgressText = "已获取 B服授权，正在拉取《明日方舟》B服寻访记录…"
                    val res = syncService.bindBilibiliArknightsAndSync(
                        webSession = biliSession,
                        onProgress = ::handleProgress
                    )
                    res.onSuccess { summary ->
                        onSyncSuccess(
                            "方舟B服同步完成（UID ${summary.primaryUid}）：新增 ${summary.insertedCount} 条，去重跳过 ${summary.skippedCount} 条",
                            GameId.ARKNIGHTS
                        )
                    }.onFailure { err ->
                        isSyncing = false
                        syncProgressText = null
                        errorText = err.message ?: "B服同步失败"
                    }
                }
            },
            onDismiss = { showBiliWebView = false }
        )
    }
}
