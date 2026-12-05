package io.github.all2next.vpn.core.network.auth

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.security.keystore.StrongBoxUnavailableException
import com.google.gson.JsonObject
import okhttp3.Request
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.security.UnrecoverableKeyException
import java.security.interfaces.ECPublicKey
import java.security.spec.ECGenParameterSpec
import java.util.UUID

internal fun ByteArray.base64Url(): String = toByteString().base64Url().trimEnd('=')
private fun String.base64Url(): String = encodeUtf8().base64Url().trimEnd('=')

internal class SigningKeyUnavailable(cause: Exception? = null) : IOException("device_key_unavailable", cause)

internal class DeviceSigningKey(private val context: Context) {
    @Synchronized
    fun sign(enrollment: Boolean, input: (JsonObject) -> String): Pair<String, ByteArray> {
        try {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val entry = try {
                store.getEntry(ALIAS, null) as? KeyStore.PrivateKeyEntry
            } catch (error: UnrecoverableKeyException) {
                if (!enrollment) throw error
                store.deleteEntry(ALIAS)
                null
            }
            if (entry != null) {
                try {
                    return signWithEntry(entry, input)
                } catch (error: java.security.InvalidKeyException) {
                    if (!enrollment) throw error
                    store.deleteEntry(ALIAS)
                }
            }
            if (!enrollment) throw SigningKeyUnavailable()
            if (Build.VERSION.SDK_INT >= 28 &&
                context.packageManager.hasSystemFeature(PackageManager.FEATURE_STRONGBOX_KEYSTORE)
            ) {
                try {
                    generate(true)
                } catch (_: StrongBoxUnavailableException) {
                    generate(false)
                }
            } else {
                generate(false)
            }
            return signWithEntry(store.getEntry(ALIAS, null) as KeyStore.PrivateKeyEntry, input)
        } catch (error: SigningKeyUnavailable) {
            throw error
        } catch (error: Exception) {
            throw SigningKeyUnavailable(error)
        }
    }

    private fun generate(strongBox: Boolean) {
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
        if (Build.VERSION.SDK_INT >= 28 && strongBox) spec.setIsStrongBoxBacked(true)
        KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply {
            initialize(spec.build())
            generateKeyPair()
        }
    }

    private fun signWithEntry(
        entry: KeyStore.PrivateKeyEntry,
        input: (JsonObject) -> String
    ): Pair<String, ByteArray> {
        val point = (entry.certificate.publicKey as ECPublicKey).w
        fun coordinate(bytes: ByteArray): String =
            ByteArray(32).also { result ->
                val size = minOf(bytes.size, result.size)
                bytes.copyInto(result, result.size - size, bytes.size - size)
            }.base64Url()
        val jwk = JsonObject().apply {
            addProperty("kty", "EC")
            addProperty("crv", "P-256")
            addProperty("x", coordinate(point.affineX.toByteArray()))
            addProperty("y", coordinate(point.affineY.toByteArray()))
        }
        val message = input(jwk)
        val signature = Signature.getInstance("SHA256withECDSA").run {
            initSign(entry.privateKey)
            update(message.toByteArray(Charsets.US_ASCII))
            sign()
        }
        return message to joseSignature(signature)
    }

    private companion object {
        const val ALIAS = "account-device-signing-v1"
    }
}

/** Java's ECDSA provider returns ASN.1 DER. JWS ES256 uses the two 32-byte unsigned coordinates. */
internal fun joseSignature(der: ByteArray): ByteArray {
    require(der.size in 8..72 && der[0] == 0x30.toByte() && der[1].toInt() == der.size - 2)
    var offset = 2
    val raw = ByteArray(64)
    for (component in 0..1) {
        require(offset + 2 <= der.size && der[offset++] == 0x02.toByte())
        val size = der[offset++].toInt()
        require(size in 1..33 && offset + size <= der.size && der[offset] >= 0)
        val skip = if (size > 1 && der[offset] == 0.toByte()) 1 else 0
        val width = size - skip
        require(width <= 32)
        der.copyInto(raw, (component + 1) * 32 - width, offset + skip, offset + size)
        offset += size
    }
    require(offset == der.size)
    return raw
}

internal class EnrollmentProof(val challenge: String)

internal fun deviceProof(
    request: Request,
    path: String,
    bodyHash: String,
    token: String?,
    challenge: String?,
    sign: (Boolean, (JsonObject) -> String) -> Pair<String, ByteArray>,
    seconds: Long = System.currentTimeMillis() / 1000
): String {
    val uri = request.url.newBuilder().encodedPath(path).query(null).fragment(null)
        .username("").password("").build().toString()
    val query = request.url.encodedQuery?.let { "?$it" }.orEmpty()
    val payload = JsonObject().apply {
        addProperty("jti", UUID.randomUUID().toString())
        addProperty("iat", seconds)
        addProperty("htm", request.method)
        addProperty("htu", uri)
        addProperty("qsh", query.encodeUtf8().sha256().base64Url().trimEnd('='))
        addProperty("bht", bodyHash)
        token?.let { addProperty("ath", it.encodeUtf8().sha256().base64Url().trimEnd('=')) }
        challenge?.let { addProperty("nonce", it) }
    }
    val (message, signature) = sign(challenge != null) { jwk ->
        val header = JsonObject().apply {
            addProperty("typ", "dpop+jwt")
            addProperty("alg", "ES256")
            add("jwk", jwk)
        }
        header.toString().base64Url() + "." + payload.toString().base64Url()
    }
    return message + "." + signature.base64Url()
}
