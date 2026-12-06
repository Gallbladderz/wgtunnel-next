package com.zaneschepke.wireguardautotunnel.data.repository

import androidx.room.withTransaction
import com.wgtunnel.backend.model.GeoRoutingLease
import com.wgtunnel.backend.model.GeoRoutingState
import com.zaneschepke.wireguardautotunnel.data.AppDatabase
import com.zaneschepke.wireguardautotunnel.data.dao.StoredRoutingProfile
import com.zaneschepke.wireguardautotunnel.data.entity.RoutingProfileEntity
import com.zaneschepke.wireguardautotunnel.data.entity.RoutingRuleEntity
import com.zaneschepke.wireguardautotunnel.data.entity.TunnelConfig
import com.zaneschepke.wireguardautotunnel.data.entity.TunnelRoutingEntity
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAsset
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatProfileReferences
import com.zaneschepke.wireguardautotunnel.domain.model.InverseMatchMode
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAction
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingAttributes
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfile
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfileDraft
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRuleType
import com.zaneschepke.wireguardautotunnel.domain.model.TunnelRoutingAssociation
import com.zaneschepke.wireguardautotunnel.domain.model.UnknownDomainPolicy
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.serialization.json.Json
import org.json.JSONArray
import org.json.JSONObject

enum class RoutingProfileError {
    NotFound, Conflict, InUse, Invalid, MissingAsset, MissingCategory, IncompatibleAsset,
    UnsupportedConfiguration, ResourceLimit, LedgerUnavailable, Failed,
}

class RoutingProfileException(
    val code: RoutingProfileError,
    val profileId: String? = null,
    val ruleId: String? = null,
    val ruleIndex: Int? = null,
    val assetId: String? = null,
    val nativeCode: DatError? = null,
) : Exception(code.name)

data class RoutingDependency(
    val assetId: String,
    val type: RoutingRuleType,
    val ruleId: String,
    val enabled: Boolean,
    val versionId: String?,
    val available: Boolean,
)

sealed interface RoutingProfileValidation {
    data object Validating : RoutingProfileValidation
    data object Ready : RoutingProfileValidation
    data class Invalid(val error: RoutingProfileException) : RoutingProfileValidation
}

data class RoutingRuntimeRevision(
    val sessionId: String,
    val tunnelId: Int,
    val profileId: String,
    val revision: Long,
    val datVersions: Map<String, String>,
    val state: GeoRoutingState = GeoRoutingState.Preparing,
)

enum class RoutingRuntimeState { Preparing, WaitingForNetwork, Reconnecting, Blocked, Active, PendingRestart }

data class RoutingRuntimeStatus(val revision: RoutingRuntimeRevision, val pendingRestart: Boolean) {
    val state: RoutingRuntimeState
        get() = when (revision.state) {
            GeoRoutingState.Preparing -> RoutingRuntimeState.Preparing
            GeoRoutingState.WaitingForNetwork -> RoutingRuntimeState.WaitingForNetwork
            GeoRoutingState.Reconnecting -> RoutingRuntimeState.Reconnecting
            GeoRoutingState.Blocked -> RoutingRuntimeState.Blocked
            GeoRoutingState.Active -> if (pendingRestart) RoutingRuntimeState.PendingRestart else RoutingRuntimeState.Active
        }
}

/** Explicit test-network exceptions used only by the debug runtime entry point. */
internal data class RoutingLabNetwork(val vpn: List<String>, val direct: List<String>)

internal sealed interface RoutingSelection {
    data object Unconfigured : RoutingSelection
    data object Disabled : RoutingSelection
    data class Saved(val json: String, val lease: GeoRoutingLease) : RoutingSelection
}

/** Profile publication and DAT publication share the DAT manager's catalog lock. */
class RoomRoutingProfileRepository(
    private val database: AppDatabase,
    private val datAssets: DatAssetManager,
) {
    private val dao = database.routingProfileDao()
    private val mutableRuntime = MutableStateFlow<List<RoutingRuntimeRevision>>(emptyList())
    val runtimeRevisions = mutableRuntime.asStateFlow()

    fun observeProfiles() = dao.observe().map { rows -> rows.map { it.domain() } }
    fun observeRules(id: String) = dao.observe(id).map { it?.domain()?.rules }
    fun observeAssociation(tunnelId: Int) = dao.observeAssociation(tunnelId).map { it?.domain() }
    suspend fun get(id: String) = dao.get(id)?.domain()
    suspend fun usage(id: String) = dao.usage(id).map { it.domain() }

    suspend fun create(name: String) = save(RoutingProfileDraft(name))
    suspend fun rename(id: String, revision: Long, name: String) = edit(id, revision) { copy(name = name) }

    suspend fun duplicate(id: String, revision: Long, name: String): RoutingProfile {
        val source = draft(id, revision)
        return save(source.copy(
            id = newId(),
            baseRevision = null,
            name = name,
            rules = source.rules.map { it.copy(id = newId()) },
        ))
    }

    suspend fun delete(id: String, revision: Long) = datAssets.withProfileCatalog {
        database.withTransaction {
            val current = dao.header(id) ?: fail(RoutingProfileError.NotFound, id)
            if (current.revision != revision) fail(RoutingProfileError.Conflict, id)
            if (dao.usage(id).isNotEmpty() || runtimeRevisions.value.any { it.profileId == id }) {
                fail(RoutingProfileError.InUse, id)
            }
            dao.delete(id)
        }
    }

    suspend fun addRule(id: String, revision: Long, rule: RoutingRule) =
        edit(id, revision) { copy(rules = rules + rule) }

    suspend fun editRule(id: String, revision: Long, rule: RoutingRule) =
        edit(id, revision) { copy(rules = rules.toMutableList().apply { set(indexOfRule(rule.id), rule) }) }

    suspend fun deleteRule(id: String, revision: Long, ruleId: String) =
        edit(id, revision) { copy(rules = rules.toMutableList().apply { removeAt(indexOfRule(ruleId)) }) }

    suspend fun setRuleEnabled(id: String, revision: Long, ruleId: String, enabled: Boolean) =
        edit(id, revision) {
            val index = indexOfRule(ruleId)
            copy(rules = rules.toMutableList().apply { set(index, get(index).copy(enabled = enabled)) })
        }

    suspend fun moveRule(id: String, revision: Long, ruleId: String, position: Int) =
        edit(id, revision) {
            if (position !in rules.indices) fail(RoutingProfileError.Invalid, id)
            copy(rules = rules.toMutableList().apply { add(position, removeAt(indexOfRule(ruleId))) })
        }

    suspend fun replaceRules(id: String, revision: Long, rules: List<RoutingRule>) =
        edit(id, revision) { copy(rules = rules) }

    suspend fun setDefaultAction(id: String, revision: Long, action: RoutingAction) =
        edit(id, revision) { copy(defaultAction = action) }

    suspend fun setUnknownDomainPolicy(id: String, revision: Long, policy: UnknownDomainPolicy) =
        edit(id, revision) { copy(unknownDomainPolicy = policy) }

    suspend fun setInverseMatchMode(id: String, revision: Long, mode: InverseMatchMode) =
        edit(id, revision) { copy(inverseMatchMode = mode) }

    suspend fun validate(draft: RoutingProfileDraft) = datAssets.withProfileCatalog { catalog ->
        catalog.checkProfile(draft.snapshot())
    }

    fun validation(draft: RoutingProfileDraft) = flow {
        emit(RoutingProfileValidation.Validating)
        val state = try {
            validate(draft)
            RoutingProfileValidation.Ready
        } catch (failure: RoutingProfileException) {
            RoutingProfileValidation.Invalid(failure)
        } catch (failure: DatException) {
            RoutingProfileValidation.Invalid(RoutingProfileException(
                RoutingProfileError.Failed, draft.id, nativeCode = failure.code,
            ))
        }
        emit(state)
    }

    suspend fun save(draft: RoutingProfileDraft): RoutingProfile = datAssets.withProfileCatalog { catalog ->
        catalog.persist(draft.snapshot())
    }

    private suspend fun DatAssetManager.ProfileCatalog.persist(draft: RoutingProfileDraft): RoutingProfile {
        val current = dao.header(draft.id)
        if (draft.baseRevision != current?.revision) fail(RoutingProfileError.Conflict, draft.id)
        if (current == null && dao.count() >= MAX_PROFILES) fail(RoutingProfileError.ResourceLimit, draft.id)
        checkProfile(draft)
        currentCoroutineContext().ensureActive()
        draft.rules.map { it.id }.chunked(500).forEach { ids ->
            if (dao.foreignRuleCount(draft.id, ids) > 0) fail(RoutingProfileError.Conflict, draft.id)
        }
        return database.withTransaction {
            val now = System.currentTimeMillis()
            val profile = RoutingProfileEntity(
                draft.id, draft.name, draft.defaultAction.name, draft.unknownDomainPolicy.name,
                draft.inverseMatchMode.name, (current?.revision ?: 0) + 1, current?.createdAt ?: now, now,
            )
            if (current == null) dao.insert(profile) else dao.update(profile)
            dao.clearRules(draft.id)
            val rules = draft.rules.mapIndexed { position, rule ->
                RoutingRuleEntity(
                    rule.id, draft.id, position, rule.enabled, rule.type.name, rule.value,
                    rule.assetId, Json.encodeToString(rule.attributes), rule.action.name,
                )
            }
            dao.insertRules(rules)
            StoredRoutingProfile(profile, rules).domain()
        }
    }

    suspend fun assign(tunnelId: Int, profileId: String?) = updateAssociation(tunnelId) {
        copy(profileId = profileId)
    }

    suspend fun setEnabled(tunnelId: Int, enabled: Boolean) = updateAssociation(tunnelId) {
        copy(enabled = enabled)
    }

    suspend fun dependencies(id: String): List<RoutingDependency> = datAssets.withProfileCatalog { catalog ->
        val profile = get(id) ?: fail(RoutingProfileError.NotFound, id)
        profile.rules.mapNotNull { rule ->
            val assetId = rule.assetId ?: return@mapNotNull null
            val asset = catalog.assets.find { it.id == assetId && it.type.wireName == rule.type.wireName }
            val versionId = asset?.activeVersionId
            RoutingDependency(assetId, rule.type, rule.id, rule.enabled, versionId, catalog.available(asset))
        }
    }

    suspend fun exportProfile(id: String): ByteArray = datAssets.withProfileCatalog { catalog ->
        val profile = get(id)?.draft ?: fail(RoutingProfileError.NotFound, id)
        val dependencies = profile.rules.filter { it.assetId != null }.distinctBy { it.assetId }.map { rule ->
            val asset = catalog.assets.find { it.id == rule.assetId && it.type.wireName == rule.type.wireName }
            val version = asset?.versions?.find { it.id == asset.activeVersionId }
            if (asset == null || version == null || !catalog.available(asset)) {
                throw RoutingProfileException(RoutingProfileError.MissingAsset, id, rule.id, assetId = rule.assetId)
            }
            RoutingDependencyDescriptor(asset.id, rule.type, asset.name, version.sha256)
        }
        RoutingProfileTransfer.encode(RoutingProfileDocument(
            RoutingProfileTransfer.VERSION, profile.name, profile.rules, profile.defaultAction,
            profile.unknownDomainPolicy, profile.inverseMatchMode, dependencies,
        ))
    }

    /** Mapping keys are original export IDs. Every explicit selection is checked against type and SHA. */
    suspend fun importProfile(bytes: ByteArray, mapping: Map<String, String> = emptyMap()): RoutingProfileImport =
        datAssets.withProfileCatalog { catalog ->
            val document = RoutingProfileTransfer.decode(bytes)
            val draft = document.draft()
            checkDraft(draft)
            if (mapping.keys.any { key -> document.dependencies.none { it.assetId == key } }) {
                fail(RoutingProfileError.Invalid)
            }
            val resolved = mutableMapOf<String, String>()
            val missing = document.dependencies.filter { dependency ->
                val asset = catalog.assets.find {
                    it.id == (mapping[dependency.assetId] ?: dependency.assetId) &&
                        it.type.wireName == dependency.type.wireName && catalog.available(it) &&
                        it.versions.any { version ->
                            version.id == it.activeVersionId && version.sha256 == dependency.sha256
                        }
                }
                if (asset != null) resolved[dependency.assetId] = asset.id
                asset == null
            }
            if (missing.isNotEmpty()) return@withProfileCatalog RoutingProfileImport.Unresolved(missing)
            val remapped = draft.copy(rules = draft.rules.map { rule ->
                rule.copy(id = newId(), assetId = rule.assetId?.let(resolved::getValue))
            })
            RoutingProfileImport.Imported(catalog.persist(remapped.snapshot()))
        }

    suspend fun runtimeStatus(tunnelId: Int): RoutingRuntimeStatus? = datAssets.withProfileCatalog { catalog ->
        val active = runtimeRevisions.value.lastOrNull { it.tunnelId == tunnelId } ?: return@withProfileCatalog null
        val association = dao.association(tunnelId)
        val pending = association?.enabled != true || association.profileId != active.profileId ||
            dao.header(active.profileId)?.revision != active.revision ||
            active.datVersions.any { (assetId, versionId) ->
                catalog.assets.none { it.id == assetId && it.activeVersionId == versionId && catalog.available(it) }
            }
        RoutingRuntimeStatus(active, pending)
    }

    internal suspend fun prepareRuntime(
        tunnelId: Int,
        supported: Boolean,
        requireSaved: Boolean,
        initializeLedger: Boolean,
        labNetwork: RoutingLabNetwork? = null,
    ): RoutingSelection {
        var prepared: RoutingSelection.Saved? = null
        try {
            return datAssets.withProfileCatalog { catalog ->
                val association = dao.association(tunnelId)
                if (association?.enabled != true) {
                    if (initializeLedger || (requireSaved && association == null)) {
                        fail(RoutingProfileError.NotFound, association?.profileId)
                    }
                    return@withProfileCatalog if (association == null) RoutingSelection.Unconfigured else RoutingSelection.Disabled
                }
                if (!supported) fail(RoutingProfileError.UnsupportedConfiguration, association.profileId)
                val profile = association.profileId?.let { get(it) }
                    ?: fail(RoutingProfileError.NotFound, association.profileId)
                currentCoroutineContext().ensureActive()
                val snapshot = catalog.runtimeProfile(profile.draft, initializeLedger, labNetwork)
                val revision = RoutingRuntimeRevision(newId(), tunnelId, profile.id, profile.revision, snapshot.versions)
                val lease = object : GeoRoutingLease {
                    private val closed = AtomicBoolean()

                    override fun updateState(state: GeoRoutingState) {
                        mutableRuntime.update { entries ->
                            entries.map {
                                if (it.sessionId == revision.sessionId && it.state != state) it.copy(state = state) else it
                            }
                        }
                    }

                    override fun close() {
                        if (closed.compareAndSet(false, true)) {
                            snapshot.lease.close()
                            mutableRuntime.update { current -> current.filterNot { it.sessionId == revision.sessionId } }
                        }
                    }
                }
                RoutingSelection.Saved(snapshot.json, lease).also {
                    prepared = it
                    mutableRuntime.update { current -> current + revision }
                }
            }
        } catch (failure: Throwable) {
            prepared?.lease?.close()
            throw failure
        }
    }

    private suspend fun updateAssociation(
        tunnelId: Int,
        transform: TunnelRoutingEntity.() -> TunnelRoutingEntity,
    ): TunnelRoutingAssociation = datAssets.withProfileCatalog { catalog ->
        database.withTransaction {
            val tunnel = database.tunnelConfigDoa().getById(tunnelId.toLong())
            if (tunnel == null || tunnel.name == TunnelConfig.GLOBAL_CONFIG_NAME) fail(RoutingProfileError.NotFound)
            val next = (dao.association(tunnelId) ?: TunnelRoutingEntity(tunnelId, null, false)).transform()
            val profile = next.profileId?.let { get(it) ?: fail(RoutingProfileError.NotFound, it) }
            if (next.enabled) catalog.checkProfile(profile?.draft ?: fail(RoutingProfileError.NotFound))
            dao.upsert(next)
            next.domain()
        }
    }

    private suspend fun draft(id: String, revision: Long): RoutingProfileDraft {
        val profile = get(id) ?: fail(RoutingProfileError.NotFound, id)
        if (profile.revision != revision) fail(RoutingProfileError.Conflict, id)
        return profile.draft
    }

    private suspend fun edit(id: String, revision: Long, update: RoutingProfileDraft.() -> RoutingProfileDraft) =
        save(draft(id, revision).update())

    private fun RoutingProfileDraft.indexOfRule(id: String): Int =
        rules.indexOfFirst { it.id == id }.takeIf { it >= 0 }
            ?: throw RoutingProfileException(RoutingProfileError.NotFound, this.id, id)

    private fun DatAssetManager.ProfileCatalog.checkProfile(draft: RoutingProfileDraft) {
        checkDraft(draft)
        checkAssets(draft)
        compile(draft) { validate(draft.template()) }
    }

    private fun DatAssetManager.ProfileCatalog.runtimeProfile(
        draft: RoutingProfileDraft,
        initializeLedger: Boolean,
        labNetwork: RoutingLabNetwork?,
    ): DatAssetManager.RuntimeSnapshot {
        checkDraft(draft)
        checkAssets(draft)
        return compile(draft) { runtime(draft.template(initializeLedger, labNetwork)) }
    }

    private fun DatAssetManager.ProfileCatalog.checkAssets(draft: RoutingProfileDraft) {
        draft.rules.forEachIndexed { index, rule ->
            val assetId = rule.assetId ?: return@forEachIndexed
            val asset = assets.find { it.id == assetId }
            val error = when {
                asset != null && asset.type.wireName != rule.type.wireName -> RoutingProfileError.IncompatibleAsset
                rule.enabled && !available(asset) -> RoutingProfileError.MissingAsset
                else -> return@forEachIndexed
            }
            throw RoutingProfileException(error, draft.id, rule.id, index, assetId)
        }
    }

    private fun <T> compile(draft: RoutingProfileDraft, check: () -> T): T = try {
        check()
    } catch (failure: DatException) {
        val code = when (failure.code) {
            DatError.Missing -> RoutingProfileError.MissingAsset
            DatError.CategoryNotFound -> RoutingProfileError.MissingCategory
            DatError.WrongType, DatError.HashMismatch -> RoutingProfileError.IncompatibleAsset
            DatError.ResourceLimit -> RoutingProfileError.ResourceLimit
            DatError.InvalidRequest, DatError.InvalidFormat, DatError.InvalidSelector,
            DatError.IncompatibleProfile -> RoutingProfileError.Invalid
            else -> RoutingProfileError.Failed
        }
        throw RoutingProfileException(
            code, draft.id, failure.ruleId, failure.ruleIndex,
            failure.ruleIndex?.let { draft.rules.getOrNull(it)?.assetId }, failure.code,
        )
    }

    private fun checkDraft(draft: RoutingProfileDraft) {
        if (!isUuid(draft.id) || draft.name.isBlank() || draft.name.length > MAX_NAME) {
            fail(RoutingProfileError.Invalid, draft.id)
        }
        if (draft.rules.size > MAX_RULES || draft.rules.mapNotNull { it.assetId }.toSet().size > MAX_DEPENDENCIES) {
            fail(RoutingProfileError.ResourceLimit, draft.id)
        }
        val ids = HashSet<String>()
        draft.rules.forEachIndexed { index, rule ->
            val attributes = rule.attributes.require + rule.attributes.exclude
            if (!isUuid(rule.id) || !ids.add(rule.id) || rule.value.isBlank() ||
                rule.type.requiresAsset != (rule.assetId != null) || rule.assetId?.let { !isUuid(it) } == true ||
                (attributes.isNotEmpty() && rule.type != RoutingRuleType.GEOSITE)
            ) throw RoutingProfileException(RoutingProfileError.Invalid, draft.id, rule.id, index, rule.assetId)
            if (rule.value.length > MAX_RULE_VALUE || attributes.size > MAX_ATTRIBUTES ||
                attributes.any { it.length > MAX_ATTRIBUTE }
            ) throw RoutingProfileException(RoutingProfileError.ResourceLimit, draft.id, rule.id, index, rule.assetId)
        }
        // Leave space for JNI's JSON string envelope, escaping, and managed asset metadata.
        if (JSONObject().put("Template", draft.template()).toString().encodeToByteArray().size > MAX_TEMPLATE_REQUEST) {
            fail(RoutingProfileError.ResourceLimit, draft.id)
        }
    }

    companion object {
        internal const val MAX_PROFILES = 32
        internal const val MAX_RULES = 1024
        internal const val MAX_NAME = 200
        internal const val MAX_DEPENDENCIES = 16
        private const val MAX_RULE_VALUE = 2048
        private const val MAX_ATTRIBUTES = 32
        private const val MAX_ATTRIBUTE = 128
        private const val MAX_TEMPLATE_REQUEST = 224 * 1024
    }
}

internal fun roomDatProfileReferences(database: AppDatabase) = DatProfileReferences {
    database.routingProfileDao().all().map { it.domain().draft.template() }
}

internal fun RoutingProfileDraft.template(
    initializeLedger: Boolean = false,
    labNetwork: RoutingLabNetwork? = null,
): String {
    val ordered = JSONArray()
    for (rule in rules) {
        ordered.put(JSONObject()
            .put("ID", rule.id)
            .put("Enabled", rule.enabled)
            .put("Type", rule.type.wireName)
            .put("Value", rule.value)
            .put("AssetID", rule.assetId)
            .put("Action", rule.action.name)
            .put("Attributes", JSONObject()
                .put("Require", JSONArray(rule.attributes.require))
                .put("Exclude", JSONArray(rule.attributes.exclude))))
    }
    return JSONObject()
        .put("Version", 2)
        .put("Enabled", true)
        .put("InitializeLedger", initializeLedger)
        .put("PrivateVPN", labNetwork?.let { JSONArray(it.vpn) })
        .put("PrivateDirect", labNetwork?.let { JSONArray(it.direct) })
        .put("Profile", JSONObject()
            .put("ID", id)
            .put("Rules", ordered)
            .put("DefaultAction", defaultAction.name)
            .put("UnknownDomainPolicy", unknownDomainPolicy.name)
            .put("InverseMatchMode", inverseMatchMode.wireName))
        .toString()
}

private fun StoredRoutingProfile.domain(): RoutingProfile {
    val ordered = rules.sortedBy { it.position }.map {
        RoutingRule(
            RoutingRuleType.valueOf(it.type), it.value, RoutingAction.valueOf(it.action),
            it.enabled, it.assetId, Json.decodeFromString<RoutingAttributes>(it.attributes), it.id,
        )
    }
    return RoutingProfile(
        RoutingProfileDraft(
            profile.name, ordered, RoutingAction.valueOf(profile.defaultAction),
            UnknownDomainPolicy.valueOf(profile.unknownDomainPolicy), InverseMatchMode.valueOf(profile.inverseMatchMode),
            profile.id, profile.revision,
        ), profile.revision, profile.createdAt, profile.updatedAt,
    )
}

private fun TunnelRoutingEntity.domain() = TunnelRoutingAssociation(tunnelId, profileId, enabled)

private fun RoutingProfileDraft.snapshot() = copy(name = name.trim(), rules = rules.map { rule ->
    rule.copy(attributes = RoutingAttributes(rule.attributes.require.toList(), rule.attributes.exclude.toList()))
})

internal fun newId() = UUID.randomUUID().toString()

internal fun isUuid(id: String): Boolean =
    id.length == 36 && runCatching { UUID.fromString(id).toString() == id }.getOrDefault(false)

internal fun fail(code: RoutingProfileError, id: String? = null): Nothing = throw RoutingProfileException(code, id)
