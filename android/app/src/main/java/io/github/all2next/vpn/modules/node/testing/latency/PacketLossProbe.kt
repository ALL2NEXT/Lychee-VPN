package io.github.all2next.vpn.modules.node.testing.latency

import android.net.Network
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import android.system.StructPollfd
import io.github.all2next.vpn.modules.node.api.PacketLoss
import io.github.all2next.vpn.shared.model.SpeedTestSettings
import java.net.Inet6Address
import java.nio.ByteBuffer
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** 记录每个序号第一次准时到达的回包，允许乱序，忽略重复和迟到的回包。 */
internal class EchoSamples(count: Int, private val timeoutMs: Int) {
    private val deadlines = LongArray(count) { -1L }
    var received = 0
        private set

    fun sent(sequence: Int, now: Long) {
        deadlines[sequence] = now + timeoutMs
    }

    fun reply(sequence: Int, now: Long) {
        if (sequence !in deadlines.indices || now > deadlines[sequence]) return
        deadlines[sequence] = -1
        received++
    }

    fun percent(): Float = if (received == 0) PacketLoss.NO_REPLY
        else (deadlines.size - received) * 100f / deadlines.size
}

/** 只测物理网络到服务器入口。使用系统 ICMP 数据报套接字，由内核填写标识符和校验和。 */
internal object PacketLossProbe {
    suspend fun measure(network: Network?, server: String, settings: SpeedTestSettings): Float =
        withContext(Dispatchers.IO) {
            if (network == null || server.isBlank()) return@withContext PacketLoss.FAILED
            try {
                val addresses = network.getAllByName(server.trim().removeSurrounding("[", "]"))
                val address = addresses.firstOrNull { it !is Inet6Address } ?: addresses.first()
                val v6 = address is Inet6Address
                val fd = Os.socket(
                    if (v6) OsConstants.AF_INET6 else OsConstants.AF_INET,
                    OsConstants.SOCK_DGRAM,
                    if (v6) OsConstants.IPPROTO_ICMPV6 else OsConstants.IPPROTO_ICMP
                )
                try {
                    network.bindSocket(fd)
                    Os.connect(fd, address, 0)
                    val poll = arrayOf(StructPollfd().apply {
                        this.fd = fd
                        events = OsConstants.POLLIN.toShort()
                    })
                    val nonce = Random.nextLong()
                    val request = ByteBuffer.allocate(8 + settings.packetLossPayloadBytes)
                    request.put(0, (if (v6) 128 else 8).toByte())
                    request.putLong(8, nonce)
                    val response = ByteBuffer.allocate(request.capacity())
                    val count = settings.packetLossCount
                    val samples = EchoSamples(count, settings.packetLossTimeoutMs)
                    var sent = 0
                    var nextSend = 0L
                    var deadline = 0L
                    while (samples.received < count) {
                        currentCoroutineContext().ensureActive()
                        val now = SystemClock.elapsedRealtime()
                        if (sent < count && now >= nextSend) {
                            request.putShort(6, sent.toShort())
                            check(Os.write(fd, request.array(), 0, request.capacity()) == request.capacity())
                            samples.sent(sent++, now)
                            nextSend = now + settings.packetLossIntervalMs
                            deadline = now + settings.packetLossTimeoutMs
                        }
                        val wait = (if (sent < count) nextSend else deadline) - now
                        if (wait <= 0) break
                        // 短轮询保证取消后及时关闭套接字，丢包不会阻塞下一个探针。
                        if (Os.poll(poll, wait.coerceAtMost(100).toInt()) == 0) continue
                        check(poll[0].revents.toInt() and OsConstants.POLLIN != 0)
                        val size = Os.read(fd, response.array(), 0, response.capacity())
                        if (size >= 16 && response.get(0) == (if (v6) 129 else 0).toByte() &&
                            response.get(1).toInt() == 0 && response.getLong(8) == nonce
                        ) {
                            samples.reply(response.getShort(6).toInt(), SystemClock.elapsedRealtime())
                        }
                    }
                    samples.percent()
                } finally {
                    Os.close(fd)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                PacketLoss.FAILED
            }
        }
}
