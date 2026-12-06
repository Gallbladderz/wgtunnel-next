package com.zaneschepke.wireguardautotunnel

import android.database.sqlite.SQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zaneschepke.wireguardautotunnel.data.backup.RestorePublication
import com.zaneschepke.wireguardautotunnel.data.backup.RestorePublicationPoint
import com.zaneschepke.wireguardautotunnel.data.backup.RestoreResult
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RestorePublicationAndroidTest {
    @Test
    fun failureBeforeReplacementPreservesCommittedRows() {
        for (point in listOf(
            RestorePublicationPoint.Checkpoint,
            RestorePublicationPoint.AfterClose,
            RestorePublicationPoint.SidecarCleanup,
            RestorePublicationPoint.BeforeReplacement,
        )) {
            exercise(point, RestoreResult.Failed, "old")
        }
    }

    @Test
    fun failureAfterReplacementReportsUncertainAndKeepsNewDatabase() {
        exercise(RestorePublicationPoint.AfterReplacement, RestoreResult.CompletionUncertain, "new")
        exercise(RestorePublicationPoint.DirectorySync, RestoreResult.CompletionUncertain, "new")
    }

    @Test
    fun protectedSystemVpnRejectsQueuedRestore() {
        exercise(null, RestoreResult.ProtectionActive, "old", systemVpnProtected = true)
    }

    @Test
    fun repeatedRestoreLeavesNoStagingFiles() {
        inDatabaseDirectory { database ->
            repeat(3) { attempt ->
                val value = "new-$attempt"
                queue(database, value)
                assertEquals(RestoreResult.Success, RestorePublication(database).complete({ false }))
                assertEquals(value, readDatabase(database))
                assertClean(database)
            }
        }
    }

    @Test
    fun cancellationAfterHandoffStillRequestsRestart() {
        inDatabaseDirectory { database ->
            queue(database, "new") { throw CancellationException("Caller was cancelled") }
            assertEquals("old", readDatabase(database))
            assertEquals(RestoreResult.Success, RestorePublication(database).complete({ false }))
            assertEquals("new", readDatabase(database))
            assertClean(database)
        }
    }

    @Test
    fun interruptedCleanupNeverReplaysTheReplacement() {
        inDatabaseDirectory { database ->
            queue(database, "new")
            val publication = RestorePublication(database)
            val first = publication.complete({ false }) { point ->
                if (point == RestorePublicationPoint.Cleanup) throw IOException("Injected cleanup failure")
            }
            assertEquals(RestoreResult.CompletionUncertain, first)
            assertEquals("new", readDatabase(database))
            assertEquals(RestoreResult.CompletionUncertain, publication.complete({ false }))
            assertClean(database)
        }
    }

    private fun exercise(
        point: RestorePublicationPoint?,
        expected: RestoreResult,
        value: String,
        systemVpnProtected: Boolean = false,
    ) = inDatabaseDirectory { database ->
        queue(database, "new")
        val result = RestorePublication(database).complete({ systemVpnProtected }) {
            if (it == point) throw IOException("Injected at $it")
        }
        assertEquals(point?.name, expected, result)
        assertEquals(value, readDatabase(database))
        assertClean(database)
        assertNull(RestorePublication(database).complete({ false }))
    }

    private fun queue(database: File, value: String, beforeSync: () -> Unit = {}) {
        val candidate = File(database.parentFile, "fixture.sqlite3")
        writeDatabase(candidate, value)
        try {
            RestorePublication(database).queue(candidate, beforeSync) { throw RestartRequested }
        } catch (_: RestartRequested) {
            // Replace process exit with a signal. All SQLite handles are already closed.
        }
    }

    private fun inDatabaseDirectory(block: (File) -> Unit) {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val directory = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "restore-test-").toFile()
        try {
            val database = File(directory, "live.sqlite3")
            writeDatabase(database, "old")
            block(database)
        } finally {
            check(directory.deleteRecursively())
        }
    }

    private fun writeDatabase(file: File, value: String) {
        SQLiteDatabase.openOrCreateDatabase(file, null).use {
            it.rawQuery("PRAGMA journal_mode=DELETE", null).use { mode ->
                check(mode.moveToFirst() && mode.getString(0) == "delete")
            }
            it.execSQL("CREATE TABLE payload (name TEXT NOT NULL)")
            it.execSQL("INSERT INTO payload VALUES (?)", arrayOf(value))
        }
    }

    private fun readDatabase(file: File): String =
        SQLiteDatabase.openDatabase(file.path, null, SQLiteDatabase.OPEN_READONLY).use { sqlite ->
            sqlite.rawQuery("PRAGMA integrity_check", null).use {
                check(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext())
            }
            sqlite.rawQuery("SELECT name FROM payload", null).use {
                check(it.moveToFirst())
                it.getString(0)
            }
        }

    private fun assertClean(database: File) {
        assertEquals(emptyList<String>(), database.parentFile!!.list()!!.filter {
            it.startsWith("wgtunnel-restore") || it.startsWith("fixture.sqlite3")
        })
    }

    private object RestartRequested : Error()
}
