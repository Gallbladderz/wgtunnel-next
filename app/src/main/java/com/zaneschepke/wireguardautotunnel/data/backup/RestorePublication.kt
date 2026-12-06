package com.zaneschepke.wireguardautotunnel.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.VpnService
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.zaneschepke.wireguardautotunnel.data.geodata.syncDirectory
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

/** Publishes a prepared database before this process can open the Room singleton. */
internal class RestorePublication(private val database: File) {
    private val directory = requireNotNull(database.parentFile)
    private val pending = File(directory, "wgtunnel-restore.pending")
    private val installing = File(directory, "wgtunnel-restore.installing")

    fun queue(candidate: File, beforeSync: () -> Unit = {}, restart: () -> Nothing): Nothing {
        check(!pending.exists() && !installing.exists())
        Files.move(candidate.toPath(), pending.toPath(), ATOMIC_MOVE)
        try {
            beforeSync()
            syncDirectory(directory.toPath())
        } catch (error: Exception) {
            // The handoff is already visible. Resolve it at startup instead of reporting failure.
            Log.e(TAG, "Unable to sync queued restore", error)
        } finally {
            restart()
        }
    }

    fun complete(
        systemVpnProtected: () -> Boolean,
        fault: (RestorePublicationPoint) -> Unit = {},
    ): RestoreResult? {
        if (!pending.exists() && !installing.exists()) return null
        var result: RestoreResult = RestoreResult.Failed
        try {
            result = when {
                installing.exists() -> RestoreResult.CompletionUncertain
                systemVpnProtected() -> RestoreResult.ProtectionActive
                else -> {
                    // This marker also covers a process death between rename and directory fsync.
                    check(installing.createNewFile())
                    syncDirectory(directory.toPath())
                    checkpointPreviousDatabase(fault)
                    fault(RestorePublicationPoint.BeforeReplacement)
                    Files.move(pending.toPath(), database.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
                    result = RestoreResult.CompletionUncertain
                    fault(RestorePublicationPoint.AfterReplacement)
                    fault(RestorePublicationPoint.DirectorySync)
                    syncDirectory(directory.toPath())
                    RestoreResult.Success
                }
            }
        } catch (error: Exception) {
            Log.e(TAG, "Restore publication failed", error)
        }
        try {
            fault(RestorePublicationPoint.Cleanup)
            // Persist removal of the queued candidate before removing the interruption marker.
            Files.deleteIfExists(pending.toPath())
            syncDirectory(directory.toPath())
            Files.deleteIfExists(installing.toPath())
            syncDirectory(directory.toPath())
        } catch (error: Exception) {
            Log.e(TAG, "Restore publication cleanup failed", error)
            return RestoreResult.CompletionUncertain
        }
        Log.i(TAG, "Restore completed with ${result::class.simpleName}")
        return result
    }

    private fun checkpointPreviousDatabase(fault: (RestorePublicationPoint) -> Unit) {
        if (!database.exists()) return
        SQLiteDatabase.openDatabase(
            database.path, null, SQLiteDatabase.OPEN_READWRITE,
        ) { /* Keep the original file if SQLite reports corruption. */ }.use { previous ->
            fault(RestorePublicationPoint.Checkpoint)
            previous.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use {
                check(it.moveToFirst() && it.getInt(0) == 0 && it.getInt(1) == it.getInt(2))
            }
        }
        fault(RestorePublicationPoint.AfterClose)
        RandomAccessFile(database, "rw").use { it.fd.sync() }
        fault(RestorePublicationPoint.SidecarCleanup)
        for (suffix in listOf("-wal", "-journal", "-shm")) {
            val sidecar = File(database.path + suffix)
            check(suffix == "-shm" || sidecar.length() == 0L)
            Files.deleteIfExists(sidecar.toPath())
        }
        syncDirectory(directory.toPath())
    }

    private companion object {
        const val TAG = "RestorePublication"
    }
}

internal enum class RestorePublicationPoint {
    Checkpoint,
    AfterClose,
    SidecarCleanup,
    BeforeReplacement,
    AfterReplacement,
    DirectorySync,
    Cleanup,
}

// These framework queries use the calling UID (including while the VPN service is idle).
internal fun isSystemVpnProtected(context: Context): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        return Settings.Secure.getString(context.contentResolver, "always_on_vpn_app") == context.packageName
    }
    val vpn = VpnService()
    return vpn.isAlwaysOn || vpn.isLockdownEnabled
}
