package io.github.all2next.vpn.modules.account.data

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileNotFoundException
import java.io.IOException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

internal class StoredSession(
    val backendUrl: String,
    val uid: String,
    val refreshToken: String,
    val refreshExpiresAt: Long,
    val absoluteExpiresAt: Long
)

internal interface SessionStorage {
    fun read(): StoredSession?
    fun write(session: StoredSession)
    fun clear()
}

/** The file is excluded from Android backup. Its key is held by Android Keystore. */
internal class SessionStore(context: Context, private val name: String = "account_session_v1") : SessionStorage {
    private val file = AtomicFile(File(context.noBackupFilesDir, name))

    override fun read(): StoredSession? {
        val encrypted = try { file.readFully() } catch (_: FileNotFoundException) { return null }
        if (encrypted.size !in (IV_BYTES + 16)..8192) throw IOException("invalid_session_store")
        val key = keystore().getKey(name, null) as? SecretKey ?: throw IOException("session_key_missing")
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, encrypted, 0, IV_BYTES))
        val plaintext = cipher.doFinal(encrypted, IV_BYTES, encrypted.size - IV_BYTES)
        try {
            return DataInputStream(ByteArrayInputStream(plaintext)).use { input ->
                StoredSession(input.readUTF(), input.readUTF(), input.readUTF(), input.readLong(), input.readLong())
            }
        } finally {
            plaintext.fill(0)
        }
    }

    override fun write(session: StoredSession) {
        val key = keystore().getKey(name, null) as? SecretKey ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE).run {
                init(KeyGenParameterSpec.Builder(name, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
                generateKey()
            }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key)
        if (cipher.iv.size != IV_BYTES) throw IOException("invalid_session_iv")
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use { output ->
            output.writeUTF(session.backendUrl)
            output.writeUTF(session.uid)
            output.writeUTF(session.refreshToken)
            output.writeLong(session.refreshExpiresAt)
            output.writeLong(session.absoluteExpiresAt)
        }
        val plaintext = buffer.toByteArray()
        val encrypted = try { cipher.doFinal(plaintext) } finally { plaintext.fill(0) }
        val target = file.startWrite()
        try {
            target.write(cipher.iv)
            target.write(encrypted)
            file.finishWrite(target)
        } catch (error: Exception) {
            file.failWrite(target)
            throw error
        }
    }

    override fun clear() {
        file.delete()
        // A leftover file must become unreadable even if the filesystem could not remove it.
        keystore().deleteEntry(name)
    }

    private fun keystore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
    }
}
