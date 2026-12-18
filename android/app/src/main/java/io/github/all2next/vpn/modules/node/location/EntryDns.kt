package io.github.all2next.vpn.modules.node.location

import android.content.Context
import android.net.ConnectivityManager
import android.net.DnsResolver
import android.os.Build
import android.os.CancellationSignal
import android.system.Os
import android.system.OsConstants
import androidx.annotation.RequiresApi
import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.ByteBuffer
import java.nio.channels.DatagramChannel
import java.security.SecureRandom
import kotlin.coroutines.resume
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.minidns.dnsmessage.DnsMessage
import org.minidns.dnsmessage.Question
import org.minidns.record.CNAME
import org.minidns.record.InternetAddressRR
import org.minidns.record.Record.TYPE

internal suspend fun resolveEntry(context: Context, host: String): List<InetAddress> {
    Os.inet_pton(if (':' in host) OsConstants.AF_INET6 else OsConstants.AF_INET, host)?.let {
        return listOf(it)
    }
    if (Build.VERSION.SDK_INT >= 29) return systemQuery(host)
    val manager = context.getSystemService(ConnectivityManager::class.java) ?: return emptyList()
    val links = manager.getLinkProperties(manager.activeNetwork) ?: return emptyList()
    // Android 9 的加密 DNS 不应降级为明文请求。
    if (Build.VERSION.SDK_INT >= 28 && links.isPrivateDnsActive) return emptyList()
    return legacyQuery(host, links.dnsServers)
}

@RequiresApi(29)
private suspend fun systemQuery(host: String): List<InetAddress> = suspendCancellableCoroutine { cont ->
    val signal = CancellationSignal()
    cont.invokeOnCancellation { signal.cancel() }
    DnsResolver.getInstance().query(null, host, DnsResolver.FLAG_EMPTY, { it.run() }, signal,
        object : DnsResolver.Callback<List<InetAddress>> {
            override fun onAnswer(answer: List<InetAddress>, rcode: Int) {
                cont.resume(if (rcode == 0) answer else emptyList())
            }
            override fun onError(error: DnsResolver.DnsException) = cont.resume(emptyList())
        })
}

private val random = SecureRandom()

// API 24–28 的 getAllByName 不响应中断。中断 NIO 读取会关闭通道。
private suspend fun legacyQuery(host: String, servers: List<InetAddress>): List<InetAddress> = buildList {
    for (type in listOf(TYPE.A, TYPE.AAAA)) {
        val question = Question(host, type)
        for (server in servers) {
            val request = DnsMessage.builder().setQuestion(question).setRecursionDesired(true)
                .setId(random.nextInt(65536)).build()
            val response = try {
                withTimeoutOrNull(1000L) {
                    runInterruptible {
                        DatagramChannel.open().use { channel ->
                            channel.connect(InetSocketAddress(server, 53))
                            channel.write(ByteBuffer.wrap(request.toArray()))
                            val buffer = ByteBuffer.allocate(4096)
                            val length = channel.read(buffer)
                            DnsMessage(buffer.array().copyOf(length))
                        }
                    }
                }
            } catch (_: IOException) {
                null
            } ?: continue
            if (!response.qr || response.id != request.id || response.truncated ||
                response.questions != request.questions || response.responseCode != DnsMessage.RESPONSE_CODE.NO_ERROR
            ) continue
            var name = question.name
            for (record in response.answerSection) {
                if (record.name != name) continue
                when (val data = record.payload) {
                    is CNAME -> name = data.target
                    is InternetAddressRR<*> -> if (record.type == type) add(data.inetAddress)
                }
            }
            break
        }
    }
}
