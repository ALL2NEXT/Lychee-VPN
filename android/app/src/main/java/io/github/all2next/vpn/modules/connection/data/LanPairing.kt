package io.github.all2next.vpn.modules.connection.data

import java.math.BigInteger
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.security.spec.ECPoint
import java.security.spec.ECPublicKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** One foreground session. Only the public key is returned before confirmation. */
internal object LanPairing {
    private const val PORT = 48736

    private fun mac(key: ByteArray, data: ByteArray) =
        Mac.getInstance("HmacSHA256").run {
            init(SecretKeySpec(key, "HmacSHA256"))
            doFinal(data)
        }

    private fun coordinate(n: BigInteger) =
        (ByteArray(32) + n.toByteArray()).takeLast(32).toByteArray()

    private fun localAddress(peer: InetAddress, addresses: List<String>): Inet4Address? {
        if (peer !is Inet4Address || !peer.isSiteLocalAddress) return null
        for (host in addresses) {
            val ip = InetAddress.getByName(host) as? Inet4Address ?: continue
            if (ip == peer || !ip.isSiteLocalAddress) continue
            val link = NetworkInterface.getByInetAddress(ip)?.interfaceAddresses
                ?.firstOrNull { it.address == ip } ?: continue
            val prefix = link.networkPrefixLength.toInt()
            if (prefix !in 1..31) continue
            val mask = -1 shl (32 - prefix)
            if ((ByteBuffer.wrap(ip.address).int xor ByteBuffer.wrap(peer.address).int) and mask == 0) return ip
        }
        return null
    }

    suspend fun share(
        addresses: List<String>, port: Int, user: String, password: String,
        active: () -> Boolean, approve: suspend (String, String) -> Boolean
    ) {
        val id = user.toByteArray()
        val secret = password.toByteArray()
        require(port in 1..65535 && id.size <= 255 && secret.size <= 255)
        val pair = KeyPairGenerator.getInstance("EC").apply {
            initialize(ECGenParameterSpec("secp256r1"))
        }.generateKeyPair()
        val pub = pair.public as ECPublicKey
        val point = byteArrayOf(4) + coordinate(pub.w.affineX) + coordinate(pub.w.affineY)
        val end = System.nanoTime() + 90_000_000_000L
        DatagramSocket(PORT).use { socket ->
            socket.soTimeout = 300
            var peer: InetSocketAddress? = null
            var commitment = byteArrayOf()
            var local: Inet4Address? = null
            val packet = DatagramPacket(ByteArray(128), 128)
            while (active() && System.nanoTime() < end) {
                packet.length = packet.data.size
                try { socket.receive(packet) } catch (_: SocketTimeoutException) { continue }
                val from = packet.socketAddress as InetSocketAddress
                if (peer != null && peer != from) continue
                val data = packet.data.copyOf(packet.length)
                if (data.size < 5) continue
                val body = data.copyOfRange(5, data.size)
                when (String(data, 0, 5, Charsets.US_ASCII)) {
                    "A2S1C" -> {
                        if (body.size != 32) continue
                        if (peer == null) {
                            local = localAddress(from.address, addresses) ?: continue
                            peer = from
                            commitment = body
                        }
                        if (!body.contentEquals(commitment)) continue
                        val reply = "A2S1P".toByteArray() + point
                        socket.send(DatagramPacket(reply, reply.size, from))
                    }
                    "A2S1K" -> {
                        val address = local ?: continue
                        if (body.size != 65 || body[0].toInt() != 4 ||
                            !MessageDigest.getInstance("SHA-256").digest(body).contentEquals(commitment)) continue
                        val other = ECPoint(BigInteger(1, body.copyOfRange(1, 33)), BigInteger(1, body.copyOfRange(33, 65)))
                        val shared = KeyAgreement.getInstance("ECDH").run {
                            init(pair.private)
                            doPhase(KeyFactory.getInstance("EC").generatePublic(ECPublicKeySpec(other, pub.params)), true)
                            generateSecret()
                        }
                        val transcript = "A2S1".toByteArray() + body + point
                        val prk = mac(transcript, shared)
                        val number = ByteBuffer.wrap(mac(prk, "code".toByteArray())).int.toLong() and 0xffffffffL
                        val code = (number % 100_000_000).toString().padStart(8, '0')
                        if (!approve(from.address.hostAddress.orEmpty(), code) || !active() || System.nanoTime() >= end) return
                        val plain = ByteBuffer.allocate(7 + id.size + secret.size)
                            .put(address.address).putShort(port.toShort()).put(id.size.toByte()).put(id).put(secret).array()
                        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(mac(prk, "key".toByteArray()), "AES"))
                        cipher.updateAAD(transcript)
                        val reply = "A2S1D".toByteArray() + cipher.iv + cipher.doFinal(plain)
                        repeat(3) { socket.send(DatagramPacket(reply, reply.size, from)) }
                        return
                    }
                }
            }
            throw SocketTimeoutException()
        }
    }
}