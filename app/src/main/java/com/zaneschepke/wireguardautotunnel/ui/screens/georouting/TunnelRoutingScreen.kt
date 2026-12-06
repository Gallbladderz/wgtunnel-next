package com.zaneschepke.wireguardautotunnel.ui.screens.georouting

import android.app.Activity
import android.net.VpnService
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Dns
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material.icons.outlined.Route as RouteIcon
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.wgtunnel.backend.model.BackendMode
import com.zaneschepke.wireguardautotunnel.R
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileError
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingProfileValidation
import com.zaneschepke.wireguardautotunnel.data.repository.RoutingRuntimeState
import com.zaneschepke.wireguardautotunnel.domain.enums.TunnelMode
import com.zaneschepke.wireguardautotunnel.service.GeoLedgerState
import com.zaneschepke.wireguardautotunnel.ui.LocalNavController
import com.zaneschepke.wireguardautotunnel.ui.navigation.Route
import com.zaneschepke.wireguardautotunnel.viewmodel.SharedAppViewModel
import org.koin.compose.viewmodel.koinActivityViewModel
import org.orbitmvi.orbit.compose.collectAsState

@Composable
internal fun TunnelRoutingScreen(
    id: Int,
    vm: GeoRoutingViewModel = koinActivityViewModel(),
    app: SharedAppViewModel = koinActivityViewModel(),
) {
    val nav = LocalNavController.current
    val context = LocalContext.current
    val appState by app.collectAsState()
    val tunnels by vm.tunnels.userTunnelsFlow.collectAsStateWithLifecycle(initialValue = null)
    val profiles by vm.profileList.collectAsStateWithLifecycle()
    val associationFlow = remember(id) { vm.profiles.observeAssociation(id) }
    val association by associationFlow.collectAsStateWithLifecycle(initialValue = null)
    val revisions by vm.profiles.runtimeRevisions.collectAsStateWithLifecycle()
    val backend by vm.coordinator.backendStatus.collectAsStateWithLifecycle()
    val runtime =
        geoResult(id, revisions, association, profiles, vm.assets) { vm.profiles.runtimeStatus(id) }
    val ledger = geoResult(id, revisions, backend, vm.busy) { vm.service.geoLedgerState() }
    val activeEntry = backend.activeTunnels[id]
    val tunnel = tunnels?.find { it.id == id }
    val selected = profiles?.find { it.id == association?.profileId }
    val enabled = association?.enabled == true
    val supportedMode = appState.tunnelMode == TunnelMode.VPN && tunnel?.entryTunnelId == null
    val canInitialize = enabled && ledger.value == GeoLedgerState.FirstUse
    val validation =
        if (enabled && selected != null) {
            val flow = remember(selected, vm.assets) { vm.profiles.validation(selected.draft) }
            val state by
                flow.collectAsStateWithLifecycle(initialValue = RoutingProfileValidation.Validating)
            state
        } else null

    var confirm by rememberSaveable(id) { mutableStateOf(false) }
    var initializeAfterPermission by rememberSaveable(id) { mutableStateOf(false) }
    var permissionDenied by rememberSaveable(id) { mutableStateOf(false) }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result
            ->
            if (result.resultCode == Activity.RESULT_OK) {
                vm.run { vm.coordinator.applySavedRouting(id, initializeAfterPermission) }
            } else permissionDenied = true
        }
    LaunchedEffect(id) { vm.refreshAssets() }
    GeoTopBar(Route.GeoTunnel(id), tunnel?.name)
    val status = runtime.value
    val pending =
        status?.pendingRestart == true ||
            (status == null &&
                enabled &&
                activeEntry != null &&
                (activeEntry.mode as? BackendMode.Vpn)?.geoRoutingConfig == null)
    val invalid = (validation as? RoutingProfileValidation.Invalid)?.error
    val missingDatabase = invalid?.code == RoutingProfileError.MissingAsset
    val runtimeFailed =
        status == null &&
            !runtime.loading &&
            !vm.busy &&
            (activeEntry?.mode as? BackendMode.Vpn)?.geoRoutingConfig != null
    val statusLabel =
        when {
            missingDatabase -> R.string.geo_missing_dat_status
            runtime.error != null -> runtime.error!!.geoMessage()
            runtimeFailed -> R.string.geo_runtime_failed
            status != null -> status.state.label()
            runtime.loading -> R.string.geo_loading
            pending -> R.string.geo_pending
            enabled -> R.string.geo_enabled_stopped
            else -> R.string.geo_disabled
        }
    val applyAvailable =
        (enabled &&
            supportedMode &&
            validation == RoutingProfileValidation.Ready &&
            ledger.value != null &&
            ledger.value != GeoLedgerState.Unavailable) || (!enabled && pending)
    val showApply =
        !runtime.loading &&
            runtime.error == null &&
            applyAvailable &&
            (pending || status == null || status.state == RoutingRuntimeState.Blocked)
    val critical =
        missingDatabase ||
            runtimeFailed ||
            runtime.error != null ||
            status?.state == RoutingRuntimeState.Blocked

    GeoScroll {
        if (tunnel == null) {
            if (tunnels == null) GeoProgress() else GeoNotice(R.string.geo_not_found, error = true)
            return@GeoScroll
        }
        GeoBanner(
            title = stringResource(statusLabel),
            icon =
                when {
                    critical -> Icons.Outlined.ErrorOutline
                    status != null -> status.state.icon()
                    pending -> Icons.Outlined.Schedule
                    else -> Icons.Outlined.Info
                },
            error = critical,
            action =
                when {
                    missingDatabase -> {
                        {
                            GeoActionButton(R.string.geo_databases, Icons.Outlined.Dns) {
                                nav.push(Route.GeoDatabases)
                            }
                        }
                    }
                    showApply -> {
                        {
                            GeoActionButton(
                                if (canInitialize) R.string.geo_initialize else R.string.geo_apply,
                                Icons.Outlined.PlayArrow,
                                primary = true,
                                enabled = !vm.busy,
                            ) {
                                confirm = true
                            }
                        }
                    }
                    else -> null
                },
        ) {
            if (status != null) {
                val live = profiles?.find { it.id == status.revision.profileId }
                if (missingDatabase) Text(stringResource(status.state.label()))
                Text(
                    stringResource(
                        R.string.geo_runtime_revision,
                        live?.draft?.name ?: status.revision.profileId,
                        status.revision.revision,
                    ),
                )
                RuntimeDatVersions(status.revision, vm.assets)
            }
            selected?.let { Text(stringResource(R.string.geo_selected_revision, it.revision)) }
            if (status?.pendingRestart == true && statusLabel != R.string.geo_pending) {
                Text(
                    stringResource(R.string.geo_pending),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            if (pending)
                Text(
                    stringResource(R.string.geo_pending_help),
                    style = MaterialTheme.typography.bodyMedium,
                )
            if (status?.state == RoutingRuntimeState.Blocked)
                Text(stringResource(R.string.geo_blocked_help))
            if (status?.state == RoutingRuntimeState.Active && !pending) {
                Text(
                    stringResource(R.string.geo_peer_help),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
            if (missingDatabase && invalid != null) Text(stringResource(invalid.geoMessage()))
            if (canInitialize && supportedMode && validation == RoutingProfileValidation.Ready) {
                Text(
                    stringResource(R.string.geo_ledger_help),
                    style = MaterialTheme.typography.bodyMedium,
                )
            }
        }
        if (vm.busy) GeoProgress()
        if (!supportedMode && (enabled || selected != null))
            GeoNotice(R.string.geo_unsupported, error = true)
        if (enabled && selected == null && profiles != null)
            GeoNotice(R.string.geo_choose_profile, error = true)
        if (enabled && ledger.value == GeoLedgerState.Unavailable)
            GeoNotice(R.string.geo_ledger_unavailable, error = true)
        if (invalid != null && !missingDatabase) {
            GeoBanner(
                stringResource(invalid.geoMessage()),
                Icons.Outlined.ErrorOutline,
                error = true,
                action =
                    if (invalid.assetId != null) {
                        {
                            GeoActionButton(R.string.geo_databases, Icons.Outlined.Dns) {
                                nav.push(Route.GeoDatabases)
                            }
                        }
                    } else null,
            )
        }
        if (permissionDenied) GeoNotice(R.string.geo_permission, error = true)

        GeoSection(R.string.geo_tunnel_options)
        GeoSwitchRow(
            R.string.geo_enable,
            enabled,
            enabled = !vm.busy && (enabled || (supportedMode && selected != null)),
            icon = Icons.Outlined.Public,
        ) { value ->
            vm.run { vm.profiles.setEnabled(id, value) }
        }
        GeoSection(R.string.geo_profile)
        val options = if (enabled) profiles.orEmpty() else listOf(null) + profiles.orEmpty()
        GeoChoice(
            R.string.geo_profile_picker,
            selected,
            options,
            { it?.draft?.name ?: stringResource(R.string.geo_no_assigned_profile) },
            enabled = !vm.busy && options.isNotEmpty(),
            icon = Icons.Outlined.RouteIcon,
            description = {
                it?.let { profile ->
                    stringResource(R.string.geo_selected_revision, profile.revision)
                }
            },
        ) { profile ->
            vm.run { vm.profiles.assign(id, profile?.id) }
        }
        selected?.let { profile ->
            GeoRow(
                stringResource(R.string.geo_edit_profile),
                Icons.Outlined.Edit,
                enabled = !vm.busy,
            ) {
                nav.push(Route.GeoEditor(profile.id))
            }
        }
        GeoRow(
            stringResource(R.string.geo_create_profile),
            Icons.Outlined.Add,
            enabled = !vm.busy,
        ) {
            nav.push(Route.GeoEditor(null))
        }
    }

    if (confirm) {
        val message =
            if (
                enabled &&
                    runtime.value != null &&
                    (activeEntry?.mode as? BackendMode.Vpn)?.geoRoutingConfig != null
            ) {
                R.string.geo_apply_in_place
            } else {
                R.string.geo_apply_warning
            }
        GeoConfirm(R.string.geo_apply, message, R.string.geo_apply, { confirm = false }) {
            confirm = false
            permissionDenied = false
            initializeAfterPermission = canInitialize
            val request = VpnService.prepare(context)
            if (request != null) permission.launch(request)
            else vm.run { vm.coordinator.applySavedRouting(id, canInitialize) }
        }
    }
    GeoFailure(vm)
}
