package com.zaneschepke.wireguardautotunnel

import androidx.room.testing.MigrationTestHelper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import java.io.IOException
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MigrationTest {
    private val dbName = "migration-test"

    @get:Rule
    val helper: MigrationTestHelper =
        MigrationTestHelper(InstrumentationRegistry.getInstrumentation(), AppDatabase::class.java)

    @Test
    @Throws(IOException::class)
    fun migrate6To7() {
        helper.createDatabase(dbName, 6).apply {
            // Database has schema version 1. Insert some data using SQL queries.
            // You can't use DAO classes because they expect the latest schema.
            // Prepare for the next version.
            close()
        }

        // Re-open the database with version 2 and provide
        // MIGRATION_1_2 as the migration process.
        helper.runMigrationsAndValidate(dbName, 7, true)
        // MigrationTestHelper automatically verifies the schema changes,
        // but you need to validate that the data was migrated properly.
    }

    @Test
    fun migrate44To45PreservesTunnelRowsAndStartsDisabled() {
        val name = "routing-migration-44"
        val wg = "[Interface]\nPrivateKey = wg-test-fixture\n[Peer]\nPublicKey = wg-peer-fixture"
        val awg = "[Interface]\nPrivateKey = awg-test-fixture\nJc = 5\n[Peer]\nPublicKey = awg-peer-fixture"
        helper.createDatabase(name, 44).use {
            it.execSQL("INSERT INTO general_settings (id, is_restore_on_boot_enabled) VALUES (19, 1)")
            it.execSQL("INSERT INTO tunnel_config (id, name, quick_config, group_id) VALUES (41, 'WG', ?, 7)", arrayOf(wg))
            it.execSQL(
                "INSERT INTO tunnel_config (id, name, quick_config, group_id, entry_tunnel_id) VALUES (42, 'AWG', ?, 7, 41)",
                arrayOf(awg),
            )
        }
        helper.runMigrationsAndValidate(name, 45, true).use { db ->
            db.query("SELECT id, quick_config, group_id, entry_tunnel_id FROM tunnel_config ORDER BY id").use {
                org.junit.Assert.assertTrue(it.moveToNext())
                org.junit.Assert.assertEquals(41, it.getInt(0))
                org.junit.Assert.assertEquals(wg, it.getString(1))
                org.junit.Assert.assertEquals(7, it.getInt(2))
                org.junit.Assert.assertTrue(it.moveToNext())
                org.junit.Assert.assertEquals(42, it.getInt(0))
                org.junit.Assert.assertEquals(awg, it.getString(1))
                org.junit.Assert.assertEquals(41, it.getInt(3))
                org.junit.Assert.assertFalse(it.moveToNext())
            }
            db.query("SELECT is_restore_on_boot_enabled FROM general_settings WHERE id = 19").use {
                org.junit.Assert.assertTrue(it.moveToFirst())
                org.junit.Assert.assertEquals(1, it.getInt(0))
            }
            db.query("SELECT COUNT(*) FROM tunnel_routing").use {
                org.junit.Assert.assertTrue(it.moveToFirst())
                org.junit.Assert.assertEquals(0, it.getInt(0))
            }
        }
    }
}
