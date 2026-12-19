package io.github.all2next.vpn.core.database

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import io.github.all2next.vpn.shared.model.protocol.NodeSpecCodec
import io.github.all2next.vpn.shared.model.protocol.ProtocolInput
import androidx.sqlite.db.SupportSQLiteDatabase
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory
import java.io.File

@Database(
    entities = [
        NodeEntity::class,
        NodeGroupEntity::class,
        NodeGroupMemberEntity::class,
        HomeNodeTestResultsEntity::class
    ],
    version = 21,
    exportSchema = false
)
@TypeConverters(NodeTypeConverter::class)
internal abstract class AppDatabase : RoomDatabase() {
    abstract fun nodeDao(): NodeDao
    
    companion object {
        private const val TAG = "AppDatabase"
        private const val DB_NAME = "vpn.db"
        private val DB_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

        internal val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE home_node_test_results ADD COLUMN linkLossPercent REAL DEFAULT NULL")
                db.execSQL("ALTER TABLE home_node_test_results ADD COLUMN jitterMs INTEGER DEFAULT NULL")
                db.execSQL("ALTER TABLE home_node_test_results ADD COLUMN bandwidthLowerBound INTEGER NOT NULL DEFAULT 0")
            }
        }

        internal val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 旧缓存无法区分名称、远程和本地来源。由节点观察器统一重新分类。
                db.execSQL("UPDATE nodes SET country = NULL, countryName = NULL")
            }
        }

        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `blocked_subscription_nodes` (
                        `sourceId` TEXT NOT NULL,
                        `nodeId` TEXT NOT NULL,
                        PRIMARY KEY(`sourceId`, `nodeId`)
                    )
                    """.trimIndent()
                )
            }
        }

        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `blocked_subscription_nodes`")
            }
        }

        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `home_node_test_results` ADD COLUMN `lastTestStage` TEXT DEFAULT NULL"
                )
            }
        }

        internal val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE nodes ADD COLUMN nodeSpecJson TEXT")
                // Page by rowid to bound memory and avoid modifying an open cursor.
                var after = Long.MIN_VALUE
                while (true) {
                    val rows = db.query("SELECT rowid, rawLink FROM nodes WHERE rowid > ? ORDER BY rowid LIMIT 128", arrayOf(after)).use { cursor ->
                        buildList {
                            while (cursor.moveToNext()) add(cursor.getLong(0) to cursor.getString(1))
                        }
                    }
                    if (rows.isEmpty()) break
                    rows.forEach { (row, link) ->
                        after = row
                        val json = try {
                            NodeSpecCodec.encode(ProtocolInput.uri(link).normalize())
                        } catch (_: Exception) {
                            // Preserve malformed legacy records for editing and export.
                            return@forEach
                        }
                        db.execSQL("UPDATE nodes SET nodeSpecJson = ? WHERE rowid = ?", arrayOf<Any>(json, row))
                    }
                }
            }
        }

        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `home_node_test_results` ADD COLUMN `packetLossPercent` REAL DEFAULT NULL")
            }
        }

        @Volatile
        private var sqlCipherLibLoaded = false

        @Volatile
        private var INSTANCE: AppDatabase? = null
        
        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE?.let { return it }
                val appContext = context.applicationContext
                ensureSqlCipherLoaded()
                val instance = buildEncryptedDatabase(appContext)
                try {
                    // Force open once to validate passphrase/file format, but do not close it here.
                    instance.openHelper.writableDatabase
                } catch (error: Throwable) {
                    Log.e(TAG, "Failed to open encrypted database; local data was preserved.", error)
                    runCatching { instance.close() }
                    throw IllegalStateException(
                        "Unable to open encrypted database; local data was preserved.",
                        error
                    )
                }
                INSTANCE = instance
                instance
            }
        }

        /** 注销账户时关闭并删除本地加密数据库。 */
        fun clearAndClose(context: Context) {
            synchronized(this) {
                runCatching { INSTANCE?.close() }
                INSTANCE = null
                deleteDatabaseFiles(context.applicationContext)
            }
        }

        private fun buildEncryptedDatabase(context: Context): AppDatabase {
            val passphrase = DatabasePassphraseManager.getOrCreatePassphrase(
                context,
                encryptedDatabaseExists = context.getDatabasePath(DB_NAME).exists()
            )
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                DB_NAME
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21)
                .build()
        }

        private fun ensureSqlCipherLoaded() {
            if (sqlCipherLibLoaded) return
            synchronized(this) {
                if (sqlCipherLibLoaded) return
                System.loadLibrary("sqlcipher")
                sqlCipherLibLoaded = true
            }
        }

        private fun deleteIfExists(file: File) {
            if (file.exists() && !file.delete()) {
                Log.w(TAG, "Failed to delete database sidecar: ${file.absolutePath}")
            }
        }

        private fun deleteDatabaseFiles(context: Context) {
            val dbFile = context.getDatabasePath(DB_NAME)
            context.deleteDatabase(DB_NAME)
            val parent = dbFile.parentFile ?: return
            DB_SIDECAR_SUFFIXES.forEach { suffix ->
                deleteIfExists(File(parent, "$DB_NAME$suffix"))
            }
        }
    }
}
