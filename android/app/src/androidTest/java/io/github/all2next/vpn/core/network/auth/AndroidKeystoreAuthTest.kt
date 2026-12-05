package io.github.all2next.vpn.core.network.auth

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.gson.JsonParser
import okhttp3.Request
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.math.BigInteger
import java.security.KeyStore
import java.security.Signature

@RunWith(AndroidJUnit4::class)
class AndroidKeystoreAuthTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun deviceProofIsSignedByANonExportableKeyThatPersistsAcrossInstances() {
        val signer = DeviceSigningKey(context)
        val request = Request.Builder().url("https://worker.example/api/client?refresh=1").build()
        val empty = "".encodeUtf8().sha256().base64Url().trimEnd('=')
        val enrollment = deviceProof(request, "/api/client", empty, null, "test-challenge", signer::sign)
        val token = ByteArray(32) { it.toByte() }.base64Url()
        val protectedProof = deviceProof(request, "/api/client", empty, token, null, DeviceSigningKey(context)::sign)
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val entry = store.getEntry("account-device-signing-v1", null) as KeyStore.PrivateKeyEntry
        assertNull(entry.privateKey.encoded)
        val firstParts = enrollment.split(".")
        val secondParts = protectedProof.split(".")
        assertEquals(firstParts[0], secondParts[0])
        assertNotEquals(firstParts[1], secondParts[1])
        for ((header, payload, signature) in listOf(firstParts, secondParts)) {
            val proof = JsonParser.parseString(payload.decodeBase64()!!.utf8()).asJsonObject
            assertEquals("https://worker.example/api/client", proof["htu"].asString)
            assertEquals("?refresh=1".encodeUtf8().sha256().base64Url().trimEnd('='), proof["qsh"].asString)
            assertTrue(Signature.getInstance("SHA256withECDSA").run {
                initVerify(entry.certificate)
                update((header + "." + payload).toByteArray(Charsets.US_ASCII))
                verify(derSignature(signature.decodeBase64()!!.toByteArray()))
            })
        }
    }

    @Test
    fun sessionStateEncryptsAtRestAndCanBeRemovedBeforeRefresh() {
        val storage = KeystoreSessionStorage(context)
        val plaintext = "fixture-session-material".toByteArray()
        try {
            storage.write(plaintext)
            assertArrayEquals(plaintext, KeystoreSessionStorage(context).read())
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            assertNull(store.getKey("account-session-encryption-v1", null).encoded)
            storage.write(null)
            assertNull(KeystoreSessionStorage(context).read())
        } finally {
            storage.write(null)
        }
    }

    private fun derSignature(raw: ByteArray): ByteArray {
        fun encode(component: ByteArray): ByteArray {
            val bytes = BigInteger(1, component).toByteArray()
            return byteArrayOf(2, bytes.size.toByte()) + bytes
        }
        val sequence = encode(raw.copyOfRange(0, 32)) + encode(raw.copyOfRange(32, 64))
        return byteArrayOf(0x30, sequence.size.toByte()) + sequence
    }
}
