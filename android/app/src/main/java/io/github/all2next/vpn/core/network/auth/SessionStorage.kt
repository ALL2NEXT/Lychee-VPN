package io.github.all2next.vpn.core.network.auth

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.File
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal interface SessionStorage {
    fun read(): ByteArray?
    fun write(plaintext: ByteArray?)
}

internal class KeystoreSessionStorage(context: Context) : SessionStorage {
    private val file = AtomicFile(File(context.noBackupFilesDir, "account-session-v1"))

    override fun read(): ByteArray? {
        val bytes = try { file.readFully() } catch (_: java.io.FileNotFoundException) { return null }
        if (bytes.isEmpty()) return null
        if (bytes.size !in 29..4096) throw IOException("session_storage_invalid")
        val cipher = Cipher.getInstance(TRANSFORM)
        val key = keyStore().getKey(ALIAS, null) as? SecretKey ?: throw IOException("session_key_unavailable")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
        return cipher.doFinal(bytes, 12, bytes.size - 12)
    }

    override fun write(plaintext: ByteArray?) {
        val bytes = if (plaintext == null) ByteArray(0) else {
            val cipher = Cipher.getInstance(TRANSFORM)
            cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
            check(cipher.iv.size == 12)
            cipher.iv + cipher.doFinal(plaintext)
        }
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        file.finishWrite(stream)
        if (!file.readFully().contentEquals(bytes)) throw IOException("session_storage_write_failed")
    }

    private fun keyStore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun encryptionKey(): SecretKey {
        val store = keyStore()
        val existing = store.getKey(ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(spec)
            generateKey()
        }
    }

    private companion object {
        const val ALIAS = "account-session-encryption-v1"
        const val TRANSFORM = "AES/GCM/NoPadding"
    }
}
