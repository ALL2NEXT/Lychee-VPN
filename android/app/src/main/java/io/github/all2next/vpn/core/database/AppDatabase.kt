package io.github.all2next.vpn.core.database

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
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
    version = 17,
    exportSchema = false
)
@TypeConverters(NodeTypeConverter::class)
internal abstract class AppDatabase : RoomDatabase() {
    abstract fun nodeDao(): NodeDao
    
    companion object {
        private const val TAG = "AppDatabase"
        private const val DB_NAME = "vpn.db"
        private val DB_NAMES = listOf(DB_NAME, "lychee_vpn.db", "firefly_vpn.db")
        private val DB_SIDECAR_SUFFIXES = listOf("-wal", "-shm", "-journal")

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
                DB_NAMES.forEach { deleteDatabaseFiles(context.applicationContext, it) }
            }
        }

        private fun buildEncryptedDatabase(context: Context): AppDatabase {
            val existingNames = DB_NAMES.filter { context.getDatabasePath(it).exists() }
            check(existingNames.size <= 1) {
                "Multiple encrypted databases exist; local data was preserved."
            }
            val existingName = existingNames.singleOrNull()
            // 原地打开已安装版本的数据库及其 WAL，避免覆盖升级时重新创建空库。
            val databaseName = existingName ?: DB_NAME
            val hasSidecar = existingName == null && DB_NAMES.any { name ->
                DB_SIDECAR_SUFFIXES.any { suffix -> context.getDatabasePath(name + suffix).exists() }
            }
            check(!hasSidecar) { "Database sidecars exist without their database; local data was preserved." }
            val passphrase = DatabasePassphraseManager.getOrCreatePassphrase(
                context,
                encryptedDatabaseExists = existingName != null
            )
            val factory = SupportOpenHelperFactory(passphrase)
            return Room.databaseBuilder(
                context,
                AppDatabase::class.java,
                databaseName
            )
                .openHelperFactory(factory)
                .addMigrations(MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17)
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

        private fun deleteDatabaseFiles(context: Context, name: String) {
            context.deleteDatabase(name)
            DB_SIDECAR_SUFFIXES.forEach { suffix ->
                deleteIfExists(context.getDatabasePath(name + suffix))
            }
        }
    }
}
