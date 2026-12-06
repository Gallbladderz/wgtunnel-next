package com.zaneschepke.wireguardautotunnel

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wgtunnel.backend.Backend
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import com.zaneschepke.wireguardautotunnel.data.backup.BackupWriteResult
import com.zaneschepke.wireguardautotunnel.data.backup.DatabaseBackup
import com.zaneschepke.wireguardautotunnel.data.backup.RestorePreparationPoint
import com.zaneschepke.wireguardautotunnel.data.backup.RestoreResult
import com.zaneschepke.wireguardautotunnel.domain.repository.AutoTunnelSettingsRepository
import com.zaneschepke.wireguardautotunnel.domain.repository.GeneralSettingRepository
import java.io.File
import java.io.IOException
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class DatabaseBackupAndroidTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val koin get() = GlobalContext.get()
    private val backup get() = koin.get<DatabaseBackup>()

    @Test
    fun preparationFailuresAndCancellationKeepTheLiveRoomAndProtectionState() = runBlocking {
        requireLab()
        val initialFiles = stagingFiles()
        val initialStatus = koin.get<Backend>().status.value
        val general = koin.get<GeneralSettingRepository>()
        val auto = koin.get<AutoTunnelSettingsRepository>()
        val previousSettings = general.getGeneralSettings()
        val previousAutoTunnel = auto.getAutoTunnelSettings()
        val archive = File.createTempFile("restore-test-", ".zip", context.filesDir)
        val uri = DatAssetManagerAndroidTest.uri(context, archive)
        try {
            assertEquals(BackupWriteResult.Success, backup.backupTo(uri, null))
            for (point in listOf(
                RestorePreparationPoint.ReadArchive,
                RestorePreparationPoint.StageWrite,
                RestorePreparationPoint.StageSync,
                RestorePreparationPoint.BeforeHandoff,
            )) {
                val result = backup.restore(uri, null, restart = ::unexpectedRestart) {
                    if (it == point) throw IOException("Injected at $it")
                }
                assertEquals(point.name, RestoreResult.Failed, result)
                assertEquals(initialFiles, stagingFiles())
            }
            val cancelled = launch {
                backup.restore(uri, null, restart = ::unexpectedRestart) {
                    if (it == RestorePreparationPoint.BeforeHandoff) cancel()
                }
            }
            cancelled.join()
            assertTrue(cancelled.isCancelled)
            assertEquals(initialFiles, stagingFiles())
            archive.writeText("corrupted archive")
            assertEquals(RestoreResult.InvalidFile, backup.restore(uri, null, ::unexpectedRestart))
            assertEquals(previousAutoTunnel, auto.getAutoTunnelSettings())
            assertEquals(initialStatus, koin.get<Backend>().status.value)
            assertTrue(koin.get<AppDatabase>().isOpen)
            assertEquals(previousSettings, general.getGeneralSettings())
        } finally {
            check(archive.delete())
        }
    }

    @Test
    fun refusesRestoreWithAutoTunnelConfiguredAndChecksEncryptedPasswords() = runBlocking {
        requireLab()
        val archive = File.createTempFile("restore-encrypted-test-", ".zip", context.filesDir)
        val uri = DatAssetManagerAndroidTest.uri(context, archive)
        val auto = koin.get<AutoTunnelSettingsRepository>()
        val previous = auto.getAutoTunnelSettings()
        val status = koin.get<Backend>().status.value
        val initialFiles = stagingFiles()
        try {
            val password = "instrumentation-fixture"
            assertEquals(BackupWriteResult.Success, backup.backupTo(uri, password))
            assertEquals(RestoreResult.WrongPassword, backup.restore(uri, "invalid", ::unexpectedRestart))
            auto.updateAutoTunnelEnabled(true)
            assertEquals(RestoreResult.ProtectionActive, backup.restore(uri, password, ::unexpectedRestart))
            assertTrue(auto.getAutoTunnelSettings().isAutoTunnelEnabled)
            assertTrue(koin.get<AppDatabase>().isOpen)
            assertEquals(status, koin.get<Backend>().status.value)
            assertEquals(initialFiles, stagingFiles())
        } finally {
            auto.updateAutoTunnelEnabled(previous.isAutoTunnelEnabled)
            check(archive.delete())
        }
    }

    private fun stagingFiles(): Set<String> =
        context.getDatabasePath(context.getString(R.string.db_name)).parentFile!!
            .list().orEmpty().filter { it.startsWith("wgtunnel-restore") }.toSet()

    private fun unexpectedRestart(): Nothing = throw AssertionError("Unexpected restore restart")

    private fun requireLab() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("backupFaultLab") == "1")
    }
}
