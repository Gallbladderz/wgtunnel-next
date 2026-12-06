package com.zaneschepke.wireguardautotunnel

import android.content.Context
import android.content.ContextWrapper
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import com.zaneschepke.wireguardautotunnel.core.worker.DatAutoUpdateScheduler
import com.zaneschepke.wireguardautotunnel.core.worker.DatAutoUpdateWorker
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAsset
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatCheckResult
import com.zaneschepke.wireguardautotunnel.data.geodata.DatDownloader
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatProfileReferences
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.data.geodata.DatUpdatePolicy
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.koin.core.context.GlobalContext

@RunWith(AndroidJUnit4::class)
class DatAutoUpdateAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val args = InstrumentationRegistry.getArguments()
    @get:Rule val temporary = TemporaryFolder(context.cacheDir)

    private val original = DatAssetManagerAndroidTest.site("LAB", "original.test")
    private val replacement = DatAssetManagerAndroidTest.site("LAB", "replacement.test")
    private val calls = AtomicInteger()

    private fun catalog(
        profiles: DatProfileReferences = DatProfileReferences { emptyList() },
        intercept: (okhttp3.Interceptor.Chain) -> Response,
    ): DatAssetManager {
        val work = temporary.newFolder()
        val isolated = object : ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir() = work
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            calls.incrementAndGet()
            intercept(chain)
        }.build()
        return DatAssetManager(isolated, Dispatchers.IO, DatDownloader(client), profiles)
    }

    private fun response(chain: okhttp3.Interceptor.Chain, code: Int, bytes: ByteArray = byteArrayOf()) =
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
            .code(code).message("Fixture").body(bytes.toResponseBody())

    private fun worker(manager: DatAssetManager, asset: DatAsset, attempt: Int = 0): DatAutoUpdateWorker =
        TestListenableWorkerBuilder<DatAutoUpdateWorker>(context)
            .setInputData(workerData(asset))
            .setRunAttemptCount(attempt)
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(context: Context, className: String, parameters: WorkerParameters) =
                    DatAutoUpdateWorker(context, parameters, manager)
            })
            .build()

    @Test
    fun checkedResultsCompatibilityAndRollback() = runBlocking {
        var path = "original"
        var profile: String? = null
        val manager = catalog(DatProfileReferences { listOfNotNull(profile) }) { chain ->
            when (path) {
                "original" -> response(chain, 200, original).header("ETag", "\"original\"")
                "304" -> {
                    assertEquals("\"original\"", chain.request().header("If-None-Match"))
                    response(chain, 304)
                }
                "identical" -> response(chain, 200, original)
                "next" -> response(chain, 200, replacement)
                "incompatible" -> response(chain, 200, DatAssetManagerAndroidTest.site("OTHER", "other.test"))
                "invalid" -> response(chain, 200, "<html>".encodeToByteArray())
                else -> response(chain, 404)
            }.build()
        }
        val source = manager.addUrl("Update", DatType.GEOSITE, "https://example.com/fixture")
        assertFalse(source.policy.automatic)
        assertEquals(ListenableWorker.Result.success(), worker(manager, source).doWork())
        assertEquals(0, calls.get())
        val enabled = manager.setUpdatePolicy(source.id, DatUpdatePolicy(automatic = true))
        suspend fun runCheck() = manager.assets().single { it.asset.id == source.id }.asset.let { current ->
            assertEquals(ListenableWorker.Result.success(), worker(manager, current).doWork())
            manager.assets().single { it.asset.id == source.id }.asset
        }
        val first = runCheck()
        assertEquals(enabled.automaticRevision, first.automaticRevision)
        assertEquals(DatCheckResult.Updated, first.lastCheckResult)
        assertNotNull(first.lastSuccessfulUpdateAt)
        profile = """
            {"version":2,"enabled":true,"profile":{"id":"reference","defaultAction":"VPN","rules":[
                {"id":"lab","enabled":true,"type":"geosite","value":"LAB","assetID":"${source.id}","action":"BLOCK"}
            ]}}
        """.trimIndent()
        for (result in listOf("304", "identical")) {
            path = result
            val unchanged = runCheck()
            assertEquals(DatCheckResult.Unchanged, unchanged.lastCheckResult)
            assertEquals(first.activeVersionId, unchanged.activeVersionId)
            assertEquals(first.lastSuccessfulUpdateAt, unchanged.lastSuccessfulUpdateAt)
            assertEquals(1, unchanged.versions.size)
        }
        path = "next"
        val updated = runCheck()
        assertNotEquals(first.activeVersionId, updated.activeVersionId)
        assertEquals(first.activeVersionId, updated.previousVersionId)
        for ((failurePath, error) in mapOf("missing" to DatError.HttpError, "incompatible" to DatError.IncompatibleProfile)) {
            path = failurePath
            val failed = runCheck()
            assertEquals(error, failed.lastError)
            assertEquals(updated.activeVersionId, failed.activeVersionId)
            assertEquals(updated.previousVersionId, failed.previousVersionId)
        }
        path = "invalid"
        val invalid = runCheck()
        assertTrue(invalid.lastError in setOf(DatError.InvalidFormat, DatError.MalformedProtobuf))
        assertEquals(updated.activeVersionId, invalid.activeVersionId)

        path = "original"
        val pinned = manager.addUrl("Pinned", DatType.GEOSITE, "https://example.com/pinned", "0".repeat(64))
        val automatic = manager.setUpdatePolicy(pinned.id, enabled.policy)
        assertEquals(ListenableWorker.Result.success(), worker(manager, automatic).doWork())
        val rejected = manager.assets().single { it.asset.id == pinned.id }.asset
        assertEquals(DatError.HashMismatch, rejected.lastError)
        assertTrue(rejected.versions.isEmpty())
    }

    @Test
    fun temporaryErrorsRetryOnceAndTlsDoesNotRetry() = runBlocking {
        var tls = false
        val manager = catalog {
            if (tls) throw SSLException("fixture")
            throw IOException("offline")
        }
        val asset = manager.addUrl("Offline", DatType.GEOSITE, "https://example.com/fixture")
        val enabled = manager.setUpdatePolicy(asset.id, DatUpdatePolicy(automatic = true))
        assertEquals(ListenableWorker.Result.retry(), worker(manager, enabled).doWork())
        assertEquals(DatError.NetworkUnavailable, manager.assets().single().asset.lastError)
        assertEquals(3, calls.get())
        assertEquals(ListenableWorker.Result.success(), worker(manager, enabled, attempt = 1).doWork())
        assertEquals(6, calls.get())
        tls = true
        assertEquals(ListenableWorker.Result.success(), worker(manager, enabled).doWork())
        assertEquals(DatError.TlsError, manager.assets().single().asset.lastError)
        assertEquals(7, calls.get())
    }

    @Test
    fun inFlightPublicationIsCancelledByEdits() = runBlocking {
        for (edit in listOf("disable", "delete", "source", "external cancellation")) {
            val started = CompletableDeferred<Unit>()
            val manager = catalog { chain ->
                started.complete(Unit)
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                while (!chain.call().isCanceled() && System.nanoTime() < deadline) Thread.sleep(10)
                response(chain, 200, original).build()
            }
            val asset = manager.addUrl(edit, DatType.GEOSITE, "https://example.com/old")
            val enabled = manager.setUpdatePolicy(asset.id, DatUpdatePolicy(automatic = true))
            val running = async { worker(manager, enabled).doWork() }
            withTimeout(5_000) { started.await() }
            val conflict = runCatching { manager.update(asset.id) }.exceptionOrNull() as? DatException
            assertEquals(DatError.Conflict, conflict?.code)
            when (edit) {
                "disable" -> manager.setUpdatePolicy(asset.id, DatUpdatePolicy())
                "delete" -> manager.deleteAsset(asset.id)
                "source" -> manager.setUrl(asset.id, "https://example.com/new")
                else -> running.cancelAndJoin()
            }
            if (edit != "external cancellation") {
                assertEquals(ListenableWorker.Result.success(), withTimeout(5_000) { running.await() })
                val before = calls.get()
                assertEquals(ListenableWorker.Result.success(), worker(manager, enabled).doWork())
                assertEquals("$edit must retire old work", before, calls.get())
            }
            assertTrue("$edit must not publish the staged DAT", manager.assets().all { it.asset.versions.isEmpty() })
        }
    }

    @Test
    fun periodicSchedulingUsesOneJobAndUpdatesConstraints() = runBlocking {
        val manager = catalog { error("The application catalog does not have this asset") }
        val scheduler = DatAutoUpdateScheduler(WorkManager.getInstance(context))
        val asset = manager.addUrl("Schedule", DatType.GEOSITE, "https://example.com/fixture")
        val name = DatAutoUpdateScheduler.name(asset.id)
        val work = WorkManager.getInstance(context)
        suspend fun jobs() = work.getWorkInfosForUniqueWorkFlow(name).first().filterNot { it.state.isFinished }

        try {
            scheduler.synchronize(listOf(asset))
            assertTrue(jobs().isEmpty())
            // The test catalog is separate from the Koin catalog, so a real worker cannot fetch.
            val daily = manager.setUpdatePolicy(asset.id, DatUpdatePolicy(automatic = true))
            scheduler.synchronize(listOf(daily))
            val first = jobs().single()
            assertEquals(NetworkType.UNMETERED, first.constraints.requiredNetworkType)
            assertEquals(TimeUnit.DAYS.toMillis(1), first.periodicityInfo?.repeatIntervalMillis)
            scheduler.synchronize(listOf(daily))
            assertEquals(first.generation, jobs().single().generation)
            val threeDays = manager.setUpdatePolicy(asset.id, DatUpdatePolicy(true, 72, false))
            scheduler.synchronize(listOf(threeDays))
            val updated = jobs().single()
            assertEquals(first.id, updated.id)
            assertTrue(updated.generation > first.generation)
            assertEquals(NetworkType.CONNECTED, updated.constraints.requiredNetworkType)
            assertEquals(TimeUnit.DAYS.toMillis(3), updated.periodicityInfo?.repeatIntervalMillis)
            val changed = manager.setUrl(asset.id, "https://example.com/next")
            scheduler.synchronize(listOf(changed))
            assertTrue(jobs().single().generation > updated.generation)
            scheduler.synchronize(listOf(manager.setUpdatePolicy(asset.id, DatUpdatePolicy())))
            assertTrue(jobs().isEmpty())
        } finally {
            work.cancelUniqueWork(name).await()
        }
    }

    private suspend fun <T : Any> afterCatalogStartup(action: suspend () -> T): T = withTimeout(15_000) {
        var result: T? = null
        while (result == null) {
            try {
                result = action()
            } catch (failure: DatException) {
                if (failure.code != DatError.Conflict) throw failure
                delay(100)
            }
        }
        result
    }

    @Test
    fun scheduleSurvivesProcessRestart() = runBlocking {
        val phase = args.getString("datSchedulePhase")
        assumeTrue(phase == "create" || phase == "reopen")
        val manager = GlobalContext.get().get<DatAssetManager>()
        val work = WorkManager.getInstance(context)
        val proof = context.noBackupFilesDir.resolve("dat-auto-schedule-proof")
        if (phase == "create") {
            val asset = afterCatalogStartup {
                manager.addUrl("Restart schedule", DatType.GEOSITE, "https://dat-test.invalid/fixture")
            }
            val enabled = afterCatalogStartup {
                manager.setUpdatePolicy(asset.id, DatUpdatePolicy(true, 168, false))
            }
            val job = withTimeout(15_000) {
                work.getWorkInfosForUniqueWorkFlow(DatAutoUpdateScheduler.name(asset.id))
                    .first { jobs -> jobs.any { !it.state.isFinished } }.single { !it.state.isFinished }
            }
            proof.writeText("${asset.id}\n${enabled.automaticRevision}\n${job.id}")
        } else {
            val (id, revision, jobId) = proof.readLines()
            val asset = manager.assets().single { it.asset.id == id }.asset
            assertEquals(DatUpdatePolicy(true, 168, false), asset.policy)
            assertEquals(revision, asset.automaticRevision)
            try {
                val job = work.getWorkInfosForUniqueWorkFlow(DatAutoUpdateScheduler.name(id)).first()
                    .single { !it.state.isFinished }
                assertEquals(jobId, job.id.toString())
                assertEquals(TimeUnit.DAYS.toMillis(7), job.periodicityInfo?.repeatIntervalMillis)
            } finally {
                afterCatalogStartup { manager.deleteAsset(id) }
                withTimeout(15_000) {
                    work.getWorkInfosForUniqueWorkFlow(DatAutoUpdateScheduler.name(id))
                        .first { jobs -> jobs.all { it.state.isFinished } }
                }
                proof.delete()
            }
        }
    }

    @Test
    fun controlledHttpsWithoutVpn() = runBlocking {
        val source = args.getString("datAutoFixtureUrl")
        assumeTrue(source != null)
        val koin = GlobalContext.get()
        val manager = DatAssetManager(context, Dispatchers.IO, DatAssetManagerAndroidTest().fixtureDownloader(),
            DatProfileReferences { emptyList() })
        koin.declare(manager)
        val asset = manager.addUrl("Controlled HTTPS", DatType.GEOSITE, requireNotNull(source))
        val scheduler = DatAutoUpdateScheduler(WorkManager.getInstance(context))
        try {
            val enabled = manager.setUpdatePolicy(asset.id, DatUpdatePolicy(automatic = true))
            scheduler.synchronize(listOf(enabled))
            val updated = withTimeout(60_000) {
                manager.catalogChanges.map { manager.assets().single { it.asset.id == asset.id }.asset }
                    .first { it.checkedAt != null }
            }
            assertEquals(DatCheckResult.Updated, updated.lastCheckResult)
            assertNotNull(updated.activeVersionId)
            runBackgroundWorker(context, enabled)
            val checked = manager.assets().single { it.asset.id == asset.id }.asset
            assertEquals(DatCheckResult.Unchanged, checked.lastCheckResult)
            assertEquals(updated.activeVersionId, checked.activeVersionId)
            assertEquals(1, checked.versions.size)
            val disabled = manager.setUpdatePolicy(asset.id, DatUpdatePolicy())
            scheduler.synchronize(listOf(disabled))
            runBackgroundWorker(context, enabled)
            assertEquals(disabled, manager.assets().single { it.asset.id == asset.id }.asset)
        } finally {
            manager.deleteAsset(asset.id)
            scheduler.synchronize(emptyList())
        }
    }

    companion object {
        private fun workerData(asset: DatAsset) = workDataOf(
            DatAutoUpdateWorker.ASSET_ID to asset.id,
            DatAutoUpdateWorker.REVISION to (asset.automaticRevision ?: asset.id),
        )

        // This exercises WorkManager's real WorkerFactory and executor without waiting out a period.
        internal suspend fun runBackgroundWorker(context: Context, asset: DatAsset, cancelAfterStart: Boolean = false) {
            val work = WorkManager.getInstance(context)
            val request = OneTimeWorkRequestBuilder<DatAutoUpdateWorker>().setInputData(workerData(asset)).build()
            work.enqueue(request).await()
            try {
                val info = withTimeout(130_000) {
                    work.getWorkInfoByIdFlow(request.id).first {
                        it != null && (it.state.isFinished || cancelAfterStart && it.runAttemptCount > 0 &&
                            it.state == WorkInfo.State.ENQUEUED)
                    }
                }
                assertEquals(if (cancelAfterStart) WorkInfo.State.ENQUEUED else WorkInfo.State.SUCCEEDED, info?.state)
            } finally {
                work.cancelWorkById(request.id).await()
            }
        }
    }
}
