package com.zaneschepke.wireguardautotunnel.data.geodata

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import com.wgtunnel.backend.GeoDatNative
import com.wgtunnel.backend.GeoDatTransport
import com.zaneschepke.wireguardautotunnel.BuildConfig
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.AccessDeniedException
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.NoSuchFileException
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.Collections
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** Provides managed schema v2 profile templates with stable asset IDs. */
fun interface DatProfileReferences {
    suspend fun templates(): List<String>
}

class DatAssetManager internal constructor(
    context: Context,
    private val io: CoroutineDispatcher,
    private val downloader: DatDownloader,
    private val profiles: DatProfileReferences,
    private val nativeRequest: (ByteArray) -> ByteArray? = GeoDatNative::request,
) {
    constructor(
        context: Context,
        io: CoroutineDispatcher = Dispatchers.IO,
        profiles: DatProfileReferences = DatProfileReferences { emptyList() },
    ) : this(context, io, DatDownloader(), profiles)

    private val app = context.applicationContext
    private val store = DatCatalog(app.noBackupFilesDir.toPath().resolve("geo-routing-dat-manager"))
    private val lock = Mutex()
    private val automaticControl = Mutex()
    private var automaticFetch: Pair<String, Deferred<DatAsset>>? = null
    // Writers take lock before publication. Profile transactions take only publication.
    private val publication = Mutex()
    private val leaseMonitor = Any()
    private val legacyPins = mutableMapOf<String, MutableSet<String>>()
    private val leases = mutableMapOf<Map<String, String>, Int>()

    private fun pinned(id: String): Set<String> = synchronized(leaseMonitor) {
        legacyPins[id].orEmpty() + leases.keys.mapNotNull { it[id] }
    }

    private fun lease(versions: Map<String, String>): AutoCloseable {
        synchronized(leaseMonitor) { leases[versions] = (leases[versions] ?: 0) + 1 }
        return object : AutoCloseable {
            private var closed = false

            override fun close() = synchronized(leaseMonitor) {
                if (!closed) {
                    closed = true
                    val remaining = leases.getValue(versions) - 1
                    if (remaining == 0) leases.remove(versions) else leases[versions] = remaining
                }
            }
        }
    }

    internal data class RuntimeSnapshot(
        val json: String,
        val versions: Map<String, String>,
        val lease: AutoCloseable,
    )

    internal inner class ProfileCatalog internal constructor(val assets: List<DatAsset>) {
        fun available(asset: DatAsset?): Boolean =
            asset?.versions?.firstOrNull { it.id == asset.activeVersionId }?.let(store::present) == true

        fun validate(template: String): String {
            val config = snapshot(template, assets)
            native(JSONObject().put("Config", JSONObject(config)).put("Details", true))
            return config
        }

        fun runtime(template: String): RuntimeSnapshot {
            val config = validate(template)
            val versions = usedVersions(config)
            return RuntimeSnapshot(config, versions, lease(versions))
        }
    }

    internal suspend fun <T> withProfileCatalog(block: suspend (ProfileCatalog) -> T): T =
        withContext(io) { publication.withLock { block(ProfileCatalog(store.open())) } }

    internal suspend fun <T> coordinateRestore(block: suspend () -> T): T =
        withContext(io) { publication.withLock { block() } }
    private val mutableOperation = MutableStateFlow<DatOperation>(DatOperation.Idle)
    val operation = mutableOperation.asStateFlow()
    private val mutableCatalogChanges = MutableStateFlow(0L)
    internal val catalogChanges = mutableCatalogChanges.asStateFlow()

    suspend fun assets(): List<DatAssetStatus> = read { assets ->
        assets.map { asset ->
            val active = asset.versions.firstOrNull { it.id == asset.activeVersionId }
            val staged = asset.versions.firstOrNull { it.id == asset.stagedVersionId }
            val availability = when {
                active != null && !store.present(active) -> DatAvailability.MISSING
                staged != null && store.present(staged) -> DatAvailability.UPDATE_AVAILABLE
                active != null -> DatAvailability.READY
                else -> DatAvailability.NEEDS_IMPORT
            }
            DatAssetStatus(asset, availability, pinned(asset.id))
        }
    }

    suspend fun importDocument(
        uri: Uri,
        name: String,
        type: DatType? = null,
        assetId: String? = null,
        expectedSha256: String? = null,
        sourceVersion: String? = null,
    ): DatAsset = change(assetId, staging = true) { assets ->
        if (uri.scheme != "content") throw DatException(DatError.InvalidRequest)
        val existing = assetId?.let { assets.asset(it) }
        val expected = normalizeHash(expectedSha256)
        mutableOperation.value = DatOperation.Importing
        val stage = store.versions.resolve("stage.dat")
        val input = runInterruptible { app.contentResolver.openInputStream(uri) } ?: throw DatException(DatError.Missing)
        val copied = input.use { copy(it, stage, null, assets, false) }
        val detected = validate(stage, existing?.type ?: type, copied, expected)
        val asset = existing ?: DatAsset(
            id = newId(),
            name = validatedName(name),
            type = detected.first,
            source = DatSource.DOCUMENT,
            createdAt = now(),
        )
        publishCandidate(assets, asset, stage, copied, detected.second, null, sourceVersion, activate = true)
    }

    suspend fun addUrl(
        name: String,
        type: DatType,
        url: String,
        expectedSha256: String? = null,
    ): DatAsset = change { assets ->
        val asset = DatAsset(
            id = newId(),
            name = validatedName(name),
            type = type,
            source = DatSource.HTTPS,
            url = DatDownloader.validatedUrl(url).toString(),
            createdAt = now(),
            expectedSha256 = normalizeHash(expectedSha256),
        )
        publish(assets + asset)
        asset
    }

    suspend fun checkUpdate(assetId: String): DatAsset = fetch(assetId, activate = false)

    suspend fun update(assetId: String, expectedSha256: String? = null, sourceVersion: String? = null): DatAsset =
        fetch(assetId, activate = true, expectedSha256, sourceVersion)

    internal suspend fun updateAutomatically(id: String, revision: String): Unit = supervisorScope {
        val fetch = automaticControl.withLock {
            if (automaticFetch?.second?.isCompleted == false) throw DatException(DatError.Conflict)
            async(start = CoroutineStart.LAZY) { fetch(id, activate = true, revision = revision) }.also {
                automaticFetch = id to it
                it.start()
            }
        }
        try {
            fetch.await()
        } catch (_: CancellationException) {
            // A catalog edit can cancel just the fetch. WorkManager cancellation still propagates.
            currentCoroutineContext().ensureActive()
        } catch (failure: DatException) {
            if (failure.code != DatError.Cancelled) throw failure
        } finally {
            withContext(NonCancellable) {
                automaticControl.withLock {
                    if (automaticFetch?.second === fetch) automaticFetch = null
                }
            }
        }
    }

    private suspend fun <T> reviseAutomaticSchedule(id: String, edit: suspend () -> T): T =
        automaticControl.withLock {
            automaticFetch?.takeIf { it.first == id }?.second?.cancelAndJoin()
            edit()
        }

    private fun requireAutomaticRevision(asset: DatAsset?, revision: String) {
        if (asset?.automaticRevision != revision) throw DatException(DatError.Cancelled)
    }

    private fun requireCurrentRoute(route: GeoDatTransport.Snapshot) {
        try {
            route.requireCurrent()
        } catch (_: IOException) {
            throw DatException(DatError.NetworkUnavailable)
        }
    }

    private suspend fun fetch(
        id: String,
        activate: Boolean,
        expectedSha256: String? = null,
        sourceVersion: String? = null,
        revision: String? = null,
    ): DatAsset = change(id, checkingUpdate = true, staging = true) { assets ->
        if (revision != null) requireAutomaticRevision(assets.find { it.id == id }, revision)
        val asset = assets.asset(id)
        val source = asset.url ?: throw DatException(DatError.InvalidRequest)
        val expected = normalizeHash(expectedSha256) ?: asset.expectedSha256
        val previous = asset.versions.firstOrNull {
            it.id == asset.activeVersionId && (expected == null || expected == it.sha256) && store.present(it)
        }
        val stage = store.versions.resolve("stage.dat")
        var stats: Copied? = null
        var response: DatResponse? = null
        mutableOperation.value = DatOperation.Downloading(0, null)
        val route = GeoDatTransport.snapshot()
        val beforePublish: () -> Unit = {
            if (revision != null) {
                requireAutomaticRevision(store.open().find { it.id == id }, revision)
                requireCurrentRoute(route)
            }
        }
        val downloaded = downloader.download(source, previous, route) { stream, headers ->
            Files.deleteIfExists(stage)
            stats = copy(stream, stage, headers.length, assets, true)
            response = headers
        }
        val checked = asset.copy(checkedAt = now(), lastError = null, lastCheckError = null)
        if (!downloaded) {
            verify(checkNotNull(previous))
            val unchanged = checked.copy(lastCheckResult = DatCheckResult.Unchanged)
            publication.withLock {
                beforePublish()
                publish(assets.replace(unchanged))
            }
            return@change unchanged
        }
        val copied = checkNotNull(stats)
        val (_, metadata) = validate(stage, asset.type, copied, expected)
        publishCandidate(
            assets, checked, stage, copied, metadata, response, sourceVersion, activate,
            automatic = revision != null, beforePublish = beforePublish,
        )
    }

    suspend fun rename(id: String, name: String): DatAsset = change(id) { assets ->
        assets.asset(id).copy(name = validatedName(name)).also { publish(assets.replace(it)) }
    }

    suspend fun setUpdatePolicy(id: String, policy: DatUpdatePolicy): DatAsset {
        if (policy.intervalHours !in 1..8760) throw DatException(DatError.InvalidRequest)
        return reviseAutomaticSchedule(id) {
            change(id) { assets ->
                val asset = assets.asset(id)
                if (asset.source != DatSource.HTTPS && policy.automatic) throw DatException(DatError.InvalidRequest)
                if (asset.policy == policy) return@change asset
                asset.copy(policy = policy, scheduleRevision = newId()).also { publish(assets.replace(it)) }
            }
        }
    }

    suspend fun setUrl(id: String, url: String): DatAsset {
        val source = DatDownloader.validatedUrl(url).toString()
        return reviseAutomaticSchedule(id) {
            change(id) { assets ->
                val asset = assets.asset(id)
                if (asset.source != DatSource.HTTPS) throw DatException(DatError.InvalidRequest)
                if (source == asset.url) return@change asset
                val updated = asset.copy(
                    url = source,
                    scheduleRevision = newId(),
                    checkedAt = null,
                    lastCheckResult = null,
                    lastCheckError = null,
                    lastError = null,
                    versions = asset.versions.map { it.copy(etag = null, lastModified = null) },
                )
                publish(assets.replace(updated))
                updated
            }
        }
    }

    suspend fun selectVersion(id: String, versionId: String): DatAsset = change(id) { assets ->
        val asset = assets.asset(id)
        val version = asset.version(versionId)
        verify(version)
        compatibility(assets, asset, version)
        val updated = asset.copy(
            activeVersionId = version.id,
            stagedVersionId = asset.stagedVersionId.takeUnless { it == version.id },
            updatedAt = now(),
            lastError = null,
        )
        val retained = retain(updated, asset.activeVersionId.takeIf { it != version.id })
        publish(assets.replace(retained))
        retained
    }

    suspend fun deleteAsset(id: String) = reviseAutomaticSchedule(id) {
        change(id) { assets ->
            assets.asset(id)
            if (pinned(id).isNotEmpty() || templates().any { id in references(it) }) {
                throw DatException(DatError.AssetInUse)
            }
            publish(assets.filterNot { it.id == id })
        }
    }

    suspend fun deleteVersion(id: String, versionId: String) = change(id) { assets ->
        val asset = assets.asset(id)
        asset.version(versionId)
        if (versionId == asset.activeVersionId || versionId == asset.previousVersionId ||
            versionId in pinned(id)) {
            throw DatException(DatError.AssetInUse)
        }
        publish(assets.replace(asset.copy(
            stagedVersionId = asset.stagedVersionId.takeUnless { it == versionId },
            versions = asset.versions.filterNot { it.id == versionId },
        )))
    }

    suspend fun categories(
        id: String,
        versionId: String? = null,
        query: String = "",
        offset: Int = 0,
        pageSize: Int = 50,
        selector: String? = null,
    ): DatCategories = read { assets ->
        val asset = assets.asset(id)
        val version = asset.version(versionId ?: asset.activeVersionId)
        if (!store.present(version)) throw DatException(DatError.Missing)
        val result = native(JSONObject()
            .put("File", version.fileName).put("Type", asset.type.wireName)
            .put("Query", query).put("Offset", offset).put("Limit", pageSize).put("Selector", selector)
            .put("SHA256", version.sha256))
        val categories = result.optJSONArray("Categories") ?: JSONArray()
        val keys = result.optJSONArray("AttributeKeys") ?: JSONArray()
        DatCategories(
            List(categories.length()) { index ->
                val category = categories.getJSONObject(index)
                DatCategory(category.getString("Name"), category.getInt("RecordCount"))
            },
            result.getInt("Matches"),
            if (result.has("SelectedRecords")) result.getInt("SelectedRecords") else null,
            List(keys.length()) { keys.getString(it) },
            result.optBoolean("InverseMatch"),
            result.optBoolean("IPv4"),
            result.optBoolean("IPv6"),
        )
    }

    internal suspend fun runtimeConfig(template: String): String = read { assets ->
        val snapshot = snapshot(template, assets)
        synchronized(leaseMonitor) {
            for ((id, version) in usedVersions(snapshot)) {
                legacyPins.getOrPut(id) { mutableSetOf() }.add(version)
            }
        }
        snapshot
    }

    private fun usedVersions(snapshot: String): Map<String, String> {
        val used = JSONObject(snapshot).optJSONArray("Assets") ?: return emptyMap()
        return Collections.unmodifiableMap((0 until used.length()).associate { index ->
            val ref = used.getJSONObject(index)
            ref.getString("ID") to ref.getString("File").removeSuffix(".dat")
        })
    }

    private suspend fun publishCandidate(
        assets: List<DatAsset>,
        asset: DatAsset,
        stage: Path,
        copied: Copied,
        metadata: JSONObject,
        response: DatResponse?,
        sourceVersion: String?,
        activate: Boolean,
        automatic: Boolean = false,
        beforePublish: (() -> Unit)? = null,
    ): DatAsset = publication.withLock {
        if (sourceVersion != null && sourceVersion.length > 200) throw DatException(DatError.InvalidRequest)
        if (assets.size == MAX_ASSETS && assets.none { it.id == asset.id }) throw DatException(DatError.ResourceLimit)
        val duplicate = asset.versions.firstOrNull { it.sha256 == copied.hash && store.present(it) &&
            hash(store.path(it)) == it.sha256 }
        val version = duplicate?.copy(
            sourceVersion = sourceVersion ?: duplicate.sourceVersion,
            etag = if (response == null) duplicate.etag else response.etag,
            lastModified = if (response == null) duplicate.lastModified else response.lastModified,
        ) ?: DatVersion(
            newId(), asset.id, copied.hash, copied.size,
            metadata.getInt("CategoryCount"), metadata.getInt("RecordCount"), now(),
            sourceVersion, response?.etag, response?.lastModified,
        )
        if (duplicate == null) {
            currentCoroutineContext().ensureActive()
            Os.chmod(stage.toString(), 256) // 0400
            Files.move(stage, store.path(version), ATOMIC_MOVE)
            syncDirectory(store.versions)
        }
        compatibility(assets, asset, version)
        val active = if (activate) version.id else asset.activeVersionId
        val selectedChanged = active != asset.activeVersionId
        val staged = when {
            automatic && !selectedChanged -> asset.stagedVersionId
            activate || version.id == active -> null
            else -> version.id
        }
        val checkResult = when {
            beforePublish == null -> asset.lastCheckResult
            selectedChanged -> DatCheckResult.Updated
            version.id == active -> DatCheckResult.Unchanged
            else -> DatCheckResult.Available
        }
        val updated = retain(asset.copy(
            activeVersionId = active,
            stagedVersionId = staged,
            updatedAt = if (activate && (beforePublish == null || selectedChanged)) now() else asset.updatedAt,
            lastSuccessfulUpdateAt = if (beforePublish != null && selectedChanged) now() else asset.lastSuccessfulUpdateAt,
            lastCheckResult = checkResult,
            versions = listOf(version) + asset.versions.filterNot { it.id == version.id },
            lastError = null,
        ), asset.activeVersionId.takeIf { it != active })
        beforePublish?.invoke()
        publish(assets.replace(updated))
        updated
    }

    private suspend fun compatibility(assets: List<DatAsset>, asset: DatAsset, version: DatVersion) {
        mutableOperation.value = DatOperation.CheckingCompatibility
        for (template in templates()) {
            if (asset.id !in references(template, enabledOnly = true)) continue
            val candidate = asset.copy(activeVersionId = version.id, versions = listOf(version) + asset.versions)
            val config = snapshot(template, assets.replace(candidate))
            native(JSONObject().put("Config", JSONObject(config)))
            currentCoroutineContext().ensureActive()
        }
    }

    private suspend fun templates(): List<String> {
        val configured = profiles.templates()
        if (!BuildConfig.DEBUG) return configured
        val debugProfile = app.noBackupFilesDir.toPath().resolve("geo-routing-v1.json")
        if (Files.notExists(debugProfile, NOFOLLOW_LINKS)) return configured
        val raw = boundedRead(debugProfile, MAX_CONFIG)
        return if (datProfileVersion(raw) == 1) configured
        else configured + raw
    }

    private fun references(template: String, enabledOnly: Boolean = false): Set<String> {
        val query = if (enabledOnly) "enabled-references" else "references"
        val refs = native(JSONObject().put("Template", template).put("Query", query))
            .optJSONArray("References") ?: JSONArray()
        return (0 until refs.length()).mapTo(mutableSetOf()) { refs.getString(it) }
    }

    private fun snapshot(template: String, assets: List<DatAsset>): String {
        val refs = JSONArray()
        for (asset in assets) {
            val version = asset.versions.firstOrNull { it.id == asset.activeVersionId } ?: continue
            if (store.present(version)) {
                refs.put(JSONObject().put("ID", asset.id).put("File", version.fileName)
                    .put("Type", asset.type.wireName).put("SHA256", version.sha256))
            }
        }
        return native(JSONObject().put("Template", template).put("Assets", refs)).getString("Snapshot")
    }

    private fun retain(asset: DatAsset, previousActive: String?): DatAsset {
        val protected = pinned(asset.id) + listOfNotNull(asset.activeVersionId, asset.stagedVersionId)
        val previous = previousActive ?: asset.previousVersionId.takeUnless { it == asset.activeVersionId }
        val kept = protected + listOfNotNull(previous)
        return asset.copy(previousVersionId = previous, versions = asset.versions.filter { it.id in kept })
    }

    private suspend fun verify(version: DatVersion) {
        if (!store.present(version)) throw DatException(DatError.Missing)
        if (hash(store.path(version)) != version.sha256) throw DatException(DatError.HashMismatch)
    }

    private suspend fun hash(file: Path): String {
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(file, NOFOLLOW_LINKS).use { stream ->
            val buffer = ByteArray(64 * 1024)
            var size = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = stream.read(buffer)
                if (count < 0) break
                size += count
                if (size > MAX_DAT_SIZE) throw DatException(DatError.ResourceLimit)
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().hex()
    }

    private data class Copied(val size: Long, val hash: String)

    private suspend fun copy(
        input: InputStream,
        stage: Path,
        length: Long?,
        assets: List<DatAsset>,
        remote: Boolean,
    ): Copied {
        val used = assets.flatMap { it.versions }.sumOf { it.size }
        val free = StatFs(store.versions.toString()).availableBytes - 16 * 1024 * 1024
        val limit = minOf(MAX_DAT_SIZE, MAX_STORAGE - used, free)
        if (limit <= 0 || (length != null && length > limit)) {
            throw DatException(if (length != null && length > MAX_DAT_SIZE) DatError.ResourceLimit else DatError.StorageExhausted)
        }
        val digest = MessageDigest.getInstance("SHA-256")
        var size = 0L
        FileChannel.open(stage, WRITE, CREATE_NEW, NOFOLLOW_LINKS).use { output ->
            val bytes = ByteArray(64 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = if (remote) input.read(bytes) else runInterruptible { input.read(bytes) }
                if (count < 0) break
                size += count
                if (size > limit) throw DatException(if (limit == MAX_DAT_SIZE) DatError.ResourceLimit else DatError.StorageExhausted)
                if (length != null && size > length) throw DatException(DatError.InvalidLength)
                digest.update(bytes, 0, count)
                val buffer = ByteBuffer.wrap(bytes, 0, count)
                try {
                    while (buffer.hasRemaining()) output.write(buffer)
                } catch (_: IOException) {
                    throw DatException(DatError.StorageError)
                }
                if (remote) mutableOperation.value = DatOperation.Downloading(size, length)
            }
            if (length != null && length != size) throw DatException(DatError.InvalidLength)
            output.force(true)
        }
        return Copied(size, digest.digest().hex())
    }

    private suspend fun validate(stage: Path, type: DatType?, copied: Copied, expected: String?): Pair<DatType, JSONObject> {
        if (expected != null && expected != copied.hash) throw DatException(DatError.HashMismatch)
        if (copied.size == 0L) throw DatException(DatError.InvalidFormat)
        mutableOperation.value = DatOperation.Validating
        val metadata = native(JSONObject().put("File", stage.fileName.toString())
            .put("Type", type?.wireName).put("SHA256", copied.hash))
        currentCoroutineContext().ensureActive()
        return DatType.entries.first { it.wireName == metadata.getString("Type") } to metadata
    }

    private fun native(request: JSONObject): JSONObject {
        request.put("Directory", store.versions.toString())
        val bytes = request.toString().encodeToByteArray()
        if (bytes.size > MAX_CONFIG) throw DatException(DatError.ResourceLimit)
        val response = nativeRequest(bytes) ?: throw DatException(DatError.NativeUnavailable)
        val result = JSONObject(response.decodeToString(throwOnInvalidSequence = true))
        if (result.has("Error")) {
            throw DatException(
                DatError.valueOf(result.getString("Error")),
                ruleId = result.optString("RuleID").takeIf { it.isNotEmpty() },
                ruleIndex = result.optInt("RuleIndex", -1).takeIf { it >= 0 },
            )
        }
        return result
    }

    private suspend fun publish(assets: List<DatAsset>) {
        currentCoroutineContext().ensureActive()
        mutableOperation.value = DatOperation.Publishing
        store.publish(assets)
        mutableCatalogChanges.update { it + 1 }
    }

    private suspend fun <T> read(block: suspend (List<DatAsset>) -> T): T = withContext(io) {
        // A downloader can be staging a file between catalog transactions.
        val canClean = lock.tryLock()
        try {
            publication.withLock {
                val assets = store.open()
                if (canClean) store.clean(assets)
                block(assets)
            }
        } catch (failure: Exception) {
            throw typed(failure)
        } finally {
            if (canClean) lock.unlock()
        }
    }

    private suspend fun <T> change(
        id: String? = null,
        checkingUpdate: Boolean = false,
        staging: Boolean = false,
        block: suspend (List<DatAsset>) -> T,
    ): T = withContext(io) {
        if (!lock.tryLock()) throw DatException(DatError.Conflict)
        try {
            val assets = publication.withLock {
                store.open().also { store.clean(it) }
            }
            val result = if (staging) block(assets) else publication.withLock { block(assets) }
            mutableOperation.value = DatOperation.Ready
            result
        } catch (cancelled: CancellationException) {
            mutableOperation.value = DatOperation.Cancelled
            throw cancelled
        } catch (failure: Exception) {
            val error = typed(failure)
            if (error.code == DatError.Cancelled) throw error
            mutableOperation.value = DatOperation.Failed(error.code)
            if (id != null && error.code !in setOf(DatError.MetadataCorruption, DatError.AssetInUse)) {
                runCatching {
                    publication.withLock {
                        val assets = store.open()
                        val asset = assets.asset(id)
                        store.publish(assets.replace(asset.copy(
                            lastError = error.code,
                            checkedAt = if (checkingUpdate) now() else asset.checkedAt,
                            lastCheckResult = if (checkingUpdate) null else asset.lastCheckResult,
                            lastCheckError = if (checkingUpdate) error.code else asset.lastCheckError,
                        )))
                        mutableCatalogChanges.update { it + 1 }
                    }
                }
            }
            throw error
        } finally {
            runCatching { publication.withLock { store.clean(store.open()) } }
            lock.unlock()
        }
    }

    private fun typed(failure: Exception): DatException = when (failure) {
        is CancellationException -> throw failure
        is DatException -> failure
        is SecurityException, is AccessDeniedException -> DatException(DatError.PermissionDenied)
        is NoSuchFileException, is java.io.FileNotFoundException -> DatException(DatError.Missing)
        is JSONException, is IllegalArgumentException -> DatException(DatError.InvalidRequest)
        is ErrnoException -> DatException(if (failure.errno == OsConstants.ENOSPC) DatError.StorageExhausted else DatError.StorageError)
        is IOException -> DatException(DatError.StorageError)
        else -> throw failure
    }

    private fun List<DatAsset>.asset(id: String) = firstOrNull { it.id == id } ?: throw DatException(DatError.Missing)
    private fun DatAsset.version(id: String?) = versions.firstOrNull { it.id == id } ?: throw DatException(DatError.Missing)
    private fun List<DatAsset>.replace(asset: DatAsset) = filterNot { it.id == asset.id } + asset
    private fun validatedName(name: String) = name.trim().takeIf { it.isNotEmpty() && it.length <= 200 }
        ?: throw DatException(DatError.InvalidRequest)
    private fun normalizeHash(hash: String?) = hash?.lowercase()?.also {
        if (!datHash.matches(it)) throw DatException(DatError.InvalidRequest)
    }
    private fun ByteArray.hex() = joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun newId() = UUID.randomUUID().toString()
    private fun now() = System.currentTimeMillis()
}
