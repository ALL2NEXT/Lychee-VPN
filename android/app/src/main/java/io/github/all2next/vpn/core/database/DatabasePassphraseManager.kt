package io.github.all2next.vpn.core.database

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import io.github.all2next.vpn.core.migration.LegacyBrandIdentifiers
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

object DatabasePassphraseManager {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "lychee_sqlcipher_wrap_key_v1"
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
            if (hasKey(KEY_ALIAS)) {
                runCatching { unwrapPassphrase(wrapped, KEY_ALIAS) }
                    .getOrNull()
                    ?.let { return it }
            }

            if (hasKey(LegacyBrandIdentifiers.SQLCIPHER_WRAP_KEY_ALIAS)) {
                val passphrase = runCatching {
                    unwrapPassphrase(wrapped, LegacyBrandIdentifiers.SQLCIPHER_WRAP_KEY_ALIAS)
                }.getOrElse {
                    throw IllegalStateException(
                        "Unable to decrypt the existing SQLCipher key; encrypted data was preserved.",
                        it
                    )
                }
                try {
                    rewrapWithLycheeKey(prefs, passphrase)
                    return passphrase
                } catch (error: Exception) {
                    passphrase.fill(0)
                    throw IllegalStateException(
                        "Unable to migrate the SQLCipher key; encrypted data was preserved.",
                        error
                    )
                }
            }

            throw IllegalStateException(
                "The SQLCipher wrapping key is unavailable; encrypted data was preserved."
            )
        }

        check(!encryptedDatabaseExists) {
            "Encrypted database exists without its wrapped key; refusing to create a replacement key."
        }

        val passphrase = ByteArray(DB_KEY_LENGTH_BYTES).also { SecureRandom().nextBytes(it) }
        try {
            val wrappedBlob = wrapPassphrase(passphrase, KEY_ALIAS)
            check(prefs.edit().putString(PREF_WRAPPED_DB_KEY, wrappedBlob).commit()) {
                "Unable to persist the SQLCipher wrapping key."
            }
            return passphrase
        } catch (error: Exception) {
            passphrase.fill(0)
            throw error
        }
    }

    /** 注销账户时删除数据库凭据和两个受支持的 Keystore 别名。 */
    fun clear(context: Context) {
        context.applicationContext
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .clear()
            .apply()
        deleteKeyIfExists(KEY_ALIAS)
        deleteKeyIfExists(LegacyBrandIdentifiers.SQLCIPHER_WRAP_KEY_ALIAS)
    }

    private fun rewrapWithLycheeKey(
        prefs: android.content.SharedPreferences,
        passphrase: ByteArray
    ) {
        val wrapped = wrapPassphrase(passphrase, KEY_ALIAS)
        val verified = unwrapPassphrase(wrapped, KEY_ALIAS)
        try {
            check(verified.contentEquals(passphrase)) { "SQLCipher key migration verification failed." }
        } finally {
            verified.fill(0)
        }
        check(prefs.edit().putString(PREF_WRAPPED_DB_KEY, wrapped).commit()) {
            "Unable to save the migrated SQLCipher key."
        }
        // 保留旧 Keystore 别名，供迁移回滚和历史安装恢复使用。
    }

    private fun wrapPassphrase(passphrase: ByteArray, alias: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateWrapKey(alias))
        val encrypted = cipher.doFinal(passphrase)
        val payload = ByteArray(GCM_IV_LENGTH + encrypted.size)
        System.arraycopy(cipher.iv, 0, payload, 0, GCM_IV_LENGTH)
        System.arraycopy(encrypted, 0, payload, GCM_IV_LENGTH, encrypted.size)
        encrypted.fill(0)
        return Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    private fun unwrapPassphrase(base64Payload: String, alias: String): ByteArray {
        val payload = Base64.decode(base64Payload, Base64.DEFAULT)
        require(payload.size > GCM_IV_LENGTH) { "Invalid wrapped DB key payload" }

        val iv = payload.copyOfRange(0, GCM_IV_LENGTH)
        val ciphertext = payload.copyOfRange(GCM_IV_LENGTH, payload.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            getExistingWrapKey(alias),
            GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
        )
        return cipher.doFinal(ciphertext)
    }

    private fun hasKey(alias: String): Boolean = runCatching {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        keyStore.getKey(alias, null) is SecretKey
    }.getOrDefault(false)

    private fun getExistingWrapKey(alias: String): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        return keyStore.getKey(alias, null) as? SecretKey
            ?: throw IllegalStateException("Missing Android Keystore alias: $alias")
    }

    private fun getOrCreateWrapKey(alias: String): SecretKey {
        if (hasKey(alias)) return getExistingWrapKey(alias)
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            ANDROID_KEYSTORE
        )
        val spec = KeyGenParameterSpec.Builder(
            alias,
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

    private fun deleteKeyIfExists(alias: String) {
        runCatching {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(alias)) keyStore.deleteEntry(alias)
        }
    }
}
