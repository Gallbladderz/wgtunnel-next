package com.zaneschepke.wireguardautotunnel.data.geodata

import android.system.Os
import android.system.OsConstants
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.CREATE_NEW
import java.nio.file.StandardOpenOption.WRITE
import java.nio.ByteBuffer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.json.JSONObject

internal const val MAX_DAT_SIZE = 128L * 1024 * 1024
internal const val MAX_STORAGE = 512L * 1024 * 1024
internal const val MAX_ASSETS = 16
internal const val MAX_CONFIG = 256 * 1024
private const val MAX_CATALOG = 512 * 1024
private const val MAX_VERSIONS = 8
internal val datHash = Regex("[0-9a-f]{64}")
private val datId = Regex("[0-9a-f]{8}(-[0-9a-f]{4}){3}-[0-9a-f]{12}")

@Serializable
internal data class Catalog(val schema: Int, val assets: List<DatAsset>)

internal class DatCatalog(private val root: Path) {
    val versions: Path = root.resolve("versions")
    val catalog: Path = root.resolve("catalog.json")
    private val candidate = root.resolve("catalog.pending")

    fun open(): List<DatAsset> {
        initializeDirectory(root)
        initializeDirectory(versions)
        if (Files.notExists(catalog, NOFOLLOW_LINKS)) return emptyList()
        if (!Files.isRegularFile(catalog, NOFOLLOW_LINKS)) throw DatException(DatError.MetadataCorruption)
        return try {
            val contents = boundedRead(catalog, MAX_CATALOG)
            val decoded = Json.decodeFromString<Catalog>(contents)
            if (decoded.schema != 1) throw DatException(DatError.MetadataCorruption)
            validate(decoded.assets)
            decoded.assets
        } catch (_: IllegalArgumentException) {
            throw DatException(DatError.MetadataCorruption)
        }
    }

    fun path(version: DatVersion): Path = versions.resolve(version.fileName)

    fun present(version: DatVersion): Boolean {
        val file = path(version)
        return Files.isRegularFile(file, NOFOLLOW_LINKS) && Files.size(file) == version.size
    }

    fun publish(assets: List<DatAsset>) {
        validate(assets)
        val bytes = Json.encodeToString(Catalog(1, assets)).encodeToByteArray()
        if (bytes.size > MAX_CATALOG) throw DatException(DatError.ResourceLimit)
        Files.deleteIfExists(candidate)
        FileChannel.open(candidate, WRITE, CREATE_NEW, NOFOLLOW_LINKS).use { output ->
            val buffer = ByteBuffer.wrap(bytes)
            while (buffer.hasRemaining()) output.write(buffer)
            output.force(true)
        }
        Files.move(candidate, catalog, ATOMIC_MOVE, REPLACE_EXISTING)
        syncDirectory(root)
    }

    fun clean(assets: List<DatAsset>) {
        // Make the observed catalog rename durable before pruning older files.
        syncDirectory(root)
        Files.deleteIfExists(candidate)
        val retained = assets.flatMap { it.versions }.mapTo(mutableSetOf()) { it.fileName }
        Files.newDirectoryStream(versions).use { files ->
            for (file in files) {
                val name = file.fileName.toString()
                if (name !in retained &&
                    (name == "stage.dat" || (name.endsWith(".dat") && datId.matches(name.removeSuffix(".dat"))))) {
                    if (!Files.isDirectory(file, NOFOLLOW_LINKS)) Files.deleteIfExists(file)
                }
            }
        }
    }

    private fun validate(assets: List<DatAsset>) {
        if (assets.size > MAX_ASSETS) throw DatException(DatError.ResourceLimit)
        val ids = mutableSetOf<String>()
        val versionIds = mutableSetOf<String>()
        var storage = 0L
        for (asset in assets) {
            if (!datId.matches(asset.id) || !ids.add(asset.id) || asset.name.isBlank() ||
                asset.name.length > 200 || asset.versions.size > MAX_VERSIONS ||
                asset.policy.intervalHours !in 1..8760 ||
                asset.scheduleRevision?.let { !datId.matches(it) } == true ||
                (asset.source == DatSource.HTTPS) != (asset.url != null) ||
                asset.expectedSha256?.let { !datHash.matches(it) } == true ||
                (asset.activeVersionId != null && asset.activeVersionId == asset.stagedVersionId) ||
                listOfNotNull(asset.activeVersionId, asset.stagedVersionId, asset.previousVersionId)
                    .any { id -> asset.versions.none { it.id == id } } ||
                asset.previousVersionId != null && asset.previousVersionId == asset.activeVersionId) {
                throw DatException(DatError.MetadataCorruption)
            }
            asset.url?.let { DatDownloader.validatedUrl(it) }
            for (version in asset.versions) {
                if (!datId.matches(version.id) || !versionIds.add(version.id) ||
                    version.assetId != asset.id || !datHash.matches(version.sha256) ||
                    version.size !in 1..MAX_DAT_SIZE || version.categoryCount !in 1..16_384 ||
                    version.recordCount !in 1..2_000_000 ||
                    listOfNotNull(version.etag, version.lastModified).any { header ->
                        header.length > 512 || header.any { it !in ' '..'~' }
                    }) throw DatException(DatError.MetadataCorruption)
                storage += version.size
            }
        }
        if (storage > MAX_STORAGE) throw DatException(DatError.ResourceLimit)
    }

    private fun initializeDirectory(path: Path) {
        if (Files.notExists(path, NOFOLLOW_LINKS)) {
            Files.createDirectory(path)
            syncDirectory(path.parent)
        }
        if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw DatException(DatError.PermissionDenied)
    }
}

internal fun syncDirectory(path: Path) {
    if (!Files.isDirectory(path, NOFOLLOW_LINKS)) throw DatException(DatError.PermissionDenied)
    val descriptor = Os.open(path.toString(), OsConstants.O_RDONLY or OsConstants.O_NOFOLLOW, 0)
    try {
        if (!OsConstants.S_ISDIR(Os.fstat(descriptor).st_mode)) throw DatException(DatError.PermissionDenied)
        Os.fsync(descriptor)
    } finally {
        Os.close(descriptor)
    }
}

internal fun boundedRead(file: Path, limit: Int): String {
    if (!Files.isRegularFile(file, NOFOLLOW_LINKS)) throw DatException(DatError.PermissionDenied)
    return Files.newInputStream(file, NOFOLLOW_LINKS).use { stream ->
        val bytes = ByteArray(limit + 1)
        var size = 0
        while (size < bytes.size) {
            val count = stream.read(bytes, size, bytes.size - size)
            if (count < 0) break
            size += count
        }
        if (size > limit) throw DatException(DatError.ResourceLimit)
        bytes.decodeToString(endIndex = size, throwOnInvalidSequence = true)
    }
}

internal fun datProfileVersion(raw: String): Int {
    val config = JSONObject(raw)
    val key = config.keys().asSequence().firstOrNull { it.equals("version", ignoreCase = true) }
    return if (key == null) 0 else config.optInt(key)
}
