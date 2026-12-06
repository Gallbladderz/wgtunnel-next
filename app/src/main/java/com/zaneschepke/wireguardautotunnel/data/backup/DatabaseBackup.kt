package com.zaneschepke.wireguardautotunnel.data.backup

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.OpenableColumns
import androidx.room.RoomDatabase
import com.wgtunnel.backend.Backend
import com.zaneschepke.wireguardautotunnel.BuildConfig
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.core.orchestration.AutoTunnelCoordinator
import com.zaneschepke.wireguardautotunnel.core.orchestration.TunnelCoordinator
import com.zaneschepke.wireguardautotunnel.core.orchestration.AppBoostrapCoordinator
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.domain.enums.TunnelMode
import com.zaneschepke.wireguardautotunnel.domain.repository.GeneralSettingRepository
import com.zaneschepke.wireguardautotunnel.util.FileUtils
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.io.RandomAccessFile
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import timber.log.Timber

sealed interface BackupWriteResult {
    data object Success : BackupWriteResult

    data class SavedToDownloads(val fileName: String) : BackupWriteResult

    data object Failed : BackupWriteResult
}

sealed interface RestoreResult {
    data object Success : RestoreResult

    data object WrongPassword : RestoreResult

    data object InvalidFile : RestoreResult

    data object NewerVersion : RestoreResult

    data object Failed : RestoreResult

    data object ProtectionActive : RestoreResult

    data object CompletionUncertain : RestoreResult
}

internal enum class RestorePreparationPoint {
    ReadArchive,
    StageWrite,
    StageSync,
    BeforeHandoff,
    AfterHandoff,
    Cleanup,
}

class DatabaseBackup(
    private val context: Context,
    private val database: AppDatabase,
    private val tunnelCoordinator: TunnelCoordinator,
    private val autoTunnelCoordinator: AutoTunnelCoordinator,
    private val backend: Backend,
    private val fileUtils: FileUtils,
    private val ioDispatcher: CoroutineDispatcher,
    private val datAssets: DatAssetManager,
    private val settings: GeneralSettingRepository,
    private val bootstrap: AppBoostrapCoordinator,
    private val candidateDatabase: (String) -> RoomDatabase,
) {
    private val restoreMutex = Mutex()

    fun newBackupFileName(): String {
        val stamp = SimpleDateFormat("yyyy-MM-dd-HH-mm-ss", Locale.US).format(Date())
        return "wgtunnel-backup-$stamp.zip"
    }

    suspend fun backupTo(uri: Uri?, password: String?): BackupWriteResult =
        withContext(ioDispatcher) {
            val snapshot = runCatching {
                snapshotDatabase()
            }
                .getOrElse {
                    Timber.e(it, "Backup snapshot failed")
                    return@withContext BackupWriteResult.Failed
                }
            try {
                val bytes = snapshot.readBytes()
                val version =
                    BackupArchive.sqliteUserVersion(bytes)
                        ?: return@withContext BackupWriteResult.Failed
                val manifest =
                    BackupManifest(
                        platform = BackupArchive.PLATFORM_ANDROID,
                        schemaVersion = version,
                        appVersionName = BuildConfig.VERSION_NAME,
                        encrypted = !password.isNullOrBlank(),
                    )
                if (uri != null) {
                    val stream =
                        context.contentResolver.openOutputStream(uri)
                            ?: return@withContext BackupWriteResult.Failed
                    stream.use { BackupArchive.write(it, bytes, manifest, password) }
                    BackupWriteResult.Success
                } else {
                    val name = newBackupFileName()
                    val file = File(context.cacheDir, name)
                    file.outputStream().use { BackupArchive.write(it, bytes, manifest, password) }
                    val exported =
                        fileUtils.exportFile(file, uri = null, FileUtils.ZIP_FILE_MIME_TYPE)
                    file.delete()
                    if (exported.isSuccess) BackupWriteResult.SavedToDownloads(name)
                    else BackupWriteResult.Failed
                }
            } catch (error: Exception) {
                Timber.e(error, "Backup write failed")
                BackupWriteResult.Failed
            } finally {
                snapshot.delete()
                File(snapshot.path + "-wal").delete()
                File(snapshot.path + "-shm").delete()
            }
        }

    internal suspend fun restore(
        uri: Uri,
        password: String?,
        restart: () -> Nothing,
        fault: (RestorePreparationPoint) -> Unit = {},
    ): RestoreResult =
        withContext(ioDispatcher) {
            restoreMutex.withLock {
                try {
                    fault(RestorePreparationPoint.ReadArchive)
                    val bytes = readLimited(uri) ?: return@withLock RestoreResult.InvalidFile
                    when (val decoded = BackupArchive.read(bytes, displayName(uri), password, AppDatabase.SCHEMA_VERSION)) {
                        is DecodedBackup.Ok -> prepareRestore(decoded.database, restart, fault)
                        DecodedBackup.WrongPassword -> RestoreResult.WrongPassword
                        DecodedBackup.NewerVersion,
                        DecodedBackup.WrongPlatform -> RestoreResult.NewerVersion
                        DecodedBackup.Invalid -> RestoreResult.InvalidFile
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Timber.e(error, "Restore preparation or handoff failed")
                    RestoreResult.Failed
                }
            }
        }

    /**
     * Copies the open database without closing it. A transaction on the live connection blocks
     * writers while the files are copied. `wal_checkpoint` inside that transaction is a no-op, so
     * the copy is checkpointed on its own connection.
     */
    private fun snapshotDatabase(): File {
        val dbFile = context.getDatabasePath(context.getString(R.string.db_name))
        val sqlite = database.openHelper.writableDatabase
        val snapshot = File.createTempFile("wgtunnel-backup-", ".sqlite3", context.cacheDir)
        runCatching { sqlite.query("PRAGMA wal_checkpoint(FULL)").use { it.moveToFirst() } }
        sqlite.beginTransaction()
        try {
            dbFile.copyTo(snapshot, overwrite = true)
            copySidecar(dbFile, snapshot, "-wal")
            copySidecar(dbFile, snapshot, "-shm")
            sqlite.setTransactionSuccessful()
        } finally {
            sqlite.endTransaction()
        }
        foldWal(snapshot)
        return snapshot
    }

    private suspend fun prepareRestore(
        databaseBytes: ByteArray,
        restart: () -> Nothing,
        fault: (RestorePreparationPoint) -> Unit,
    ): RestoreResult {
        val dbFile = context.getDatabasePath(context.getString(R.string.db_name))
        val directory = requireNotNull(dbFile.parentFile)
        check(directory.usableSpace >= databaseBytes.size.toLong() * 3)
        val staged = File.createTempFile("wgtunnel-restore-", ".sqlite3", directory)
        var failure: Exception? = null
        try {
            staged.outputStream().use { output ->
                fault(RestorePreparationPoint.StageWrite)
                output.write(databaseBytes)
                fault(RestorePreparationPoint.StageSync)
                output.fd.sync()
            }
            SQLiteDatabase.openDatabase(staged.path, null, SQLiteDatabase.OPEN_READWRITE).use { candidate ->
                candidate.rawQuery("PRAGMA integrity_check", null).use {
                    check(it.moveToFirst() && it.getString(0) == "ok" && !it.moveToNext())
                }
                candidate.rawQuery("PRAGMA foreign_key_check", null).use { check(!it.moveToFirst()) }
                // Force Room to validate the actual schema even when the archive has a matching hash.
                candidate.execSQL("DROP TABLE IF EXISTS room_master_table")
            }
            val candidate = candidateDatabase(staged.name)
            try {
                candidate.openHelper.writableDatabase.query("PRAGMA foreign_key_check").use {
                    check(!it.moveToFirst())
                }
            } finally {
                candidate.close()
            }
            cleanStagingSidecars(staged, requireEmpty = true)
            RandomAccessFile(staged, "rw").use { it.fd.sync() }
            bootstrap.isReady.first { it }
            return tunnelCoordinator.exclusively {
                datAssets.coordinateRestore {
                    autoTunnelCoordinator.exclusivelyForRestore {
                        if (settings.getGeneralSettings().tunnelMode == TunnelMode.LOCK_DOWN ||
                            backend.status.value.killSwitch.enabled ||
                            backend.status.value.activeTunnels.isNotEmpty() ||
                            autoTunnelCoordinator.isEnabled() || autoTunnelCoordinator.isRunning() ||
                            isSystemVpnProtected(context)
                        ) {
                            RestoreResult.ProtectionActive
                        } else {
                            fault(RestorePreparationPoint.BeforeHandoff)
                            currentCoroutineContext().ensureActive()
                            withContext(NonCancellable) {
                                RestorePublication(dbFile).queue(
                                    staged,
                                    beforeSync = { fault(RestorePreparationPoint.AfterHandoff) },
                                    restart = restart,
                                )
                            }
                        }
                    }
                }
            }
        } catch (error: Exception) {
            failure = error
            throw error
        } finally {
            try {
                cleanStaging(staged)
                fault(RestorePreparationPoint.Cleanup)
            } catch (cleanup: Exception) {
                if (failure == null) throw cleanup
                failure.addSuppressed(cleanup)
            }
        }
    }

    private fun cleanStaging(staged: File) {
        try {
            cleanStagingSidecars(staged, requireEmpty = false)
        } finally {
            Files.deleteIfExists(staged.toPath())
        }
    }

    private fun cleanStagingSidecars(staged: File, requireEmpty: Boolean) {
        var failure: Exception? = null
        for (suffix in listOf("-wal", "-shm", "-journal", ".lck")) {
            val sidecar = File(staged.path + suffix)
            try {
                check(!requireEmpty || suffix !in listOf("-wal", "-journal") || sidecar.length() == 0L)
                Files.deleteIfExists(sidecar.toPath())
            } catch (error: Exception) {
                if (failure == null) failure = error else failure.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }

    private fun displayName(uri: Uri): String? {
        val cursor =
            context.contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME),
                null,
                null,
                null,
            ) ?: return null
        cursor.use {
            if (!it.moveToFirst()) return null
            val index = it.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (index < 0) return null
            return it.getString(index)
        }
    }

    private suspend fun readLimited(uri: Uri): ByteArray? {
        val input = context.contentResolver.openInputStream(uri) ?: return null
        return input.use { stream ->
            val out = ByteArrayOutputStream()
            val chunk = ByteArray(DEFAULT_BUFFER_SIZE)
            var total = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(chunk)
                if (read < 0) break
                total += read
                if (total > MAX_BACKUP_BYTES) return null
                out.write(chunk, 0, read)
            }
            out.toByteArray()
        }
    }

    private fun foldWal(snapshot: File) {
        val wal = File(snapshot.path + "-wal")
        val shm = File(snapshot.path + "-shm")
        if (!wal.exists() || wal.length() == 0L) {
            wal.delete()
            shm.delete()
            return
        }
        SQLiteDatabase.openDatabase(snapshot.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
            .use { copy ->
                copy.rawQuery("PRAGMA wal_checkpoint(FULL)", null).use { it.moveToFirst() }
            }
        wal.delete()
        shm.delete()
    }

    private fun copySidecar(dbFile: File, snapshot: File, suffix: String) {
        val source = File(dbFile.path + suffix)
        if (source.exists()) source.copyTo(File(snapshot.path + suffix), overwrite = true)
    }

    private companion object {
        const val MAX_BACKUP_BYTES = 64 * 1024 * 1024
    }
}
