package io.github.all2next.vpn.modules.subscription

import java.net.URLDecoder
import okhttp3.Headers
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okio.ByteString.Companion.decodeBase64

internal object SubscriptionGroupName {
    private val extended = Regex("""(?i)(?:^|;)\s*filename\*\s*=\s*"?UTF-8'[^']*'([^";]+)""")
    private val filename = Regex("""(?i)(?:^|;)\s*filename\s*=\s*"?([^";]+)""")
    private val extension = Regex("""(?i)\.(yaml|yml|txt|conf|json|ini|zip|bin|xml)$""")
    private val generic = Regex("""(?i)(config|download|file|profile|sub|subscription|clash|clash-meta|sing-box|nodes|订阅|配置)([-_ ]?\d+)?""")
    private val metadata = Regex("""(?i)(?:#\s*)?profile-title\s*[:=]\s*(.+)""")
    private val credential = Regex(
        """(?i)^(?:access[-_]?token|token|api[-_]?key|key|secret|password|auth|bearer)(?:\b|_)""" +
            """|^[a-f0-9]{16,}$|^[a-z0-9_-]{20,}=*$|^eyJ[\w-]+\.[\w-]+\.[\w-]+$"""
    )

    fun resolve(url: String, headers: Headers, raw: String, fragments: List<String>): String {
        val source = url.toHttpUrlOrNull()
        val disposition = headers["Content-Disposition"].orEmpty()
        return title(source?.encodedFragment)
            ?: title(headers["profile-title"])
            ?: fileTitle(extended, disposition)
            ?: fileTitle(filename, disposition)
            // 规范化可能拆开行内 Base64 标题，先读原文，再读已展开的订阅。
            ?: bodyTitle(raw)
            ?: fragments.firstNotNullOfOrNull(::bodyTitle)
            ?: source?.host ?: "订阅分组"
    }

    private fun bodyTitle(content: String): String? =
        content.lineSequence().firstNotNullOfOrNull { line ->
            title(metadata.matchEntire(line.trim())?.groupValues?.get(1))
        }

    private fun fileTitle(pattern: Regex, disposition: String): String? =
        title(pattern.find(disposition)?.groupValues?.get(1), file = true)

    private fun title(raw: String?, file: Boolean = false): String? {
        val value = raw?.trim()?.removeSurrounding("\"")?.takeIf { it.length in 1..1024 } ?: return null
        val decoded = try {
            URLDecoder.decode(value.replace("+", "%2B"), "UTF-8").trim()
        } catch (_: IllegalArgumentException) {
            return null
        }
        val text = if (decoded.startsWith("base64:", ignoreCase = true)) {
            decoded.substringAfter(':').trim().decodeBase64()?.utf8()?.trim() ?: return null
        } else decoded
        val stem = text.replace(extension, "").trim()
        if ((file || stem != text) && generic.matches(stem)) return null
        val name = if (file) stem else text
        return name.takeIf {
            it.length in 1..128 && it.any(Char::isLetterOrDigit) &&
                it.none { c -> c.isISOControl() || c in "/\\?&=#\uFFFD" } &&
                !credential.containsMatchIn(it)
        }
    }
}
