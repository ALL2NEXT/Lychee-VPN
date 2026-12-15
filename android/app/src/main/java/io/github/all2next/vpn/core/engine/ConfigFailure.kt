package io.github.all2next.vpn.core.engine

import io.github.all2next.vpn.shared.model.ProxyCore

/** Native errors may echo credentials. Keep only known field names and diagnostic phrases. */
internal class ConfigFailure(core: ProxyCore, code: String, detail: String) : IllegalArgumentException(
    core.displayName + " " + core.version + " " + code + " " + safeDetail(detail) + "，请检查协议参数与核心版本"
)

private fun safeDetail(detail: String): String {
    val fields = listOf("idle_session_timeout", "idle_session_check_interval", "min_idle_session", "server_port",
        "server_ports", "hop_interval", "flow", "encryption", "uuid", "password", "private_key", "public_key",
        "reality", "transport", "tls", "certificate", "fingerprint", "xhttpSettings", "outbounds", "dns", "route")
    val reasons = listOf("invalid duration", "unknown field", "invalid character", "unsupported",
        "missing", "invalid", "not found", "failed to parse", "timeout")
    return listOfNotNull(fields.firstOrNull { detail.contains(it, true) },
        reasons.firstOrNull { detail.contains(it, true) }).joinToString(": ").ifBlank { "config" }
}

internal inline fun generateChecked(core: ProxyCore, build: () -> String): String = try {
    build()
} catch (error: kotlinx.coroutines.CancellationException) {
    throw error
} catch (error: IllegalArgumentException) {
    throw ConfigFailure(core, "CONFIG_GENERATION_FAILED", error.message.orEmpty())
}
