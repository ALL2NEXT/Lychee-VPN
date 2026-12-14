package io.github.all2next.vpn.modules.connection.diagnostics

import io.github.all2next.vpn.modules.connection.api.IpAddressDetectionStatus
import io.github.all2next.vpn.modules.connection.api.IpAddressProbeResult
import io.github.all2next.vpn.modules.connection.api.IpAddressSnapshot
import io.github.all2next.vpn.shared.model.IpAddressTestSettings
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withTimeoutOrNull

internal object EntryDetector {
    suspend fun detect(
        server: String,
        settings: IpAddressTestSettings,
        resolve: (String) -> Array<InetAddress>
    ): IpAddressSnapshot {
        val host = server.trim().removeSurrounding("[", "]")
        if (host.isBlank()) return IpAddressSnapshot()
        return try {
            withTimeoutOrNull(settings.timeoutSeconds * 1000L) {
                runInterruptible(Dispatchers.IO) {
                    val addresses = when {
                        ':' in host -> {
                            require(host.matches(Regex("[0-9a-fA-F:.]+")))
                            listOf(InetAddress.getByName(host))
                        }
                        host.all { it.isDigit() || it == '.' } -> {
                            val parts = host.split('.')
                            require(parts.size == 4 && parts.all { it.length in 1..3 && it.toInt() in 0..255 })
                            listOf(InetAddress.getByAddress(ByteArray(4) { parts[it].toInt().toByte() }))
                        }
                        else -> resolve(host).distinct()
                    }
                    val v4 = mutableListOf<IpAddressProbeResult>()
                    val v6 = mutableListOf<IpAddressProbeResult>()
                    for (ip in addresses) {
                        val target = when {
                            ip is Inet4Address && settings.ipv4Enabled -> v4
                            ip is Inet6Address && settings.ipv6Enabled -> v6
                            else -> continue
                        }
                        val address = ip.hostAddress ?: continue
                        val provider = CdnRanges.provider(ip.address)
                        target += IpAddressProbeResult(
                            source = host,
                            address = address,
                            cloudflare = if (CdnRanges.available) provider == "Cloudflare" else null,
                            cdnProvider = provider
                        )
                    }
                    val status = if (v4.isEmpty() && v6.isEmpty()) IpAddressDetectionStatus.FAILED
                        else IpAddressDetectionStatus.COMPLETE
                    IpAddressSnapshot(status, v4, v6)
                }
            } ?: IpAddressSnapshot(IpAddressDetectionStatus.TIMED_OUT)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            IpAddressSnapshot(IpAddressDetectionStatus.FAILED)
        }
    }
}
