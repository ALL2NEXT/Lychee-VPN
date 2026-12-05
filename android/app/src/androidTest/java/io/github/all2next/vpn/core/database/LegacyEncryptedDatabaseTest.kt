package io.github.all2next.vpn.core.database

import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.all2next.vpn.shared.model.Node
import io.github.all2next.vpn.shared.model.NodeType
import java.io.File
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class LegacyEncryptedDatabaseTest {
    @get:Rule
    val directory = TemporaryFolder()

    @Test
    fun existingLycheeDatabaseOpensWithItsOriginalKeystoreKey() = runBlocking {
        val context = FixtureContext(directory.root)
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        check(!keyStore.containsAlias(OLD_ALIAS)) { "Use a disposable test app without a legacy key." }
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").run {
            init(
                KeyGenParameterSpec.Builder(
                    OLD_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
            generateKey()
        }
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val group = NodeGroupEntity("private-source", "Imported nodes")
        val node = Node("test-node", "Test Node", NodeType.SOCKS, "192.0.2.1", 1080, "socks://192.0.2.1:1080")
        try {
            val wrapped = saveWrappedKey(context, key, passphrase)
            System.loadLibrary("sqlcipher")
            val original = Room.databaseBuilder(context, AppDatabase::class.java, OLD_DB_NAME)
                .openHelperFactory(SupportOpenHelperFactory(passphrase.copyOf()))
                .build()
            try {
                original.nodeDao().insertNodeGroupWithNodes(
                    group,
                    listOf(node),
                    listOf(NodeGroupMemberEntity(group.id, node.id))
                )
            } finally {
                original.close()
            }

            val reopened = AppDatabase.getInstance(context).nodeDao()
            assertEquals(group, reopened.getNodeGroupById(group.id))
            assertEquals(listOf(node), reopened.getNodesByGroup(group.id).first())
            assertEquals(wrapped, context.wrappedKey())
            assertFalse(context.getDatabasePath("vpn.db").exists())
        } finally {
            AppDatabase.clearAndClose(context)
            keyStore.deleteEntry(OLD_ALIAS)
            passphrase.fill(0)
        }
    }

    @Test
    fun unavailableWrappingKeyLeavesOldDatabaseAndWrappedKeyIntact() {
        val context = FixtureContext(directory.root)
        val original = byteArrayOf(11, 22, 33, 44)
        val database = context.getDatabasePath(OLD_DB_NAME).apply { writeBytes(original) }
        val unavailableKey = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val passphrase = ByteArray(32).also { SecureRandom().nextBytes(it) }
        val wrapped = saveWrappedKey(context, unavailableKey, passphrase)
        passphrase.fill(0)

        assertThrows(IllegalStateException::class.java) { AppDatabase.getInstance(context) }
        assertArrayEquals(original, database.readBytes())
        assertEquals(wrapped, context.wrappedKey())
        assertFalse(context.getDatabasePath("vpn.db").exists())
    }

    private fun saveWrappedKey(context: FixtureContext, key: SecretKey, passphrase: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val ciphertext = cipher.doFinal(passphrase)
        val wrapped = Base64.encodeToString(cipher.iv + ciphertext, Base64.NO_WRAP)
        assertTrue(context.getSharedPreferences("secure_db_prefs", Context.MODE_PRIVATE)
            .edit().putString(WRAPPED_KEY, wrapped).commit())
        return wrapped
    }

    private class FixtureContext(private val root: File) :
        ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
        override fun getApplicationContext(): Context = this
        override fun getDatabasePath(name: String): File = File(root, name)
        override fun deleteDatabase(name: String): Boolean = SQLiteDatabase.deleteDatabase(getDatabasePath(name))
        override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
            super.getSharedPreferences("$name-${root.name}", mode)

        fun wrappedKey(): String? = getSharedPreferences("secure_db_prefs", Context.MODE_PRIVATE)
            .getString(WRAPPED_KEY, null)
    }

    private companion object {
        const val OLD_DB_NAME = "lychee_vpn.db"
        const val OLD_ALIAS = "lychee_sqlcipher_wrap_key_v1"
        const val WRAPPED_KEY = "wrapped_sqlcipher_db_key_v1"
    }
}
