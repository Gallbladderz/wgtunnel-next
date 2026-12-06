package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.core.orchestration.TunnelCoordinator
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetManager
import com.zaneschepke.wireguardautotunnel.data.geodata.DatAssetStatus
import com.zaneschepke.wireguardautotunnel.data.geodata.DatError
import com.zaneschepke.wireguardautotunnel.data.geodata.DatException
import com.zaneschepke.wireguardautotunnel.data.geodata.DatUpdatePolicy
import com.zaneschepke.wireguardautotunnel.data.repository.RoomRoutingProfileRepository
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingDependencyDescriptor
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileError
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileException
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileImport
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileTransfer
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingProfileDraft
import com.zaneschepke.wireguardautotunnel.domain.model.RoutingRule
import com.zaneschepke.wireguardautotunnel.domain.repository.TunnelRepository
import com.zaneschepke.wireguardautotunnel.service.ServiceManager
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class GeoRoutingViewModel(
    private val context: Context,
    val profiles: RoomRoutingProfileRepository,
    val dat: DatAssetManager,
    val coordinator: TunnelCoordinator,
    val tunnels: TunnelRepository,
    val service: ServiceManager,
) : ViewModel() {
    val profileList = profiles.observeProfiles()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    var assets by mutableStateOf<List<DatAssetStatus>?>(null)
        private set
    var failure by mutableStateOf<Exception?>(null)
        private set
    var busy by mutableStateOf(false)
        private set
    var cancellable by mutableStateOf(false)
        private set
    var unresolved by mutableStateOf<List<RoutingDependencyDescriptor>>(emptyList())
        private set
    var importPreview by mutableStateOf<RoutingProfileDraft?>(null)
        private set
    private var importBytes: ByteArray? = null
    private var operation: Job? = null

    init {
        viewModelScope.launch { dat.catalogChanges.collect { refreshAssets() } }
    }

    fun setDatUpdatePolicy(id: String, policy: DatUpdatePolicy) = run {
        dat.setUpdatePolicy(id, policy)
        refreshAssets()
    }

    fun setDatSource(id: String, url: String) = run {
        dat.setUrl(id, url)
        refreshAssets()
    }

    suspend fun refreshAssets() {
        try {
            assets = dat.assets()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            failure = error
        }
    }

    fun run(allowCancel: Boolean = false, action: suspend () -> Unit) {
        if (busy) return
        busy = true
        cancellable = allowCancel
        failure = null
        operation = viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                if (allowCancel) failure = DatException(DatError.Cancelled)
                throw cancelled
            } catch (error: Exception) {
                failure = error
            } finally {
                busy = false
                cancellable = false
            }
        }
    }

    fun cancel() {
        if (cancellable) operation?.cancel()
    }

    fun clearFailure() {
        failure = null
    }

    fun readProfile(uri: Uri) = run {
        discardImport()
        val bytes = withContext(Dispatchers.IO) {
            context.contentResolver.openInputStream(uri)?.use { input ->
                // Read one byte past the format limit so oversized documents are rejected.
                val output = java.io.ByteArrayOutputStream()
                val buffer = ByteArray(8192)
                while (output.size() <= RoutingProfileTransfer.MAX_BYTES) {
                    val count = input.read(buffer, 0, minOf(buffer.size, RoutingProfileTransfer.MAX_BYTES + 1 - output.size()))
                    if (count < 0) break
                    output.write(buffer, 0, count)
                }
                output.toByteArray()
            } ?: throw IOException()
        }
        importPreview = withContext(Dispatchers.Default) { RoutingProfileTransfer.decode(bytes).draft() }
        importBytes = bytes
    }

    fun discardImport() {
        importBytes = null
        importPreview = null
        unresolved = emptyList()
    }

    fun importProfile(mapping: Map<String, String>) = run {
        val bytes = importBytes ?: return@run
        when (val result = profiles.importProfile(bytes, mapping)) {
            is RoutingProfileImport.Imported -> discardImport()
            is RoutingProfileImport.Unresolved -> unresolved = result.dependencies
        }
    }

    fun exportProfile(id: String, uri: Uri) = run {
        val bytes = profiles.exportProfile(id)
        withContext(Dispatchers.IO) {
            context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: throw IOException()
        }
    }
}

internal class RoutingEditorViewModel(
    private val profiles: RoomRoutingProfileRepository,
    private val id: String?,
) : ViewModel() {
    var draft by mutableStateOf<RoutingProfileDraft?>(null)
        private set
    private var baseline by mutableStateOf<RoutingProfileDraft?>(null)
    var rule by mutableStateOf<RoutingRule?>(null)
    var busy by mutableStateOf(false)
        private set
    var failure by mutableStateOf<Exception?>(null)
        private set
    var loaded by mutableStateOf(false)
        private set
    val dirty get() = draft != baseline

    init {
        reload()
    }

    fun reload() = run {
        val value = if (id == null) RoutingProfileDraft("") else profiles.get(id)?.draft
        baseline = value
        draft = value
        loaded = true
    }

    fun change(edit: RoutingProfileDraft.() -> RoutingProfileDraft) {
        if (!busy) draft = draft?.edit()
    }

    fun putRule(rule: RoutingRule) = change {
        val index = rules.indexOfFirst { it.id == rule.id }
        copy(rules = if (index < 0) rules + rule else rules.toMutableList().apply { set(index, rule) })
    }

    fun moveRule(from: String, to: String) = change {
        val source = rules.indexOfFirst { it.id == from }
        val destination = rules.indexOfFirst { it.id == to }
        if (source < 0 || destination < 0 || source == destination) this
        else copy(rules = rules.toMutableList().apply { add(destination, removeAt(source)) })
    }

    fun save(onSaved: () -> Unit) = run {
        val value = draft ?: return@run
        if (value.name.isBlank() || value.name.trim().length > RoomRoutingProfileRepository.MAX_NAME) {
            throw RoutingProfileException(RoutingProfileError.Invalid)
        }
        // save validates against the same DAT catalog snapshot it publishes against.
        val saved = profiles.save(value).draft
        baseline = saved
        draft = saved
        onSaved()
    }

    private fun run(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        failure = null
        viewModelScope.launch {
            try {
                action()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                failure = error
            } finally {
                busy = false
            }
        }
    }
}

internal fun Exception.geoMessage(): Int = when (this) {
    is RoutingProfileException -> when (code) {
        RoutingProfileError.NotFound -> R.string.geo_not_found
        RoutingProfileError.Conflict -> R.string.geo_conflict
        RoutingProfileError.InUse -> R.string.geo_in_use
        RoutingProfileError.Invalid -> if (ruleId != null || ruleIndex != null) R.string.geo_invalid_rule
            else R.string.geo_invalid_profile
        RoutingProfileError.MissingAsset -> R.string.geo_missing_asset
        RoutingProfileError.MissingCategory -> R.string.geo_missing_category
        RoutingProfileError.IncompatibleAsset -> R.string.geo_incompatible
        RoutingProfileError.UnsupportedConfiguration -> R.string.geo_unsupported
        RoutingProfileError.ResourceLimit -> R.string.geo_resource_limit
        RoutingProfileError.LedgerUnavailable -> R.string.geo_ledger_unavailable
        RoutingProfileError.Failed -> nativeCode?.geoMessage() ?: R.string.geo_failed
    }
    is DatException -> code.geoMessage()
    is SecurityException -> R.string.geo_permission
    is IOException -> R.string.geo_storage_error
    else -> R.string.geo_failed
}

internal fun DatError.geoMessage(): Int = when (this) {
    DatError.InvalidRequest, DatError.InvalidSelector -> R.string.geo_invalid_input
    DatError.InvalidFormat, DatError.MalformedProtobuf, DatError.InvalidLength -> R.string.geo_invalid_dat
    DatError.WrongType -> R.string.geo_wrong_type
    DatError.ChooseType -> R.string.geo_choose_type
    DatError.ResourceLimit -> R.string.geo_resource_limit
    DatError.CategoryNotFound -> R.string.geo_missing_category
    DatError.IncompatibleProfile -> R.string.geo_incompatible
    DatError.HashMismatch -> R.string.geo_hash_error
    DatError.Missing -> R.string.geo_missing_asset
    DatError.StorageExhausted -> R.string.geo_storage_full
    DatError.PermissionDenied -> R.string.geo_permission
    DatError.NetworkUnavailable -> R.string.geo_network_error
    DatError.Timeout -> R.string.geo_timeout
    DatError.TlsError -> R.string.geo_tls_error
    DatError.HttpError -> R.string.geo_http_error
    DatError.UnsafeSource -> R.string.geo_unsafe_source
    DatError.AssetInUse -> R.string.geo_in_use
    DatError.MetadataCorruption, DatError.StorageError -> R.string.geo_storage_error
    DatError.Conflict -> R.string.geo_dat_conflict
    DatError.NativeUnavailable -> R.string.geo_unsupported
    DatError.Cancelled -> R.string.geo_cancelled
}
