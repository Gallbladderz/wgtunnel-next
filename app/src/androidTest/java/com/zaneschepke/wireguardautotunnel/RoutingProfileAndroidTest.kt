package com.zaneschepke.wireguardautotunnel

import android.content.Context
import android.content.ContextWrapper
import android.os.Debug
import android.os.SystemClock
import android.util.Log
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.wgtunnel.backend.GeoDatNative
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import com.zaneschepke.wireguardautotunnel.data.backup.BackupArchive
import com.zaneschepke.wireguardautotunnel.data.backup.BackupManifest
import com.zaneschepke.wireguardautotunnel.data.backup.DecodedBackup
import com.zaneschepke.wireguardautotunnel.data.entity.TunnelConfig
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatDownloader
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileError
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileException
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileImport
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingSelection
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingRuntimeState
import com.zaneschepke.wireguardautotunnel.data.repository.roomDatProfileReferences
import com.zaneschepke.wireguardautotunnel.domain.model.InverseMatchMode
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfileDraft
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.domain.model.UnknownDomainPolicy
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RoutingProfileAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun crudOrderAssociationsAndReopen() = runBlocking {
        val dbName = "routing-profiles-${UUID.randomUUID()}"
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val manager = manager(db)
        val repo = RoomRoutingProfileRepository(db, manager)
        var profile = repo.create("Personal")
        assertEquals(RoutingAction.VPN, profile.draft.defaultAction)
        assertEquals(UnknownDomainPolicy.VPN, profile.draft.unknownDomainPolicy)
        assertEquals(InverseMatchMode.XRAY, profile.draft.inverseMatchMode)
        val full = RoutingRule(RoutingRuleType.FULL, "BÜCHER.example", RoutingAction.BLOCK)
        val ip = RoutingRule(RoutingRuleType.CIDR, "192.0.2.0/24", RoutingAction.DIRECT)
        profile = repo.addRule(profile.id, profile.revision, full)
        profile = repo.addRule(profile.id, profile.revision, ip)
        val stale = profile
        profile = repo.moveRule(profile.id, profile.revision, ip.id, 0)
        profile = repo.setRuleEnabled(profile.id, profile.revision, full.id, false)
        profile = repo.editRule(profile.id, profile.revision, ip.copy(value = "2001:db8::/32"))
        profile = repo.setUnknownDomainPolicy(profile.id, profile.revision, UnknownDomainPolicy.CONTINUE)
        profile = repo.setInverseMatchMode(profile.id, profile.revision, InverseMatchMode.V2FLY)
        profile = repo.setDefaultAction(profile.id, profile.revision, RoutingAction.BLOCK)
        profile = repo.rename(profile.id, profile.revision, "Renamed")
        assertEquals(RoutingProfileError.Conflict, profileError { repo.save(stale.draft) }.code)
        assertEquals(listOf(ip.id, full.id), repo.observeRules(profile.id).first()?.map { it.id })

        val copy = repo.duplicate(profile.id, profile.revision, "Work")
        assertNotEquals(profile.id, copy.id)
        assertEquals(profile.rules.map { it.value }, copy.rules.map { it.value })
        assertTrue(profile.rules.map { it.id }.intersect(copy.rules.map { it.id }.toSet()).isEmpty())

        val wg = TunnelConfig(id = 41, name = "WG", quickConfig = "[Interface]")
        val awg = TunnelConfig(id = 42, name = "AWG", quickConfig = "[Interface]\nJc = 4")
        db.tunnelConfigDoa().saveAll(listOf(wg, awg))
        assertEquals(RoutingProfileError.NotFound, profileError { repo.setEnabled(41, true) }.code)
        repo.assign(41, profile.id)
        repo.setEnabled(41, true)
        repo.assign(42, profile.id)
        assertEquals(listOf(41, 42), repo.usage(profile.id).map { it.tunnelId })
        repo.assign(42, copy.id)
        repo.setEnabled(42, true)
        repo.setEnabled(42, false)
        db.tunnelConfigDoa().saveAll(listOf(wg.copy(position = 5)))
        assertEquals(profile.id, repo.usage(profile.id).single().profileId)
        assertEquals(RoutingProfileError.InUse, profileError { repo.delete(copy.id, copy.revision) }.code)
        val exported = repo.exportProfile(profile.id)
        val imported = (repo.importProfile(exported) as RoutingProfileImport.Imported).profile
        assertEquals(profile.rules.map { it.value }, imported.rules.map { it.value })
        assertEquals(profile.rules.map { it.enabled }, imported.rules.map { it.enabled })
        assertEquals(emptyList<Any>(), repo.usage(imported.id))
        val smaller = repo.deleteRule(imported.id, imported.revision, imported.rules[0].id)
        repo.delete(smaller.id, smaller.revision)
        assertNull(repo.get(smaller.id))
        assertEquals(RoutingProfileError.Invalid, profileError {
            repo.importProfile(exported.decodeToString().replaceFirst("{", "{\"version\":1,").encodeToByteArray())
        }.code)
        db.close()

        Room.databaseBuilder(context, AppDatabase::class.java, dbName).build().useDatabase { reopened ->
            val persisted = RoomRoutingProfileRepository(reopened, manager(reopened))
            assertEquals(profile, persisted.get(profile.id))
            assertTrue(persisted.usage(profile.id).single().enabled)
            assertFalse(persisted.usage(copy.id).single().enabled)
            assertEquals(2, persisted.observeProfiles().first().size)
        }
    }

    @Test
    fun validatesAndKeepsWorkingRevision() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { db ->
            val manager = manager(db)
            val repo = RoomRoutingProfileRepository(db, manager)
            val saved = repo.create("Validation")
            for (bad in listOf(
                RoutingRule(RoutingRuleType.REGEXP, "(", RoutingAction.BLOCK),
                RoutingRule(RoutingRuleType.CIDR, "192.0.2.0/99", RoutingAction.VPN),
            )) {
                val error = profileError { repo.addRule(saved.id, saved.revision, bad) }
                assertEquals(RoutingProfileError.Invalid, error.code)
                assertEquals(bad.id, error.ruleId)
                assertEquals(0, error.ruleIndex)
            }
            val missing = siteRule(UUID.randomUUID().toString(), "MISSING")
            assertEquals(RoutingProfileError.MissingAsset, profileError {
                repo.addRule(saved.id, saved.revision, missing)
            }.code)
            val asset = asset(manager, "KNOWN")
            assertEquals(RoutingProfileError.IncompatibleAsset, profileError {
                repo.addRule(saved.id, saved.revision, missing.copy(type = RoutingRuleType.GEOIP, assetId = asset.id))
            }.code)
            val unknown = missing.copy(assetId = asset.id)
            assertEquals(RoutingProfileError.MissingCategory, profileError {
                repo.addRule(saved.id, saved.revision, unknown)
            }.code)
            assertEquals(saved, repo.get(saved.id))
            val disabled = repo.addRule(saved.id, saved.revision, unknown.copy(enabled = false))
            assertEquals(DatError.AssetInUse, datError { manager.deleteAsset(asset.id) })
            assertEquals(RoutingProfileError.MissingCategory, profileError {
                repo.setRuleEnabled(disabled.id, disabled.revision, unknown.id, true)
            }.code)
            val exported = repo.exportProfile(disabled.id)
            val empty = RoomRoutingProfileRepository(db, manager(db))
            assertTrue(empty.importProfile(exported) is RoutingProfileImport.Unresolved)
            assertEquals(RoutingProfileError.ResourceLimit, profileError {
                repo.save(RoutingProfileDraft("Too large", List(1025) {
                    RoutingRule(RoutingRuleType.IP, "192.0.2.1", RoutingAction.VPN)
                }))
            }.code)
        }
    }

    @Test
    fun profilePublicationWinsRace() = publicationRace(profileFirst = true)

    @Test
    fun datPublicationWinsRace() = publicationRace(profileFirst = false)

    private fun publicationRace(profileFirst: Boolean) = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { db ->
            val first = CountDownLatch(1)
            val release = CountDownLatch(1)
            val staging = CountDownLatch(1)
            val allowStaging = CountDownLatch(1)
            val staged = CountDownLatch(1)
            val contending = CompletableDeferred<Unit>()
            var gate: ((JSONObject) -> Unit)? = null
            val manager = manager(db) { bytes ->
                val request = JSONObject(bytes.decodeToString())
                val stagedCandidate = gate != null && request.has("File")
                gate?.invoke(request)
                GeoDatNative.request(bytes).also { if (stagedCandidate) staged.countDown() }
            }
            val repo = RoomRoutingProfileRepository(db, manager)
            val asset = asset(manager, "KEEP", "DROP")
            repo.save(RoutingProfileDraft("First", listOf(siteRule(asset.id, "KEEP"))))
            val edit = RoutingProfileDraft("Second", listOf(siteRule(asset.id, "DROP")))
            val candidate = fixture("KEEP")
            gate = { request ->
                if (request.has("File") && profileFirst) {
                    staging.countDown()
                    check(allowStaging.await(10, TimeUnit.SECONDS))
                }
                if (request.has("Config") && request.optBoolean("Details") == profileFirst) {
                    first.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
            }
            val save = async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                contending.complete(Unit)
                runCatching { repo.save(edit) }
            }
            val update = async(Dispatchers.IO, start = kotlinx.coroutines.CoroutineStart.LAZY) {
                runCatching { manager.importDocument(uri(candidate), "Update", assetId = asset.id) }
            }
            try {
                if (profileFirst) {
                    update.start()
                    assertTrue(staging.await(10, TimeUnit.SECONDS))
                    save.start()
                    assertTrue(first.await(10, TimeUnit.SECONDS))
                    allowStaging.countDown()
                    assertTrue("Candidate must be parsed while profile publication is blocked", staged.await(10, TimeUnit.SECONDS))
                } else {
                    update.start()
                    assertTrue(first.await(10, TimeUnit.SECONDS))
                    save.start()
                    withTimeout(10_000) { contending.await() }
                }
            } finally {
                allowStaging.countDown()
                release.countDown()
            }
            if (profileFirst) {
                assertTrue(save.await().isSuccess)
                assertEquals(DatError.IncompatibleProfile, (update.await().exceptionOrNull() as DatException).code)
                assertEquals(asset.activeVersionId, manager.assets().single().asset.activeVersionId)
            } else {
                val next = update.await().getOrThrow()
                assertEquals(RoutingProfileError.MissingCategory, (save.await().exceptionOrNull() as RoutingProfileException).code)
                assertNull(repo.get(edit.id))
                assertEquals(next.activeVersionId, manager.assets().single().asset.activeVersionId)
            }
        }
        Unit
    }

    @Test
    fun leasesPendingRestartRollbackAndCancellation() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { db ->
            val entered = CountDownLatch(1)
            val release = CountDownLatch(1)
            val cancelDraft = RoutingProfileDraft("Cancelled")
            val manager = manager(db) { bytes ->
                if (bytes.decodeToString().contains(cancelDraft.id) && JSONObject(bytes.decodeToString()).has("Config")) {
                    entered.countDown()
                    check(release.await(10, TimeUnit.SECONDS))
                }
                GeoDatNative.request(bytes)
            }
            val repo = RoomRoutingProfileRepository(db, manager)
            val original = asset(manager, "KEEP")
            val profile = repo.save(RoutingProfileDraft("Runtime", listOf(siteRule(original.id, "KEEP"))))
            db.tunnelConfigDoa().upsert(TunnelConfig(23, "Tunnel"))
            repo.assign(23, profile.id)
            repo.setEnabled(23, true)
            val runtime = repo.prepareRuntime(23, supported = true, requireSaved = true, initializeLedger = false)
                as RoutingSelection.Saved
            assertEquals(RoutingRuntimeState.Preparing, repo.runtimeStatus(23)?.state)
            runtime.lease.markActive()
            assertEquals(RoutingRuntimeState.Active, repo.runtimeStatus(23)?.state)
            val newer = manager.importDocument(uri(fixture("KEEP", "NEW")), "Update", assetId = original.id)
            manager.importDocument(uri(fixture("KEEP", "NEW", "OTHER")), "Next", assetId = original.id)
            assertEquals(RoutingRuntimeState.PendingRestart, repo.runtimeStatus(23)?.state)
            val oldVersion = requireNotNull(original.activeVersionId)
            assertEquals(DatError.AssetInUse, datError { manager.deleteVersion(original.id, oldVersion) })
            val nextProfile = repo.addRule(profile.id, profile.revision, siteRule(original.id, "NEW"))
            assertEquals(DatError.IncompatibleProfile, datError { manager.selectVersion(original.id, oldVersion) })
            runtime.lease.close()
            runtime.lease.close()
            assertNull(repo.runtimeStatus(23))
            manager.deleteVersion(original.id, oldVersion)
            assertNotNull(newer.activeVersionId)
            val job = launch(Dispatchers.IO) { repo.save(cancelDraft) }
            try {
                assertTrue(entered.await(10, TimeUnit.SECONDS))
                job.cancel()
            } finally {
                release.countDown()
            }
            job.cancelAndJoin()
            assertNull(repo.get(cancelDraft.id))
            assertEquals(nextProfile, repo.get(profile.id))
        }
    }

    @Test
    fun backupArchiveKeepsProfileAndFlagsWhenDatIsMissing() = runBlocking {
        val dbName = "routing-backup-${UUID.randomUUID()}"
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        val manager = manager(db)
        val repo = RoomRoutingProfileRepository(db, manager)
        val imported = asset(manager, "KEEP")
        val profile = repo.save(RoutingProfileDraft("Backed up", listOf(siteRule(imported.id, "KEEP"))))
        db.tunnelConfigDoa().upsert(TunnelConfig(23, "Fixture tunnel"))
        repo.assign(23, profile.id)
        repo.setEnabled(23, true)
        db.close()

        val archive = ByteArrayOutputStream()
        BackupArchive.write(
            archive, context.getDatabasePath(dbName).readBytes(),
            BackupManifest(BackupArchive.PLATFORM_ANDROID, 45, "fixture", encrypted = false), null,
        )
        val decoded = BackupArchive.read(archive.toByteArray(), "fixture.zip", null, 45) as DecodedBackup.Ok
        val copyName = "$dbName-restored"
        context.getDatabasePath(copyName).writeBytes(decoded.database)
        Room.databaseBuilder(context, AppDatabase::class.java, copyName).build().useDatabase { reopened ->
            val restoredManager = manager(reopened)
            val restored = RoomRoutingProfileRepository(reopened, restoredManager)
            assertEquals(profile, restored.get(profile.id))
            assertTrue(restored.usage(profile.id).single().enabled)
            assertFalse(restored.dependencies(profile.id).single().available)
            assertEquals(RoutingProfileError.MissingAsset, profileError {
                restored.prepareRuntime(23, supported = true, requireSaved = true, initializeLedger = false)
            }.code)
            val replacement = asset(restoredManager, "KEEP")
            val revision = restored.editRule(
                profile.id, profile.revision, profile.rules.single().copy(assetId = replacement.id),
            )
            assertEquals(replacement.id, revision.rules.single().assetId)
            val runtime = restored.prepareRuntime(23, supported = true, requireSaved = true, initializeLedger = false)
                as RoutingSelection.Saved
            runtime.lease.close()
        }
        context.deleteDatabase(dbName)
        context.deleteDatabase(copyName)
        Unit
    }

    @Test
    fun profileMeasurements() = runBlocking {
        Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build().useDatabase { db ->
            val manager = manager(db)
            val repo = RoomRoutingProfileRepository(db, manager)
            val draft = RoutingProfileDraft("Measurement", List(512) { index ->
                RoutingRule(RoutingRuleType.FULL, "host$index.example", RoutingAction.VPN)
            })
            val before = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            val start = SystemClock.elapsedRealtimeNanos()
            val profile = repo.save(draft)
            val saved = SystemClock.elapsedRealtimeNanos()
            repo.get(profile.id)
            val read = SystemClock.elapsedRealtimeNanos()
            repo.moveRule(profile.id, profile.revision, profile.rules.last().id, 0)
            val moved = SystemClock.elapsedRealtimeNanos()
            repo.validate(draft)
            val validated = SystemClock.elapsedRealtimeNanos()
            val after = Debug.MemoryInfo().also(Debug::getMemoryInfo).totalPss
            Log.i("RoutingProfileProbe", "rules=512 saveUs=${(saved-start)/1000} readUs=${(read-saved)/1000} " +
                "moveUs=${(moved-read)/1000} validateUs=${(validated-moved)/1000} pssBeforeKiB=$before pssAfterKiB=$after")
            val asset = asset(manager, "FIRST", "SECOND")
            val first = repo.save(RoutingProfileDraft("First", listOf(siteRule(asset.id, "FIRST"))))
            repo.save(RoutingProfileDraft("Second", listOf(siteRule(asset.id, "SECOND"))))
            db.tunnelConfigDoa().upsert(TunnelConfig(23, "Fixture tunnel"))
            repo.assign(23, first.id)
            repo.setEnabled(23, true)
            val update = fixture("FIRST", "SECOND", "THIRD")
            val updateStart = SystemClock.elapsedRealtimeNanos()
            manager.importDocument(uri(update), "Compatible revision", assetId = asset.id)
            val updated = SystemClock.elapsedRealtimeNanos()
            val runtime = repo.prepareRuntime(23, supported = true, requireSaved = true, initializeLedger = false)
                as RoutingSelection.Saved
            val acquired = SystemClock.elapsedRealtimeNanos()
            runtime.lease.close()
            val released = SystemClock.elapsedRealtimeNanos()
            Log.i("RoutingProfileProbe", "fixtureDatUpdateUs=${(updated-updateStart)/1000} " +
                "snapshotAndLeaseUs=${(acquired-updated)/1000} releaseUs=${(released-acquired)/1000}")

        }
    }

    private inline fun AppDatabase.useDatabase(block: (AppDatabase) -> Unit) {
        try {
            block(this)
        } finally {
            close()
        }
    }

    private fun manager(db: AppDatabase, native: (ByteArray) -> ByteArray? = GeoDatNative::request): DatAssetManager {
        val isolated = object : ContextWrapper(context) {
            private val work = File(context.noBackupFilesDir, "routing-test-${UUID.randomUUID()}").also { it.mkdirs() }
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = work
        }
        return DatAssetManager(isolated, Dispatchers.IO, DatDownloader(), roomDatProfileReferences(db), native)
    }

    private suspend fun asset(manager: DatAssetManager, vararg names: String) =
        manager.importDocument(uri(fixture(*names)), "Fixture", DatType.GEOSITE)

    private fun fixture(vararg names: String): File =
        DatAssetManagerAndroidTest.document(context, "routing-${UUID.randomUUID()}.dat").apply {
            writeBytes(names.flatMap { name ->
                val domain = byteArrayOf(8, 3) + field(2, "${name.lowercase()}.test".encodeToByteArray())
                field(1, field(1, name.encodeToByteArray()) + field(2, domain)).toList()
            }.toByteArray())
        }

    private fun field(tag: Int, bytes: ByteArray): ByteArray = byteArrayOf((tag * 8 + 2).toByte(), bytes.size.toByte()) + bytes

    private fun uri(file: File) = DatAssetManagerAndroidTest.uri(context, file)
    private fun siteRule(id: String, category: String) =
        RoutingRule(RoutingRuleType.GEOSITE, category, RoutingAction.VPN, assetId = id)

    private suspend fun profileError(action: suspend () -> Any?): RoutingProfileException =
        runCatching { action() }.exceptionOrNull() as? RoutingProfileException ?: error("Expected profile error")

    private suspend fun datError(action: suspend () -> Any?): DatError =
        (runCatching { action() }.exceptionOrNull() as? DatException)?.code ?: error("Expected DAT error")
}
