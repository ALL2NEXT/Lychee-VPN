package io.github.all2next.vpn.modules.home.ui

import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.google.gson.JsonParser
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.InetAddress
import kotlin.coroutines.resume

private val ipLarkScript = """
(() => {
    if (location.origin !== 'https://iplark.com') return null;
    const card = document.querySelector('.ip-card');
    if (!card) return null;
    const ip = card.querySelector('.ip-highlight')?.textContent.trim();
    if (!ip) return null;
    const fields = {};
    const tags = Array.from(card.querySelectorAll('.ip-header .sub-tag,.ip-header .tag'), el => el.innerText.trim());
    if (tags.length) fields['标签'] = tags.join(' · ');
    for (const item of card.querySelectorAll('.info-item')) {
        const label = item.querySelector('label')?.innerText.trim() || '';
        const name = ['数字地址','国家/地区','ASN','企业','使用场景','代理检测','IDC/SOCKS识别']
            .find(key => label.startsWith(key));
        const value = item.querySelector('.value')?.innerText.trim().replace(/\.\.\.$/, '');
        if (name && value) fields[name] = value.includes('点击开始') ? '未检测' : value;
    }
    const score = card.querySelector('#score-value')?.innerText.trim();
    if (/^\d{1,3}$/.test(score) && Number(score) <= 100) fields['IP评分'] = score + '/100';
    return {ip, fields};
})()
""".trimIndent()

internal fun matchesIpLarkAddress(expected: String, actual: String): Boolean {
    if (':' !in expected) return actual == expected
    if (':' !in actual || !actual.matches(Regex("[a-fA-F0-9:.]+"))) return false
    return runCatching { InetAddress.getByName(actual).hostAddress == expected }.getOrDefault(false)
}

internal fun parseIpLarkCard(raw: String): Pair<String, Map<String, String>>? = runCatching {
    val card = JsonParser.parseString(raw).asJsonObject
    val ip = card.get("ip").asString
    val fields = card.getAsJsonObject("fields").entrySet().associate { it.key to it.value.asString }
    ip to fields
}.getOrNull()

@SuppressLint("SetJavaScriptEnabled")
@Composable
internal fun IpLarkDetails(address: String) {
    var opened by remember { mutableStateOf(false) }
    TextButton(onClick = { opened = true }) { Text("查询 IPLark 详情") }
    if (!opened) return

    var browser by remember { mutableStateOf<WebView?>(null) }
    var fields by remember { mutableStateOf(emptyMap<String, String>()) }
    var web by remember { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("正在读取 IPLark 网页…") }
    LaunchedEffect(browser, attempt) {
        val view = browser ?: return@LaunchedEffect
        status = "正在读取 IPLark 网页…"
        var targeted = false
        repeat(40) {
            delay(500)
            val raw = suspendCancellableCoroutine<String?> { pending ->
                view.evaluateJavascript(ipLarkScript) { pending.resume(it) }
            } ?: return@repeat
            val (ip, values) = parseIpLarkCard(raw) ?: return@repeat
            if (!matchesIpLarkAddress(address, ip)) {
                if (!targeted) {
                    targeted = true
                    view.loadUrl("https://iplark.com/$address")
                }
                return@repeat
            }
            fields = values
            if ("IP评分" in fields && "代理检测" in fields && it >= 4) return@LaunchedEffect
        }
        status = "未能读取该地址，请查看网页或重试。"
    }
    AlertDialog(
        onDismissRequest = { opened = false },
        title = { Text("IPLark · $address") },
        text = {
            Column {
                AndroidView(
                    modifier = Modifier.fillMaxWidth().height(
                        when {
                            web -> 380.dp
                            fields.isEmpty() -> 180.dp
                            else -> 0.dp
                        }
                    ),
                    factory = { context ->
                        WebView(context).apply {
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            settings.allowFileAccess = false
                            settings.allowContentAccess = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                                    request.url.scheme != "https" || request.url.host != "iplark.com"
                            }
                            browser = this
                            loadUrl("https://iplark.com/")
                        }
                    },
                    onRelease = { it.destroy() },
                    update = {}
                )
                if (!web) Column(Modifier.verticalScroll(rememberScrollState())) {
                    if (fields.isEmpty()) Text(status)
                    fields.forEach { (label, value) -> Text("$label：$value") }
                    Text("IDC/SOCKS 需在网页中手动检测。")
                }
            }
        },
        dismissButton = {
            Row {
                TextButton(onClick = {
                    web = !web
                    if (!web) attempt++
                }) { Text(if (web) "读取结果" else "查看网页") }
                TextButton(onClick = {
                    fields = emptyMap()
                    browser?.reload()
                    attempt++
                }) { Text("重试") }
            }
        },
        confirmButton = { TextButton(onClick = { opened = false }) { Text("关闭") } }
    )
}
