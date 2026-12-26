package com.gachalog.app.ui.accounts

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gachalog.app.core.model.ServerChannel
import com.gachalog.app.game.hypergryph.ArknightsWebSession
import org.json.JSONObject

/**
 * 《明日方舟》B服（哔哩哔哩渠道服）内嵌官方授权登录 WebView 弹窗：
 * 加载鹰角官方个人中心，用户点击「哔哩哔哩账号登录」走 B 站官方密码或短信验证码登录；
 * 登录成功后提取 ak-user-center Cookie、x-role-token 与 B服角色 UID，绝不保存 B 站密码。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BilibiliAuthWebViewDialog(
    onSessionCaptured: (ArknightsWebSession) -> Unit,
    onDismiss: () -> Unit
) {
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var statusTip by remember {
        mutableStateOf("请在下方页面点击「哔哩哔哩账号登录」，完成密码或短信验证后点底部「提取凭证并同步」")
    }
    var manualUid by remember { mutableStateOf("") }
    var showManualUidInput by remember { mutableStateOf(false) }

    fun finishWithParsedResult(rawJson: String) {
        val cookieStr = CookieManager.getInstance()
            .getCookie("https://ak.hypergryph.com")
            .orEmpty()
        val parsed = runCatching { JSONObject(rawJson) }.getOrNull()
        val uid = parsed?.optString("uid").orEmpty().ifBlank { manualUid.trim() }
        val nickname = parsed?.optString("nickname").orEmpty()
        val roleToken = parsed?.optString("roleToken").orEmpty()
        val akCookie = extractAkCookie(cookieStr)

        if (akCookie.isBlank() && roleToken.isBlank()) {
            statusTip = "尚未检测到登录态，请先完成 B 站登录并进入《明日方舟》个人中心主页"
            return
        }
        if (uid.isBlank()) {
            showManualUidInput = true
            statusTip = "已检测到 B服登录态！未自动识别到角色 UID，请在下方输入您的 B服 UID 后再次点击提取"
            return
        }

        onSessionCaptured(
            ArknightsWebSession(
                uid = uid,
                nickname = nickname,
                serverChannel = ServerChannel.CN_BILIBILI,
                akUserCenterCookie = akCookie.ifBlank { cookieStr },
                roleToken = roleToken
            )
        )
    }

    fun triggerExtraction() {
        val wv = webViewRef ?: return
        statusTip = "正在从当前官方会话读取 B服角色信息…"
        val extractScript = """
            (async function() {
              var out = { uid: '', nickname: '', roleToken: '' };
              try {
                var keys = ['roleToken', 'x-role-token', 'token', 'ak_role_token'];
                for (var i = 0; i < keys.length; i++) {
                  var v = localStorage.getItem(keys[i]) || sessionStorage.getItem(keys[i]);
                  if (v && !out.roleToken) out.roleToken = v.replace(/^"|"$/g, '');
                }
                for (var j = 0; j < localStorage.length; j++) {
                  var k = localStorage.key(j);
                  var val = localStorage.getItem(k) || '';
                  if (!out.uid && val.indexOf('uid') !== -1) {
                    try {
                      var obj = JSON.parse(val);
                      if (obj && obj.uid) out.uid = String(obj.uid);
                      if (obj && (obj.nickName || obj.nickname)) out.nickname = String(obj.nickName || obj.nickname);
                      if (obj && obj.token && !out.roleToken) out.roleToken = String(obj.token);
                    } catch (e) {}
                  }
                }
                var resp = await fetch('https://ak.hypergryph.com/user/api/role/info', { credentials: 'include' });
                if (resp.ok) {
                  var json = await resp.json();
                  if (json && json.data) {
                    if (json.data.uid) out.uid = String(json.data.uid);
                    if (json.data.nickName || json.data.nickname) out.nickname = String(json.data.nickName || json.data.nickname);
                    if (json.data.token && !out.roleToken) out.roleToken = String(json.data.token);
                  }
                }
              } catch (err) {}
              if (window.GachaBiliBridge) {
                window.GachaBiliBridge.onExtracted(JSON.stringify(out));
              }
            })();
        """.trimIndent()
        wv.evaluateJavascript(extractScript, null)
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 12.dp, vertical = 20.dp)
        ) {
            Column(modifier = Modifier.fillMaxSize()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "明日方舟（B服）官方网页登录",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "支持 B 站密码或短信验证码，绝不记录密码",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                }
                HorizontalDivider()

                AndroidView(
                    factory = { ctx ->
                        CookieManager.getInstance().setAcceptCookie(true)
                        WebView(ctx).apply {
                            webViewRef = this
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.useWideViewPort = true
                            settings.loadWithOverviewMode = true
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val cookie = CookieManager.getInstance()
                                        .getCookie("https://ak.hypergryph.com")
                                        .orEmpty()
                                    if (extractAkCookie(cookie).isNotBlank()) {
                                        statusTip = "已检测到官方用户中心登录态，可点击下方「提取凭证并同步」"
                                    }
                                }
                            }
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun onExtracted(resultJson: String) {
                                        post { finishWithParsedResult(resultJson) }
                                    }
                                },
                                "GachaBiliBridge"
                            )
                            loadUrl("https://ak.hypergryph.com/user/home")
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                )

                HorizontalDivider()
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = statusTip,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                    if (showManualUidInput) {
                        OutlinedTextField(
                            value = manualUid,
                            onValueChange = { manualUid = it.filter { ch -> ch.isDigit() } },
                            label = { Text("B服游戏 UID（纯数字）") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = {
                                webViewRef?.loadUrl("https://ak.hypergryph.com/user/home")
                            }
                        ) {
                            Text("刷新页面")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(onClick = { triggerExtraction() }) {
                            Text("提取凭证并同步")
                        }
                    }
                }
            }
        }
    }
}

private fun extractAkCookie(cookieHeader: String): String {
    if (cookieHeader.isBlank()) return ""
    return cookieHeader.split(';')
        .map { it.trim() }
        .firstOrNull { it.startsWith("ak-user-center=") }
        ?.removePrefix("ak-user-center=")
        .orEmpty()
}
