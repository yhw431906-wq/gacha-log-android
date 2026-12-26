package com.gachalog.app.ui.components

import android.annotation.SuppressLint
import android.webkit.JavascriptInterface
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.gachalog.app.game.hoyo.GeetestChallenge
import org.json.JSONObject

/**
 * 通用官方极验（Geetest v3 / v4）人机验证 WebView 弹窗：
 * 由用户本人手动完成官方滑块/点选验证，验证通过后将官方票据 JSON 回传给上层继续登录。
 * 复用于米哈游短信登录（x-rpc-aigis）及 Phase 5 鹰角通行证验证。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun OfficialCaptchaWebViewDialog(
    challenge: GeetestChallenge,
    title: String = "请完成官方安全验证",
    baseUrl: String = "https://user.mihoyo.com/",
    onVerified: (resultJson: String) -> Unit,
    onDismiss: () -> Unit
) {
    val html = remember(challenge) { buildGeetestHtml(challenge) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surface,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
        ) {
            Column(modifier = Modifier.padding(14.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    TextButton(onClick = onDismiss) {
                        Text("取消")
                    }
                }

                AndroidView(
                    factory = { ctx ->
                        WebView(ctx).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            webViewClient = WebViewClient()
                            webChromeClient = WebChromeClient()
                            addJavascriptInterface(
                                object {
                                    @JavascriptInterface
                                    fun onSuccess(jsonPayload: String) {
                                        post { onVerified(jsonPayload) }
                                    }

                                    @JavascriptInterface
                                    fun onClose() {
                                        post { onDismiss() }
                                    }
                                },
                                "GachaCaptchaBridge"
                            )
                            loadDataWithBaseURL(
                                baseUrl,
                                html,
                                "text/html",
                                "UTF-8",
                                null
                            )
                        }
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(380.dp)
                )
            }
        }
    }
}

private fun buildGeetestHtml(challenge: GeetestChallenge): String {
    val safeGt = JSONObject.quote(challenge.gt)
    val safeChallenge = JSONObject.quote(challenge.challenge)
    val safeRiskType = JSONObject.quote(challenge.riskType)
    return if (challenge.useV4) {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <script src="https://static.geetest.com/v4/gt4.js"></script>
          <style>
            body { margin: 0; padding: 16px; font-family: sans-serif; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 320px; background: transparent; }
            #tip { color: #666; font-size: 13px; margin-bottom: 14px; }
          </style>
        </head>
        <body>
          <div id="tip">正在加载官方验证组件…</div>
          <div id="captcha"></div>
          <script>
            initGeetest4({
              captchaId: $safeGt,
              product: 'bind',
              language: 'zho',
              riskType: $safeRiskType
            }, function(captchaObj) {
              captchaObj.onReady(function() {
                document.getElementById('tip').innerText = '请手动完成下方官方人机验证';
                captchaObj.showCaptcha();
              }).onSuccess(function() {
                var res = captchaObj.getValidate();
                if (res && window.GachaCaptchaBridge) {
                  window.GachaCaptchaBridge.onSuccess(JSON.stringify(res));
                }
              }).onClose(function() {
                if (window.GachaCaptchaBridge) window.GachaCaptchaBridge.onClose();
              }).onError(function(e) {
                document.getElementById('tip').innerText = '验证组件加载失败，请检查网络后重试';
              });
            });
          </script>
        </body>
        </html>
        """.trimIndent()
    } else {
        """
        <!DOCTYPE html>
        <html>
        <head>
          <meta charset="utf-8" />
          <meta name="viewport" content="width=device-width, initial-scale=1.0" />
          <script src="https://static.geetest.com/static/tools/gt.js"></script>
          <style>
            body { margin: 0; padding: 16px; font-family: sans-serif; display: flex; flex-direction: column; align-items: center; justify-content: center; min-height: 320px; background: transparent; }
            #tip { color: #666; font-size: 13px; margin-bottom: 14px; }
          </style>
        </head>
        <body>
          <div id="tip">正在加载官方验证组件…</div>
          <div id="captcha"></div>
          <script>
            initGeetest({
              gt: $safeGt,
              challenge: $safeChallenge,
              offline: false,
              new_captcha: ${challenge.newCaptcha == 1},
              product: 'bind',
              lang: 'zh-cn'
            }, function(captchaObj) {
              captchaObj.onReady(function() {
                document.getElementById('tip').innerText = '请手动完成下方官方人机验证';
                captchaObj.verify();
              }).onSuccess(function() {
                var res = captchaObj.getValidate();
                if (res && window.GachaCaptchaBridge) {
                  window.GachaCaptchaBridge.onSuccess(JSON.stringify(res));
                }
              }).onClose(function() {
                if (window.GachaCaptchaBridge) window.GachaCaptchaBridge.onClose();
              });
            });
          </script>
        </body>
        </html>
        """.trimIndent()
    }
}
