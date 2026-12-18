package io.github.all2next.vpn.modules.home.data

import android.content.Context
import android.annotation.SuppressLint
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import io.github.all2next.vpn.shared.util.CountryCodeResolver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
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

internal fun parseIpLarkCard(raw: String): Pair<String, Map<String, String>>? = runCatching {
    val card = JsonParser.parseString(raw).asJsonObject
    val ip = card.get("ip").asString
    val fields = card.getAsJsonObject("fields").entrySet().associate { it.key to it.value.asString }
    ip to fields
}.getOrNull()

internal fun ipLarkMetadata(fields: Map<String, String>): IpMetadata? {
    if (fields.isEmpty()) return null
    val asn = fields["ASN"]?.let { Regex("""^AS(\d+)\b""").find(it) }
    val organization = asn?.let {
        fields.getValue("ASN").drop(it.value.length).substringBefore(" (").trim().ifBlank { null }
    } ?: fields["企业"]?.substringBefore(" (")
    return IpMetadata(
        CountryCodeResolver.normalizeCountryCode(fields["国家/地区"]),
        asn?.groupValues?.get(1)?.toLongOrNull(), organization, fields
    )
}

internal class IpLarkLookup(private val context: Context) {
    private val slots = Semaphore(2)

    // WebView 在主线程创建和释放，等待网页时挂起协程。
    @SuppressLint("SetJavaScriptEnabled")
    suspend fun request(address: InetAddress): IpMetadata? = slots.withPermit {
        withContext(Dispatchers.Main.immediate) {
            val view = WebView(context)
            try {
                view.settings.apply {
                    javaScriptEnabled = true
                    domStorageEnabled = true
                    allowFileAccess = false
                    allowContentAccess = false
                }
                view.webViewClient = object : WebViewClient() {
                    override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest) =
                        request.url.scheme != "https" || request.url.host != "iplark.com"
                }
                view.layout(0, 0, 1080, 1920)
                view.loadUrl("https://iplark.com/")
                var targeted = false
                var result: IpMetadata? = null
                withTimeoutOrNull(15_000) {
                    while (true) {
                        delay(500)
                        val raw = suspendCancellableCoroutine<String?> { pending ->
                            view.evaluateJavascript(ipLarkScript) { pending.resume(it) }
                        } ?: continue
                        val (ip, fields) = parseIpLarkCard(raw) ?: continue
                        if (parseNumericAddress(ip) != address) {
                            if (!targeted) {
                                targeted = true
                                view.loadUrl("https://iplark.com/" + address.hostAddress)
                            }
                            continue
                        }
                        val next = ipLarkMetadata(fields) ?: continue
                        if (next == result && "IP评分" in fields && "代理检测" in fields) break
                        result = next
                    }
                }
                result
            } finally {
                view.stopLoading()
                view.destroy()
            }
        }
    }
}
