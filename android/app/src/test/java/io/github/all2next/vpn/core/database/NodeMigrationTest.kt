package io.github.all2next.vpn.core.database

import android.app.Application
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import io.github.all2next.vpn.shared.model.protocol.NodeSpecCodec
import io.github.all2next.vpn.shared.model.protocol.ProtocolOptions
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], manifest = Config.NONE, application = Application::class)
class NodeMigrationTest {
    @Test fun preservesRowsAcrossPageBoundaryAndLeavesMalformedRowsEditable() {
        val config = SupportSQLiteOpenHelper.Configuration.builder(RuntimeEnvironment.getApplication())
            .callback(object : SupportSQLiteOpenHelper.Callback(18) {
                override fun onCreate(db: SupportSQLiteDatabase) {
                    db.execSQL("CREATE TABLE nodes(id TEXT PRIMARY KEY, rawLink TEXT NOT NULL, latency INTEGER, subscriptionSourceId TEXT)")
                    db.execSQL("CREATE TABLE members(nodeId TEXT, groupId TEXT)")
                    db.execSQL("INSERT INTO members VALUES ('129','local')")
                    repeat(130) {
                        val raw = if (it == 3) "broken" else "anytls://test@edge.example:443?idle_session_timeout=30"
                        db.execSQL("INSERT INTO nodes VALUES (?, ?, 123, 'source')", arrayOf(it.toString(), raw))
                    }
                }
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = error("unexpected")
            }).build()
        FrameworkSQLiteOpenHelperFactory().create(config).use { helper ->
            val db = helper.writableDatabase
            AppDatabase.MIGRATION_18_19.migrate(db)
            db.execSQL("ALTER TABLE nodes ADD COLUMN country TEXT")
            db.execSQL("ALTER TABLE nodes ADD COLUMN countryName TEXT")
            db.execSQL("UPDATE nodes SET country='HK', countryName='香港'")
            AppDatabase.MIGRATION_19_20.migrate(db)
            db.query("SELECT count(*) FROM nodes WHERE country IS NULL AND countryName IS NULL").use {
                assertTrue(it.moveToFirst())
                assertEquals(130, it.getInt(0))
            }
            db.query("SELECT count(*),count(nodeSpecJson) FROM nodes").use {
                assertTrue(it.moveToFirst())
                assertEquals(130, it.getInt(0))
                assertEquals(129, it.getInt(1))
            }
            db.query("SELECT rawLink FROM nodes WHERE id='3'").use {
                assertTrue(it.moveToFirst())
                assertEquals("broken", it.getString(0))
            }
            db.query("SELECT id,latency,subscriptionSourceId,nodeSpecJson FROM nodes JOIN members ON nodeId=id WHERE groupId='local'").use {
                assertTrue(it.moveToFirst())
                assertEquals("129", it.getString(0))
                assertEquals(123, it.getInt(1))
                assertEquals("source", it.getString(2))
                val protocol = NodeSpecCodec.decode(it.getString(3)).protocol as ProtocolOptions.AnyTls
                assertEquals("30s", protocol.timeout!!.config())
            }
        }
    }
}
