package com.zaneschepke.wireguardautotunnel.data.geodata

import kotlinx.serialization.Serializable

@Serializable
enum class DatType(val wireName: String) {
    GEOIP("geoip"),
    GEOSITE("geosite"),
}

@Serializable
enum class DatSource { DOCUMENT, HTTPS }

@Serializable
data class DatUpdatePolicy(
    val automatic: Boolean = false,
    val intervalHours: Int = 24,
    val unmeteredOnly: Boolean = true,
)

@Serializable
enum class DatCheckResult { Unchanged, Available, Updated }

@Serializable
data class DatVersion(
    val id: String,
    val assetId: String,
    val sha256: String,
    val size: Long,
    val categoryCount: Int,
    val recordCount: Int,
    val importedAt: Long,
    val sourceVersion: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
) {
    internal val fileName get() = "$id.dat"
}

@Serializable
data class DatAsset(
    val id: String,
    val name: String,
    val type: DatType,
    val source: DatSource,
    val url: String? = null,
    val createdAt: Long,
    val updatedAt: Long? = null,
    val checkedAt: Long? = null,
    val activeVersionId: String? = null,
    val stagedVersionId: String? = null,
    val previousVersionId: String? = null,
    val versions: List<DatVersion> = emptyList(),
    val policy: DatUpdatePolicy = DatUpdatePolicy(),
    val lastError: DatError? = null,
    val expectedSha256: String? = null,
    val scheduleRevision: String? = null,
    val lastCheckResult: DatCheckResult? = null,
    val lastCheckError: DatError? = null,
    val lastSuccessfulUpdateAt: Long? = null,
) {
    internal val automaticRevision: String?
        get() = if (policy.automatic && source == DatSource.HTTPS) scheduleRevision ?: id else null
}

enum class DatAvailability { NEEDS_IMPORT, READY, MISSING, UPDATE_AVAILABLE }

data class DatAssetStatus(val asset: DatAsset, val availability: DatAvailability, val runtimeVersions: Set<String>)

enum class DatError {
    InvalidRequest, InvalidFormat, WrongType, ChooseType, MalformedProtobuf, ResourceLimit,
    CategoryNotFound, InvalidSelector, IncompatibleProfile, HashMismatch, Missing, StorageExhausted,
    PermissionDenied, NetworkUnavailable, Timeout, TlsError, HttpError, UnsafeSource, InvalidLength,
    AssetInUse, MetadataCorruption, Conflict, StorageError, NativeUnavailable, Cancelled,
}

class DatException(
    val code: DatError,
    val httpStatus: Int? = null,
    val ruleId: String? = null,
    val ruleIndex: Int? = null,
) : Exception(code.name)

sealed interface DatOperation {
    data object Idle : DatOperation
    data object Importing : DatOperation
    data class Downloading(val received: Long, val length: Long?) : DatOperation
    data object Validating : DatOperation
    data object CheckingCompatibility : DatOperation
    data object Publishing : DatOperation
    data object Ready : DatOperation
    data object Cancelled : DatOperation
    data class Failed(val code: DatError) : DatOperation
}

data class DatCategory(val name: String, val recordCount: Int)

data class DatCategories(
    val categories: List<DatCategory>,
    val matches: Int,
    val selectedRecords: Int?,
    val attributeKeys: List<String>,
    val inverseMatch: Boolean,
    val ipv4: Boolean,
    val ipv6: Boolean,
)
