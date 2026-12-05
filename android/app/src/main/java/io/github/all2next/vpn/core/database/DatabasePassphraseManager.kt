package io.github.all2next.vpn.core.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.GeneralSecurityException
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object DatabasePassphraseManager {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "sqlcipher_wrap_key_v1"
    private val WRAP_KEY_ALIASES = listOf(
        KEY_ALIAS,
        "lychee_sqlcipher_wrap_key_v1",
        "firefly_sqlcipher_wrap_key_v1"
    )
    private const val PREFS_NAME = "secure_db_prefs"
    private const val PREF_WRAPPED_DB_KEY = "wrapped_sqlcipher_db_key_v1"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val DB_KEY_LENGTH_BYTES = 32

    @Synchronized
    fun getOrCreatePassphrase(
        context: Context,
        encryptedDatabaseExists: Boolean = false
    ): ByteArray {
        val appContext = context.applicationContext
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val wrapped = prefs.getString(PREF_WRAPPED_DB_KEY, null)
        if (!wrapped.isNullOrBlank()) {
            try {
                return unwrapPassphrase(wrapped)
            } catch (error: Exception) {
                throw IllegalStateException(
                    "Unable to decrypt the existing SQLCipher key; encrypted data was preserved.",
                    error
                )
            }
        }

        check(!encryptedDatabaseExists) {
            "Encrypted database exists without its wrapped key; refusing to create a replacement key."
        }

        val passphrase = ByteArray(DB_KEY_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            val wrappedBlob = wrapPassphrase(passphrase)
            check(prefs.edit().putString(PREF_WRAPPED_DB_KEY, wrappedBlob).commit()) {
                "Unable to persist the SQLCipher wrapping key."
            }
            return passphrase
        } catch (error: Exception) {
            passphrase.fill(0)
            throw error
        }
    }

    /** 注销账户时删除数据库凭据和包装密钥。 */
    @Synchronized
    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        val keyStore = runCatching { loadKeyStore() }.getOrNull() ?: return
        for (alias in WRAP_KEY_ALIASES) {
            runCatching { keyStore.deleteEntry(alias) }
        }
    }

    private fun wrapPassphrase(passphrase: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, readWrapKey() ?: createWrapKey())
        val encrypted = cipher.doFinal(passphrase)
        val payload = ByteArray(GCM_IV_LENGTH + encrypted.size)
        System.arraycopy(cipher.iv, 0, payload, 0, GCM_IV_LENGTH)
        System.arraycopy(encrypted, 0, payload, GCM_IV_LENGTH, encrypted.size)
        encrypted.fill(0)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun unwrapPassphrase(base64Payload: String): ByteArray {
        val payload = Base64.decode(base64Payload, Base64.DEFAULT)
        require(payload.size == GCM_IV_LENGTH + DB_KEY_LENGTH_BYTES + GCM_TAG_LENGTH_BITS / Byte.SIZE_BITS) {
            "Invalid wrapped DB key payload"
        }

        val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
        val keyStore = loadKeyStore()
        var lastError: GeneralSecurityException? = null
        // 已有数据库沿用其 Keystore 条目和封装密钥，覆盖安装无需重新加密。
        for (alias in WRAP_KEY_ALIASES) {
            try {
                val wrapKey = keyStore.getKey(alias, null) as? SecretKey ?: continue
                val cipher = Cipher.getInstance("AES/GCM/NoPadding")
                cipher.init(Cipher.DECRYPT_MODE, wrapKey, GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv))
                return cipher.doFinal(ciphertext)
            } catch (error: GeneralSecurityException) {
                lastError = error
            }
        }
        throw IllegalStateException("No installed Keystore entry could unwrap the database key.", lastError)
    }

    private fun readWrapKey(): SecretKey? = loadKeyStore().getKey(KEY_ALIAS, null) as? SecretKey

    private fun loadKeyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun createWrapKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .setKeySize(256)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }
}
