package com.zaneschepke.wireguardautotunnel

import android.content.Context
import android.content.ComponentName
import androidx.core.content.FileProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAvailability
import com.zaneschepke.wireguardautotunnel.data.geodata.DatDownloader
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatOperation
import com.zaneschepke.wireguardautotunnel.data.geodata.DatProfileReferences
import com.zaneschepke.wireguardautotunnel.data.geodata.DatType
import com.zaneschepke.wireguardautotunnel.data.geodata.MAX_ASSETS
import com.zaneschepke.wireguardautotunnel.data.geodata.PublicDatDns
import java.io.File
import java.net.InetAddress
import java.net.Proxy
import java.security.KeyStore
import java.security.cert.CertificateFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Call
import okhttp3.EventListener
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.Rule
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DatAssetManagerAndroidTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val arguments = InstrumentationRegistry.getArguments()
    @get:Rule val temporary = TemporaryFolder(context.cacheDir)

    private fun workDirectory(name: String): File {
        val run = arguments.getString("datTestRun").orEmpty()
        require(run.matches(Regex("[a-zA-Z0-9-]{0,64}")))
        return if (run.isEmpty()) temporary.newFolder(name)
        else File(context.noBackupFilesDir, "$name-$run")
    }

    @Test
    fun importUpdateRollbackAndRecovery() = runBlocking {
        assumeTrue(arguments.getString("datLab") == "1")
        val work = workDirectory("dat-test")
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = work
        }
        work.mkdirs()
        val proof = File(work, "expected-asset")
        if (arguments.getString("phase") == "reopen") {
            val id = proof.readText()
            val versions = File(work, "geo-routing-dat-manager/versions")
            val manager = DatAssetManager(isolated)
            assertEquals(DatAvailability.READY, manager.assets().single { it.asset.id == id }.availability)
            assertEquals("lab", manager.categories(id).categories.single().name)
            assertFalse(File(versions, "stage.dat").exists())
            assertFalse(File(versions, "fcd07fa2-5987-4955-8511-3bd7a696ed03.dat").exists())
            return@runBlocking
        }

        var profile: String? = null
        val manager = DatAssetManager(isolated, profiles = DatProfileReferences { listOfNotNull(profile) })
        val untouched = File(work, "geo-routing-v1").also { it.mkdirs() }.resolve("allocations")
        val marker = File(work, "geo-routing-v1.initialized")
        untouched.writeBytes(byteArrayOf(1, 2, 3))
        marker.writeBytes(byteArrayOf(4, 5))

        val original = document(context, "dat-test-original.dat").also { it.writeBytes(site("LAB", "youtube.test")) }
        val changed = document(context, "dat-test-changed.dat").also { it.writeBytes(site("LAB", "blocked.test")) }
        val incompatible = document(context, "dat-test-incompatible.dat").also { it.writeBytes(site("NEW", "blocked.test")) }
        val asset = manager.importDocument(uri(context, original), "Shared name", DatType.GEOSITE)
        val duplicate = manager.importDocument(uri(context, original), "Shared name", DatType.GEOSITE)
        assertNotEquals(asset.id, duplicate.id)
        assertNotEquals(asset.activeVersionId, duplicate.activeVersionId)
        assertEquals(asset.versions.single().sha256, duplicate.versions.single().sha256)
        assertEquals("lab", manager.categories(asset.id, query = "LAB").categories.single().name)
        assertEquals(1, manager.categories(asset.id, selector = "geosite:lab").selectedRecords)
        assertEquals(DatError.HashMismatch, failure {
            manager.importDocument(uri(context, original), "Bad hash", DatType.GEOSITE, expectedSha256 = "0".repeat(64))
        })
        profile = """
            {"version":2,"enabled":true,"profile":{"id":"reference","defaultAction":"VPN","rules":[
                {"id":"lab","enabled":true,"type":"geosite","value":"LAB","assetID":"${asset.id}","action":"BLOCK"}
            ]}}
        """.trimIndent()
        assertEquals(DatError.AssetInUse, failure { manager.deleteAsset(asset.id) })
        val next = manager.importDocument(uri(context, changed), "Unused", assetId = asset.id)
        assertNotEquals(asset.activeVersionId, next.activeVersionId)
        assertEquals(asset.activeVersionId, next.previousVersionId)
        assertEquals(DatError.IncompatibleProfile, failure {
            manager.importDocument(uri(context, incompatible), "Unused", assetId = asset.id)
        })
        assertEquals(next.activeVersionId, manager.assets().single { it.asset.id == asset.id }.asset.activeVersionId)
        assertEquals(asset.activeVersionId, manager.selectVersion(asset.id, requireNotNull(asset.activeVersionId)).activeVersionId)
        manager.deleteAsset(duplicate.id)
        assertEquals(listOf(asset.id), manager.assets().map { it.asset.id })
        assertArrayEquals(byteArrayOf(1, 2, 3), untouched.readBytes())
        assertArrayEquals(byteArrayOf(4, 5), marker.readBytes())
        proof.writeText(asset.id)

        val versions = File(work, "geo-routing-dat-manager/versions")
        File(versions, "stage.dat").writeBytes(byteArrayOf(0x0a))
        File(versions, "fcd07fa2-5987-4955-8511-3bd7a696ed03.dat").writeBytes(site("LAB", "blocked.test"))
        File(work, "geo-routing-dat-manager/catalog.pending").writeText("{")
    }

    @Test
    fun importRealDatabases() = runBlocking {
        assumeTrue(arguments.getString("datReal") == "1")
        withFreshCatalog { manager ->
            importRealDatabases(manager)
        }
    }

    @Test
    fun downloadRealGeositeOverHttps() = runBlocking {
        val source = arguments.getString("datHttpsUrl")
        assumeTrue("Set datHttpsUrl on an isolated Android user with no VPN", source != null)
        verifyPublicHttps(requireNotNull(source))
    }

    internal suspend fun verifyPublicHttps(source: String) {
        withFreshCatalog { manager ->
            val asset = manager.addUrl("Live HTTPS", DatType.GEOSITE, source)
            val downloaded = manager.update(asset.id, expectedSha256 = arguments.getString("datHttpsSha256"))
            val version = downloaded.versions.single()
            assertTrue(version.categoryCount > 0)
            android.util.Log.i("DatManagerProbe", "live HTTPS bytes=${version.size} sha256=${version.sha256}")
            assertEquals(DatError.HashMismatch, failure {
                manager.update(asset.id, expectedSha256 = "0".repeat(64))
            })
            assertEquals(downloaded.activeVersionId, manager.assets().single().asset.activeVersionId)
        }
    }

    internal fun fixtureDownloader(): DatDownloader {
        val certificateFile = File(context.noBackupFilesDir, "geo-https-lab.crt")
        val certificate = certificateFile.inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val trust = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        trust.init(KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null)
            setCertificateEntry("geo-https-lab", certificate)
        })
        val manager = trust.trustManagers.filterIsInstance<X509TrustManager>().single()
        val tls = SSLContext.getInstance("TLS").apply { init(null, arrayOf(manager), null) }
        return DatDownloader(OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(PublicDatDns)
            .sslSocketFactory(tls.socketFactory, manager)
            .followRedirects(false)
            .followSslRedirects(false)
            .retryOnConnectionFailure(false)
            .eventListener(object : EventListener() {
                override fun callFailed(call: Call, ioe: java.io.IOException) {
                    android.util.Log.i("DatManagerProbe", "${call.request().url.encodedPath}: ${ioe.javaClass.simpleName} ${ioe.message}")
                }
            })
            .build())
    }

    internal suspend fun verifyHttpsFixture() {
        val base = requireNotNull(arguments.getString("datFixtureUrl")).trimEnd('/')

        val systemTlsDownloader = DatDownloader(OkHttpClient.Builder()
            .proxy(Proxy.NO_PROXY)
            .dns(PublicDatDns)
            .eventListener(object : EventListener() {
                override fun callFailed(call: Call, ioe: java.io.IOException) {
                    android.util.Log.i("DatManagerProbe", "system TLS fixture: ${ioe.javaClass.simpleName} ${ioe.message}")
                }
            }).build())
        withFreshCatalog(systemTlsDownloader) { catalog ->
            val untrusted = catalog.addUrl("Untrusted certificate", DatType.GEOSITE, "$base/update")
            assertEquals(DatError.TlsError, failure { catalog.update(untrusted.id) })
        }
        withFreshCatalog(fixtureDownloader()) { catalog ->
                val source = catalog.addUrl("HTTPS fixture", DatType.GEOSITE, "$base/update")
                val first = catalog.update(source.id)
                assertEquals("\"lab-v1\"", first.versions.single().etag)
                assertEquals("Wed, 01 Jan 2025 00:00:00 GMT", first.versions.single().lastModified)
                val checked = catalog.checkUpdate(source.id)
                assertEquals(first.activeVersionId, checked.activeVersionId)
                assertEquals(null, checked.stagedVersionId)
                val redirect = catalog.addUrl("HTTPS redirect", DatType.GEOSITE, "$base/redirect")
                val candidate = catalog.checkUpdate(redirect.id)
                assertEquals(null, candidate.activeVersionId)
                assertTrue(candidate.stagedVersionId != null)
                assertEquals(DatError.HashMismatch, failure {
                    catalog.update(source.id, expectedSha256 = "0".repeat(64))
                })
                assertEquals(first.activeVersionId, catalog.assets().single { it.asset.id == source.id }.asset.activeVersionId)

                for ((path, expected) in mapOf(
                    "downgrade" to DatError.UnsafeSource,
                    "private" to DatError.UnsafeSource,
                    "oversize" to DatError.ResourceLimit,
                    "truncate" to DatError.InvalidLength,
                    "invalid" to DatError.MalformedProtobuf,
                )) {
                    val asset = catalog.addUrl(path, DatType.GEOSITE, "$base/$path")
                    assertEquals(path, expected, failure { catalog.update(asset.id) })
                    assertEquals(null, catalog.assets().single { it.asset.id == asset.id }.asset.activeVersionId)
                }
                if (arguments.getString("geoHostHttps") == "1") {
                    for (host in listOf("private-dat.test", "mixed-dat.test", "blocked-dat.test")) {
                        val address = InetAddress.getAllByName(host)
                        assertTrue(address.any { it.hostAddress?.startsWith("198.") == true })
                        val url = base.toHttpUrl()
                        val asset = catalog.addUrl(host, DatType.GEOSITE, "https://$host:${url.port}/update")
                        assertEquals(host, DatError.UnsafeSource, failure { catalog.update(asset.id) })
                        assertEquals(null, catalog.assets().single { it.asset.id == asset.id }.asset.activeVersionId)
                    }
                    val redirectToPrivate = catalog.addUrl("Private DNS redirect", DatType.GEOSITE, "$base/private-dns")
                    assertEquals(DatError.UnsafeSource, failure { catalog.update(redirectToPrivate.id) })
                }
                arguments.getString("datFixtureWrongHost")?.let { url ->
                    val asset = catalog.addUrl("Wrong hostname", DatType.GEOSITE, "$url/update")
                    assertEquals(DatError.TlsError, failure { catalog.update(asset.id) })
                }
                val stall = catalog.addUrl("Canceled HTTPS", DatType.GEOSITE, "$base/stall")
                val started = android.os.SystemClock.elapsedRealtime()
                assertEquals(null, withTimeoutOrNull(1_500) { catalog.update(stall.id) })
                assertTrue(android.os.SystemClock.elapsedRealtime() - started < 5_000)
                assertEquals(null, catalog.assets().single { it.asset.id == stall.id }.asset.activeVersionId)
        }
    }

    internal suspend fun verifyUnreachableHttps() {
        val url = requireNotNull(arguments.getString("datFixtureUrl")).trimEnd('/')
        withFreshCatalog { manager ->
            val asset = manager.addUrl("Unreachable HTTPS", DatType.GEOSITE, "$url/update")
            assertTrue(failure { manager.update(asset.id) } in setOf(DatError.NetworkUnavailable, DatError.Timeout))
            assertEquals(null, manager.assets().single().asset.activeVersionId)
        }
    }

    internal suspend fun verifyInterruptedHttps(changeNetwork: () -> Unit) = coroutineScope {
        val url = requireNotNull(arguments.getString("datFixtureUrl")).trimEnd('/')
        withFreshCatalog(fixtureDownloader()) { manager ->
            val asset = manager.addUrl("Interrupted HTTPS", DatType.GEOSITE, "$url/stall")
            val pending = async {
                failure { manager.update(asset.id) }
            }
            withTimeout(8_000) {
                manager.operation.first { it is DatOperation.Downloading && it.received > 0 }
            }
            changeNetwork()
            val result = withTimeout(12_000) { pending.await() }
            assertTrue(result in setOf(DatError.NetworkUnavailable, DatError.InvalidLength, DatError.Timeout))
            assertEquals(null, manager.assets().single().asset.activeVersionId)
        }
    }

    @Test
    fun refusesNewAssetAtAssetCountLimit() = runBlocking {
        withFreshCatalog { manager ->
            repeat(MAX_ASSETS) {
                manager.addUrl("Asset $it", DatType.GEOSITE, "https://example.com/$it.dat")
            }
            assertEquals(DatError.ResourceLimit, failure {
                manager.addUrl("Over the limit", DatType.GEOSITE, "https://example.com/extra.dat")
            })
            assertEquals(MAX_ASSETS, manager.assets().size)
            manager.deleteAsset(manager.assets().first().asset.id)
            manager.addUrl("Replacement", DatType.GEOSITE, "https://example.com/replacement.dat")
            assertEquals(MAX_ASSETS, manager.assets().size)
        }
    }

    private suspend fun withFreshCatalog(
        downloader: DatDownloader = DatDownloader(),
        block: suspend (DatAssetManager) -> Unit,
    ) {
        val work = kotlin.io.path.createTempDirectory(context.cacheDir.toPath(), "dat-test-").toFile()
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = work
        }
        try {
            block(DatAssetManager(isolated, Dispatchers.IO, downloader, DatProfileReferences { emptyList() }))
        } finally {
            check(work.deleteRecursively())
        }
    }

    private suspend fun importRealDatabases(manager: DatAssetManager) {
        for (file in listOf("v2fly-geoip.dat", "v2fly-geosite.dat", "xray-geoip.dat", "xray-geosite.dat")) {
            val started = android.os.SystemClock.elapsedRealtime()
            val uri = uri(context, document(context, file))
            val kind = if (file.contains("geoip")) DatType.GEOIP else DatType.GEOSITE
            val asset = manager.importDocument(uri, file, kind)
            val imported = android.os.SystemClock.elapsedRealtime() - started
            val version = asset.versions.single()
            val selector = if (kind == DatType.GEOIP) "private" else "youtube"
            val search = android.os.SystemClock.elapsedRealtime()
            val result = manager.categories(asset.id, query = selector, selector = selector)
            assertTrue(result.matches > 0)
            assertTrue(requireNotNull(result.selectedRecords) > 0)
            android.util.Log.i(
                "DatManagerProbe",
                "$file importMs=$imported searchMs=${android.os.SystemClock.elapsedRealtime() - search} " +
                    "bytes=${version.size} categories=${version.categoryCount} records=${version.recordCount} sha256=${version.sha256} " +
                    "pssKiB=${android.os.Debug.MemoryInfo().also(android.os.Debug::getMemoryInfo).totalPss}",
            )
        }
    }

    @Test
    fun downloadWithControlledTransport() = runBlocking {
        assumeTrue(arguments.getString("datLab") == "1")
        val work = workDirectory("dat-test-transport").also { it.mkdirs() }
        val isolated = object : android.content.ContextWrapper(context) {
            override fun getApplicationContext(): Context = this
            override fun getNoBackupFilesDir(): File = work
        }
        var responses = 0
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val response = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
            var payload = byteArrayOf()
            when (request.url.encodedPath) {
                "/update" -> {
                    if (request.header("If-None-Match") == "\"v1\"") {
                        assertEquals("Wed, 01 Jan 2025 00:00:00 GMT", request.header("If-Modified-Since"))
                        response.code(304)
                    } else {
                        payload = site("LAB", "youtube.test")
                        response.code(200).header("ETag", "\"v1\"")
                            .header("Last-Modified", "Wed, 01 Jan 2025 00:00:00 GMT")
                    }
                }
                "/redirect" -> response.code(302).header("Location", "https://example.com/update")
                "/loop" -> response.code(302).header("Location", "/loop")
                "/downgrade" -> response.code(302).header("Location", "http://example.com/update")
                "/local" -> response.code(302).header("Location", "https://127.0.0.1/update")
                "/length" -> {
                    payload = site("LAB", "youtube.test")
                    response.code(200).header("Content-Length", (payload.size + 1).toString())
                }
                "/oversize" -> response.code(200).header("Content-Length", "200000000")
                "/html" -> {
                    payload = "<html>error</html>".encodeToByteArray()
                    response.code(200)
                }
                "/retry" -> {
                    responses++
                    response.code(429)
                }
                else -> response.code(404)
            }
            response.message("Test response").body(payload.toResponseBody()).build()
        }.build()
        val manager = DatAssetManager(isolated, Dispatchers.IO, DatDownloader(client), DatProfileReferences { emptyList() })
        val source = manager.addUrl("Update", DatType.GEOSITE, "https://example.com/update")
        assertEquals(DatAvailability.NEEDS_IMPORT, manager.assets().single { it.asset.id == source.id }.availability)
        val downloaded = manager.update(source.id)
        assertEquals("\"v1\"", downloaded.versions.single().etag)
        assertEquals(downloaded.activeVersionId, manager.checkUpdate(source.id).activeVersionId)
        val redirect = manager.addUrl("Redirect", DatType.GEOSITE, "https://example.com/redirect")
        val staged = manager.checkUpdate(redirect.id)
        assertEquals(null, staged.activeVersionId)
        assertEquals(staged.stagedVersionId, manager.selectVersion(redirect.id, requireNotNull(staged.stagedVersionId)).activeVersionId)
        for ((path, code) in mapOf(
            "loop" to DatError.UnsafeSource,
            "downgrade" to DatError.UnsafeSource,
            "local" to DatError.UnsafeSource,
            "length" to DatError.InvalidLength,
            "oversize" to DatError.ResourceLimit,
            "absent" to DatError.HttpError,
            "retry" to DatError.HttpError,
        )) {
            val asset = manager.addUrl(path, DatType.GEOSITE, "https://example.com/$path")
            assertEquals(path, code, failure { manager.update(asset.id) })
            manager.deleteAsset(asset.id)
        }
        assertEquals(3, responses)
        val html = manager.addUrl("HTML", DatType.GEOSITE, "https://example.com/html")
        assertTrue(failure { manager.update(html.id) } in setOf(DatError.InvalidFormat, DatError.MalformedProtobuf))
        assertEquals(DatError.HashMismatch, failure { manager.update(source.id, expectedSha256 = "0".repeat(64)) })
        for (ip in listOf("127.0.0.1", "10.1.1.1", "169.254.1.1", "198.18.0.1", "fd92::1", "::1")) {
            assertFalse(com.zaneschepke.wireguardautotunnel.data.geodata.PublicDatDns.allowed(InetAddress.getByName(ip)))
        }
    }

    private suspend fun failure(block: suspend () -> Unit): DatError {
        try {
            block()
        } catch (failure: DatException) {
            return failure.code
        }
        error("Expected DAT error")
    }

    companion object {
        fun document(app: Context, name: String) = File(app.filesDir, name)

        fun uri(app: Context, file: File): android.net.Uri {
            val provider = app.packageManager.getProviderInfo(ComponentName(app, FileProvider::class.java), 0)
            return FileProvider.getUriForFile(app, provider.authority, file)
        }

        fun site(category: String, host: String): ByteArray {
            val domain = byteArrayOf(8, 3, 18, host.length.toByte()) + host.encodeToByteArray()
            val entry = byteArrayOf(10, category.length.toByte()) + category.encodeToByteArray() +
                byteArrayOf(18, domain.size.toByte()) + domain
            return byteArrayOf(10, entry.size.toByte()) + entry
        }

        suspend fun manageLabAssets(app: Context) {
            val config = File(app.noBackupFilesDir, "geo-routing-v1.json")
            val json = JSONObject(config.readText())
            if (json.getInt("version") == 2) return
            val manager = org.koin.core.context.GlobalContext.get().get<DatAssetManager>()
            val profile = json.getJSONObject("profile")
            val rules = profile.getJSONArray("rules")
            for ((key, type) in listOf("geoIP" to DatType.GEOIP, "geoSite" to DatType.GEOSITE)) {
                val old = json.getJSONObject(key)
                val file = old.getString("file")
                val document = File(app.noBackupFilesDir, "geo-routing-dat/$file")
                    .copyTo(document(app, "lab-$file"), overwrite = true)
                val asset = manager.importDocument(uri(app, document), "Lab $file", type)
                val second = manager.importDocument(uri(app, document), "Second lab $file", type)
                var matching: JSONObject? = null
                for (i in 0 until rules.length()) {
                    val rule = rules.getJSONObject(i)
                    if (rule.optString("assetID") == old.getString("id")) {
                        rule.put("assetID", asset.id)
                        matching = rule
                    }
                }
                if (matching != null) {
                    rules.put(JSONObject(matching.toString()).put("id", "second-$file").put("assetID", second.id))
                }
                json.remove(key)
            }
            config.writeText(json.put("version", 2).toString())
        }
    }
}
